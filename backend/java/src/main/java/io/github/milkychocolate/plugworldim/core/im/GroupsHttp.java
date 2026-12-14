package io.github.milkychocolate.plugworldim.core.im;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.*;
import io.github.milkychocolate.plugworldim.auth.ApiFailure;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/** Explicit Core HTTP adapter. Production registration and Gateway proxying are separate. */
@RestController
public final class GroupsHttp {
    private static final Logger LOG=LoggerFactory.getLogger(GroupsHttp.class);
    private static final String CORRELATION=GroupsHttp.class.getName()+".requestId";
    private static final ObjectMapper JSON=new ObjectMapper(JsonFactory.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build())
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    private final Groups groups;
    public GroupsHttp(Groups groups) { this.groups=Objects.requireNonNull(groups); }

    @PostMapping("/v1/groups")
    public ResponseEntity<?> create(HttpServletRequest request) throws IOException {
        return mutate(request,null);
    }
    @PostMapping("/v1/groups/{conversationId}/members")
    public ResponseEntity<?> add(@PathVariable String conversationId,HttpServletRequest request) throws IOException {
        return mutate(request,conversationId);
    }
    private ResponseEntity<?> mutate(HttpServletRequest request,String conversation) throws IOException {
        String token=bearer(request);
        if(request.getQueryString()!=null) throw invalid();
        var contentTypes=Collections.list(request.getHeaders("Content-Type"));
        if(contentTypes.size()!=1) throw invalid();
        try {
            var type=MediaType.parseMediaType(contentTypes.getFirst());
            if(!"application".equalsIgnoreCase(type.getType()) || !"json".equalsIgnoreCase(type.getSubtype())) throw invalid();
        } catch(org.springframework.http.InvalidMediaTypeException malformed) { throw invalid(); }
        byte[] bytes=request.getInputStream().readNBytes(16385);
        if(bytes.length==0 || bytes.length>16384) throw invalid();
        JsonNode body;
        try { body=JSON.readTree(bytes); }
        catch(JsonProcessingException malformed) { throw invalid(); }
        if(body==null || !body.isObject() || body.size()!=2 || !body.has("requestId") || !body.has("memberUserIds")) throw invalid();
        UUID requestId=id(body.get("requestId"));
        request.setAttribute(CORRELATION,requestId.toString());
        JsonNode members=body.get("memberUserIds");
        if(!members.isArray() || members.isEmpty() || members.size()>100) throw invalid();
        var targets=new ArrayList<UUID>();
        for(JsonNode member:members) targets.add(id(member));
        var result=conversation==null?groups.create(token,requestId,targets):groups.add(token,id(conversation),requestId,targets);
        return ResponseEntity.status(conversation==null?201:200).header("Cache-Control","no-store").body(Map.of(
                "requestId",result.requestId(),"conversationId",result.conversationId(),
                "addedMemberUserIds",result.addedMemberUserIds(),"createdAt",result.createdAt().toString()));
    }
    @GetMapping("/v1/conversations")
    public ResponseEntity<?> snapshot(HttpServletRequest request) throws IOException {
        String token=bearer(request);
        Set<String> allowed=Set.of("requestId","limit","afterConversationId","afterMemberUserId");
        for(var entry:request.getParameterMap().entrySet())
            if(!allowed.contains(entry.getKey()) || entry.getValue().length!=1) throw invalid();
        UUID requestId=id(request.getParameter("requestId"));
        request.setAttribute(CORRELATION,requestId.toString());
        if(request.getInputStream().read()!=-1) throw invalid();
        String size=request.getParameter("limit"),after=request.getParameter("afterConversationId"),member=request.getParameter("afterMemberUserId");
        if(size!=null && !size.matches("([1-9][0-9]?|100)")) throw invalid();
        if((after==null)!=(member==null)) throw invalid();
        var page=groups.snapshot(token,requestId,size==null?100:Integer.parseInt(size),after==null?null:id(after),member==null?null:id(member));
        var items=page.items().stream().map(row->Map.<String,Object>of("conversationId",row.conversationId(),"kind",row.kind(),
                "createdBy",row.createdBy(),"createdAt",row.createdAt().toString(),"member",Map.of(
                "user",Map.of("userId",row.userId(),"username",row.username(),"displayName",row.displayName()),
                "role",row.role(),"joinedAt",row.joinedAt().toString()))).toList();
        return ResponseEntity.ok().header("Cache-Control","no-store").body(Map.of("requestId",requestId,"items",items,
                "hasMore",page.hasMore(),"next",Map.of("afterConversationId",page.afterConversationId()==null?"":page.afterConversationId().toString(),
                "afterMemberUserId",page.afterMemberUserId()==null?"":page.afterMemberUserId().toString())));
    }
    @ExceptionHandler(ApiFailure.class)
    public ResponseEntity<?> rejection(ApiFailure failure,HttpServletRequest request) {
        return ResponseEntity.status(failure.status).header("Cache-Control","no-store").body(Map.of(
                "requestId",correlation(request),"error",Map.of("code",failure.code,"message",failure.publicMessage)));
    }
    @ExceptionHandler(Exception.class)
    public ResponseEntity<?> unexpected(Exception failure,HttpServletRequest request) {
        LOG.error("Group operation failed before an operation response was produced",failure);
        return ResponseEntity.internalServerError().header("Cache-Control","no-store").body(Map.of(
                "requestId",correlation(request),"error",Map.of("code","INTERNAL_SERVER_ERROR","message","Group operation could not be confirmed.")));
    }
    private static Object correlation(HttpServletRequest request) {
        Object value=request.getAttribute(CORRELATION); return value==null?UUID.randomUUID().toString():value;
    }
    private static UUID id(JsonNode node) {
        if(node==null || !node.isTextual()) throw invalid();
        return id(node.textValue());
    }
    private static UUID id(String text) {
        if(text==null) throw invalid();
        try {
            UUID id=UUID.fromString(text);
            if(!id.toString().equalsIgnoreCase(text)) throw invalid();
            return id;
        } catch(IllegalArgumentException malformed) { throw invalid(); }
    }
    private static String bearer(HttpServletRequest request) {
        var values=Collections.list(request.getHeaders("Authorization"));
        if(values.size()!=1 || !values.getFirst().startsWith("Bearer ")) throw required();
        String token=values.getFirst().substring(7);
        if(token.isEmpty() || token.chars().anyMatch(c->Character.isWhitespace(c)||c==',')) throw required();
        return token;
    }
    private static ApiFailure invalid() { return new ApiFailure(400,"VALIDATION_FAILED","Group request is invalid."); }
    private static ApiFailure required() { return new ApiFailure(401,"AUTH_REQUIRED","Authentication is required."); }
}
