package io.github.milkychocolate.plugworldim.auth;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.*;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.*;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
public final class CoreAuth {
    private static final ObjectMapper JSON=new ObjectMapper().enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION);
    private final AuthService auth;
    public CoreAuth(AuthService auth){this.auth=auth;}

    @PostMapping("/v1/auth/register") public ResponseEntity<?> register(HttpServletRequest r)throws IOException {
        JsonNode b=body(r,"username","password","displayName");
        String username=text(b,"username"),password=text(b,"password"),display=text(b,"displayName");
        username(username);length(password,12,256);length(display,1,128);
        return ResponseEntity.status(201).header("Cache-Control","no-store").body(Map.of("user",auth.register(username,password,display)));
    }
    @PostMapping("/v1/auth/login") public ResponseEntity<?> login(HttpServletRequest r)throws IOException {
        JsonNode b=body(r,"username","password","clientType","deviceId","clientVersion","protocolVersion");client(b);
        String username=text(b,"username"),password=text(b,"password");username(username);length(password,12,256);
        return ok(auth.login(username,password,text(b,"deviceId")));
    }
    @PostMapping("/v1/auth/refresh/native") public ResponseEntity<?> refresh(HttpServletRequest r)throws IOException {
        JsonNode b=body(r,"refreshToken","clientType","deviceId","clientVersion","protocolVersion");client(b);
        String refresh=text(b,"refreshToken");length(refresh,1,8192);
        return ok(auth.refresh(refresh,text(b,"deviceId")));
    }
    @PostMapping("/v1/auth/logout") public ResponseEntity<?> logout(HttpServletRequest r) {
        auth.logout(bearer(r));return ResponseEntity.noContent().header("Cache-Control","no-store").build();
    }
    @GetMapping("/v1/users/me") public ResponseEntity<?> me(HttpServletRequest r){return ok(Map.of("user",auth.me(bearer(r))));}
    @GetMapping("/v1/users/search") public ResponseEntity<?> search(HttpServletRequest r){
        String username=r.getParameter("username");
        if(r.getParameterMap().size()!=1||username==null||r.getParameterValues("username").length!=1)throw invalid();
        username(username);return ok(Map.of("users",auth.search(bearer(r),username)));
    }
    @ExceptionHandler(ApiFailure.class) public ResponseEntity<?> rejection(ApiFailure error){
        return ResponseEntity.status(error.status).header("Cache-Control","no-store")
                .body(Map.of("error",Map.of("code",error.code,"message",error.publicMessage),"requestId",UUID.randomUUID().toString()));
    }
    // Unexpected failures remain HTTP 500; never reclassify database errors as empty/successful results.
    private static ResponseEntity<?> ok(Object value){return ResponseEntity.ok().header("Cache-Control","no-store").body(value);}
    private static ApiFailure invalid(){return new ApiFailure(400,"VALIDATION_FAILED","Request fields are invalid.");}
    private static void username(String value){length(value,3,64);if(!value.matches("[A-Za-z0-9][A-Za-z0-9._-]*"))throw invalid();}
    private static void length(String value,int min,int max){int n=value.codePointCount(0,value.length());if(n<min||n>max)throw invalid();}
    private static String text(JsonNode b,String name){var value=b.get(name);if(value==null||!value.isTextual())throw invalid();return value.textValue();}
    private static void client(JsonNode b){
        if(!"DESKTOP".equals(text(b,"clientType")))throw invalid();
        length(text(b,"deviceId"),1,256);length(text(b,"clientVersion"),1,64);
        if(!"1".equals(text(b,"protocolVersion")))throw new ApiFailure(426,"PROTOCOL_VERSION_UNSUPPORTED","Protocol version is unsupported.");
    }
    private static String bearer(HttpServletRequest r){
        var values=Collections.list(r.getHeaders("Authorization"));
        if(values.size()!=1||!values.getFirst().startsWith("Bearer ")||values.getFirst().length()==7)
            throw new ApiFailure(401,"AUTH_REQUIRED","Authentication is required.");
        return values.getFirst().substring(7);
    }
    private static JsonNode body(HttpServletRequest r,String...allowed)throws IOException {
        String contentType=r.getContentType();
        if(contentType==null||!contentType.split(";",2)[0].strip().equalsIgnoreCase("application/json"))throw invalid();
        byte[] raw=r.getInputStream().readNBytes(65537);if(raw.length>65536)throw invalid();
        JsonNode b;try{b=JSON.readTree(raw);}catch(com.fasterxml.jackson.core.JsonProcessingException malformed){throw invalid();}
        if(b==null||!b.isObject())throw invalid();
        Set<String> fields=Set.of(allowed);b.fieldNames().forEachRemaining(n->{if(!fields.contains(n))throw invalid();});
        return b;
    }
}
