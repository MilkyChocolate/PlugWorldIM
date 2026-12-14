package io.github.milkychocolate.plugworldim.gateway;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.*;
import io.github.milkychocolate.plugworldim.auth.*;
import io.github.milkychocolate.plugworldim.config.Config;
import io.github.milkychocolate.plugworldim.gateway.persistence.GatewaySessionMapper;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.net.URI;
import java.net.http.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.server.*;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.socket.*;
import org.springframework.web.socket.config.annotation.*;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import org.springframework.web.socket.server.HandshakeInterceptor;

@RestController
public final class Gateway implements WebSocketConfigurer, DisposableBean {
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(Gateway.class);
    private static final Set<String> REVOCATION_REASONS = Set.of("REPLACED", "LOGOUT", "REVOKED");
    private static final ObjectMapper JSON=new ObjectMapper().enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION);
    private final Config config;
    private final GatewaySessionMapper sessions;
    private final Tokens tokens;
    private final HttpClient client=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final Map<WebSocketSession,Tokens.Claims> bound=new ConcurrentHashMap<>();

    public Gateway(Config config,GatewaySessionMapper sessions){this.config=config;this.sessions=sessions;this.tokens=new Tokens(config.signingKey());}

    @RequestMapping({"/v1/auth/register","/v1/auth/login","/v1/auth/refresh/native","/v1/auth/logout",
            "/v1/users/me","/v1/users/search","/v1/friends","/v1/friends/*",
            "/v1/groups","/v1/groups/{conversationId}/members","/v1/conversations",
            "/v1/sync/user","/v1/sync/conversation"})
    public ResponseEntity<byte[]> proxy(HttpServletRequest request)throws IOException,InterruptedException{
        byte[] body=request.getInputStream().readNBytes(65537);
        if(body.length>65536)return ResponseEntity.status(413).build();
        String query=request.getQueryString();
        URI uri=URI.create(config.coreUrl).resolve(request.getRequestURI()+(query==null?"":"?"+query));
        var forward=HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(10));
        for(String name:List.of("Authorization","Content-Type")){
            var values=Collections.list(request.getHeaders(name));
            if(values.size()>1)return ResponseEntity.badRequest().build();
            if(!values.isEmpty())forward.header(name,values.getFirst());
        }
        var response=client.send(forward.method(request.getMethod(),HttpRequest.BodyPublishers.ofByteArray(body)).build(),HttpResponse.BodyHandlers.ofByteArray());
        var result=ResponseEntity.status(response.statusCode()).header("Cache-Control","no-store");
        response.headers().firstValue("Content-Type").ifPresent(v->result.header("Content-Type",v));
        return result.body(response.body());
    }

    @Override public void registerWebSocketHandlers(WebSocketHandlerRegistry registry){
        registry.addHandler(new Socket(),"/v1/ws")
                .setAllowedOrigins(config.publicOrigin==null?new String[]{"http://tauri.localhost"}:new String[]{"http://tauri.localhost",config.publicOrigin})
                .addInterceptors(new HandshakeInterceptor(){
                    public boolean beforeHandshake(ServerHttpRequest request,ServerHttpResponse response,WebSocketHandler handler,Map<String,Object> attributes){
                        if(request.getURI().getRawQuery()!=null){response.setStatusCode(HttpStatus.BAD_REQUEST);return false;}return true;
                    }
                    public void afterHandshake(ServerHttpRequest request,ServerHttpResponse response,WebSocketHandler handler,Exception error){}
                });
    }

    private void validate(Tokens.Claims claims){
        if(Instant.now().getEpochSecond()>=claims.expires())throw new ApiFailure(401,"AUTH_TOKEN_EXPIRED","Access token expired.");
        var slot=sessions.findSlot(UUID.fromString(claims.userId()),claims.clientType());
        if(slot==null||!"ACTIVE".equals(slot.status())||!slot.expiresAt().isAfter(Instant.now()))
            throw new ApiFailure(401,"AUTH_SESSION_REVOKED","Session revoked.");
        if(slot.sessionEpoch()!=claims.epoch())throw new ApiFailure(401,"AUTH_SESSION_EPOCH_STALE","Session epoch is stale.");
        if(!slot.sessionId().toString().equals(claims.sessionId()))throw new ApiFailure(401,"AUTH_TOKEN_INVALID","Session binding is invalid.");
    }

    void onRevocation(byte[] data) {
        if (data == null || data.length == 0) {
            LOG.warn("Empty payload on session.revoked");
            return;
        }
        JsonNode event;
        try {
            event = JSON.readTree(data);
        } catch (IOException invalid) {
            LOG.warn("Invalid JSON on session.revoked");
            return;
        }
        String id = event.path("sessionId").textValue();
        String reason = event.path("reason").textValue();
        if (!event.isObject() || event.size() != 2 || id == null || reason == null
                || !id.matches("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")
                || !REVOCATION_REASONS.contains(reason)) {
            LOG.warn("Invalid payload on session.revoked");
            return;
        }
        bound.forEach((socket, claims) -> {
            if (id.equals(claims.sessionId())) revoke(socket, claims, reason);
        });
    }

    private void revoke(WebSocketSession socket, Tokens.Claims claims, String reason) {
        synchronized (socket) {
            if (!bound.remove(socket, claims)) return;
            try {
                try {
                    send(socket, "session.revoked", UUID.randomUUID().toString(),
                            Map.of("sessionId", claims.sessionId(), "reason", reason));
                } finally {
                    socket.close();
                }
            } catch (IOException | IllegalStateException failure) {
                LOG.warn("Failed to notify or close a revoked socket", failure);
            }
        }
    }

    @Scheduled(fixedDelay=1000) public void reconcile()throws IOException{
        for(var entry:bound.entrySet()){
            try{validate(entry.getValue());}
            catch(ApiFailure revoked){
                if("AUTH_TOKEN_EXPIRED".equals(revoked.code)){
                    synchronized(entry.getKey()){
                        if(bound.remove(entry.getKey(),entry.getValue()))
                            entry.getKey().close(new CloseStatus(1008,"AUTH_TOKEN_EXPIRED"));
                    }
                    continue;
                }
                var claims=entry.getValue();String reason=sessions.findRevocationReason(UUID.fromString(claims.userId()),UUID.fromString(claims.sessionId()));
                if(reason==null)reason="REVOKED";
                if(!REVOCATION_REASONS.contains(reason))throw new IllegalStateException("Invalid revocation reason");
                revoke(entry.getKey(),claims,reason);
            }
        }
    }

    private static void send(WebSocketSession socket,String type,String id,Object payload)throws IOException{
        synchronized(socket){socket.sendMessage(new TextMessage(JSON.writeValueAsString(Map.of("protocolVersion","1.0","type",type,"requestId",id,"payload",payload))));}
    }
    private void reject(WebSocketSession socket,String type,String id,String code)throws IOException{
        try{send(socket,type,id,Map.of("status","rejected","error",Map.of("code",code,"message","Request rejected.")));}
        finally{bound.remove(socket);socket.close();}
    }
    @Override public void destroy()throws Exception{
        IOException failure=null;
        for(var socket:bound.keySet())try{socket.close();}catch(IOException e){if(failure==null)failure=e;else failure.addSuppressed(e);}
        bound.clear();client.close();if(failure!=null)throw failure;
    }
    private final class Socket extends TextWebSocketHandler {
        @Override public void afterConnectionEstablished(WebSocketSession socket){socket.setTextMessageSizeLimit(65536);}
        @Override public void afterConnectionClosed(WebSocketSession socket,CloseStatus status){bound.remove(socket);}
        @Override protected void handleTextMessage(WebSocketSession socket,TextMessage message)throws Exception{
            JsonNode e;
            try{e=JSON.readTree(message.getPayload());}catch(com.fasterxml.jackson.core.JsonProcessingException invalid){socket.close(CloseStatus.BAD_DATA);return;}
            if(e==null||!e.isObject()||e.size()!=4||!e.path("protocolVersion").asText().equals("1.0")||!e.path("type").isTextual()
                    ||!e.path("payload").isObject()||!e.path("requestId").asText().matches("[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}")){
                socket.close(CloseStatus.BAD_DATA);return;
            }
            String type=e.get("type").textValue(),id=e.get("requestId").textValue();JsonNode payload=e.get("payload");
            synchronized(socket){
                var current=bound.get(socket);
                if(type.equals("ping")||type.equals("pong")){
                    if(!payload.isEmpty()){socket.close(CloseStatus.BAD_DATA);return;}
                    if(current!=null)try{validate(current);}catch(ApiFailure rejected){bound.remove(socket);socket.close();return;}
                    if(type.equals("ping"))send(socket,"pong",id,Map.of());return;
                }
                if(type.equals("auth.bind")){
                    if(current!=null||payload.size()!=1||!payload.path("accessToken").isTextual()){reject(socket,"auth.ack",id,"VALIDATION_FAILED");return;}
                    try{
                        var claims=tokens.parse(payload.get("accessToken").textValue());bound.put(socket,claims);
                        try{validate(claims);send(socket,"auth.ack",id,Map.of("status","bound","userId",claims.userId(),"sessionId",claims.sessionId(),"clientType",claims.clientType(),"sessionEpoch",claims.epoch()));}
                        catch(Exception failure){bound.remove(socket);throw failure;}
                    }catch(ApiFailure rejected){reject(socket,"auth.ack",id,rejected.code);}
                    return;
                }
                if(type.equals("message.send")){
                    if(current==null){reject(socket,"message.ack",id,"AUTH_REQUIRED");return;}
                    try{validate(current);}catch(ApiFailure rejected){reject(socket,"message.ack",id,rejected.code);return;}
                    // Message dispatch is provided by PW-06. Never acknowledge an uncommitted message.
                    socket.close(CloseStatus.SERVER_ERROR);return;
                }
                socket.close(CloseStatus.BAD_DATA);
            }
        }
    }
}
