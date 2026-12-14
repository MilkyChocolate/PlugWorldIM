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
        var result=groups.create(token,requestId,targets);
        return ResponseEntity.status(201).header("Cache-Control","no-store").body(Map.of(
                "requestId",result.requestId(),"conversationId",result.conversationId(),
                "addedMemberUserIds",result.addedMemberUserIds(),"createdAt",result.createdAt().toString()));
    }
    @ExceptionHandler(ApiFailure.class)
    public ResponseEntity<?> rejection(ApiFailure failure,HttpServletRequest request) {
        return ResponseEntity.status(failure.status).header("Cache-Control","no-store").body(Map.of(
                "requestId",correlation(request),"error",Map.of("code",failure.code,"message",failure.publicMessage)));
    }
    @ExceptionHandler(Exception.class)
    public ResponseEntity<?> unexpected(Exception failure,HttpServletRequest request) {
        LOG.error("Group creation failed before an operation response was produced",failure);
        return ResponseEntity.internalServerError().header("Cache-Control","no-store").body(Map.of(
                "requestId",correlation(request),"error",Map.of("code","INTERNAL_SERVER_ERROR","message","Group operation could not be confirmed.")));
    }
    private static Object correlation(HttpServletRequest request) {
        Object value=request.getAttribute(CORRELATION); return value==null?UUID.randomUUID().toString():value;
    }
    private static UUID id(JsonNode node) {
        if(node==null || !node.isTextual()) throw invalid();
        try {
            UUID id=UUID.fromString(node.textValue());
            if(!id.toString().equalsIgnoreCase(node.textValue())) throw invalid();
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
