package io.github.milkychocolate.plugworldim.gateway;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.*;
import io.github.milkychocolate.plugworldim.auth.*;
import io.github.milkychocolate.plugworldim.config.Config;
import io.github.milkychocolate.plugworldim.core.im.Messages;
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
    private static final class Binding {
        private final Tokens.Claims claims;
        private final String token;
        // Only accessed while holding the socket monitor. Clients also deduplicate across reconnects.
        final LinkedHashSet<String> delivered = new LinkedHashSet<>();
        Binding(Tokens.Claims claims, String token) { this.claims = claims; this.token = token; }
        Tokens.Claims claims() { return claims; }
        String token() { return token; }
        @Override public String toString() { return "Binding[redacted]"; }
    }
    private final Map<WebSocketSession,Binding> bound=new ConcurrentHashMap<>();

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

    void onMessage(byte[] data) {
        if (bound.isEmpty()) return;
        JsonNode event;
        try {
            if (data == null || data.length == 0 || data.length > 65536) throw new IllegalArgumentException();
            event = JSON.readTree(data);
            var content = event.path("content");
            var seq = event.path("seq");
            if (!event.isObject() || event.size() != 6 || !event.path("createdAt").isTextual()
                    || !seq.isIntegralNumber() || !seq.canConvertToLong() || seq.longValue() < 1
                    || !content.isObject() || content.size() != 2 || !"TEXT".equals(content.path("kind").textValue())
                    || !content.path("text").isTextual()) throw new IllegalArgumentException();
            for (String key : List.of("conversationId", "messageId", "senderId")) {
                String id = event.path(key).asText();
                if (!UUID.fromString(id).toString().equals(id)) throw new IllegalArgumentException();
            }
        } catch (IOException | IllegalArgumentException malformed) {
            LOG.warn("Invalid message.created event");
            return;
        }
        for (var entry : bound.entrySet()) {
            try {
                deliver(entry.getKey(), entry.getValue(), event, data);
            } catch (InterruptedException shutdown) {
                Thread.currentThread().interrupt();
                return;
            } catch (IOException | RuntimeException failure) {
                LOG.warn("Message delivery failed ({})", failure.getClass().getSimpleName());
            }
        }
    }

    private void deliver(WebSocketSession socket, Binding binding, JsonNode event, byte[] data)
            throws InterruptedException, IOException {
        String id = event.get("messageId").textValue();
        synchronized (socket) {
            if (bound.get(socket) != binding || binding.delivered.contains(id)) return;
        }
        var request = HttpRequest.newBuilder(URI.create(config.coreUrl).resolve("/internal/messages/delivery"))
                .timeout(Duration.ofSeconds(5)).header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + binding.token())
                .POST(HttpRequest.BodyPublishers.ofByteArray(data)).build();
        var reply = client.send(request, HttpResponse.BodyHandlers.ofByteArray());
        if (reply.statusCode() == 401 || reply.statusCode() == 403) return;
        if (reply.statusCode() != 200 || reply.body().length > 4096) throw new IOException("Core unavailable");
        var approval = JSON.readTree(reply.body());
        if (!id.equals(approval.path("messageId").textValue())) throw new IOException("Invalid approval");
        // Use the stored Instant for the SDK regardless of the PostgreSQL timestamp representation.
        var payload = ((com.fasterxml.jackson.databind.node.ObjectNode) event).deepCopy();
        payload.put("createdAt", Instant.parse(approval.path("createdAt").asText()).toString());
        synchronized (socket) {
            if (bound.get(socket) != binding || !socket.isOpen() || binding.delivered.contains(id)) return;
            validate(binding.claims());
            send(socket, "message.created", id, payload);
            binding.delivered.add(id);
            if (binding.delivered.size() > 256) binding.delivered.removeFirst();
        }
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
        bound.forEach((socket, binding) -> {
            if (id.equals(binding.claims().sessionId())) revoke(socket, binding, reason);
        });
    }

    private void revoke(WebSocketSession socket, Binding binding, String reason) {
        synchronized (socket) {
            if (!bound.remove(socket, binding)) return;
            try {
                try {
                    send(socket, "session.revoked", UUID.randomUUID().toString(),
                            Map.of("sessionId", binding.claims().sessionId(), "reason", reason));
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
            try{validate(entry.getValue().claims());}
            catch(ApiFailure revoked){
                if("AUTH_TOKEN_EXPIRED".equals(revoked.code)){
                    synchronized(entry.getKey()){
                        if(bound.remove(entry.getKey(),entry.getValue()))
                            entry.getKey().close(new CloseStatus(1008,"AUTH_TOKEN_EXPIRED"));
                    }
                    continue;
                }
                var claims=entry.getValue().claims();String reason=sessions.findRevocationReason(UUID.fromString(claims.userId()),UUID.fromString(claims.sessionId()));
                if(reason==null)reason="REVOKED";
                if(!REVOCATION_REASONS.contains(reason))throw new IllegalStateException("Invalid revocation reason");
                revoke(entry.getKey(),entry.getValue(),reason);
            }
        }
    }

    private static void send(WebSocketSession socket,String type,String id,Object payload)throws IOException{
        synchronized(socket){socket.sendMessage(new TextMessage(JSON.writeValueAsString(Map.of("protocolVersion","1.0","type",type,"requestId",id,"payload",payload))));}
    }
    private void dispatch(WebSocketSession socket, Binding binding, String id, JsonNode frame, byte[] raw)
            throws IOException, InterruptedException {
        Messages.SendRequest input;
        try {
            input = Messages.validate(JSON.convertValue(frame, Object.class));
        } catch (Messages.InvalidMessage invalid) {
            send(socket, "message.ack", id, rejection(invalid.code()));
            return;
        }
        var request = HttpRequest.newBuilder(URI.create(config.coreUrl).resolve("/internal/messages/send"))
                .timeout(Duration.ofSeconds(10)).header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + binding.token())
                .POST(HttpRequest.BodyPublishers.ofByteArray(raw)).build();
        // A lost response may follow a committed transaction. Never convert it to a rejection.
        var reply = client.send(request, HttpResponse.BodyHandlers.ofByteArray());
        synchronized (socket) {
            if (bound.get(socket) != binding || !socket.isOpen()) return;
            try {
                validate(binding.claims());
            } catch (ApiFailure stale) {
                // Core may already have committed. A revoked binding must not receive a success or rejection.
                bound.remove(socket, binding);
                socket.close(CloseStatus.POLICY_VIOLATION);
                return;
            }
            acknowledge(socket, id, input, reply);
        }
    }

    private void acknowledge(WebSocketSession socket, String id, Messages.SendRequest input,
                             HttpResponse<byte[]> reply) throws IOException {
        if (reply.statusCode() >= 500 || reply.body().length > 4096) {
            socket.close(CloseStatus.SERVER_ERROR);
            return;
        }
        JsonNode body;
        try {
            body = JSON.readTree(reply.body());
        } catch (com.fasterxml.jackson.core.JsonProcessingException invalid) {
            socket.close(CloseStatus.SERVER_ERROR);
            return;
        }
        if (reply.statusCode() != 200) {
            String code = body.path("code").asText();
            if (reply.statusCode() == 401 && Set.of("AUTH_REQUIRED", "AUTH_TOKEN_INVALID", "AUTH_TOKEN_EXPIRED",
                    "AUTH_SESSION_REVOKED", "AUTH_SESSION_EPOCH_STALE", "AUTH_CLIENT_TYPE_MISMATCH").contains(code)) {
                reject(socket, "message.ack", id, code);
            } else if ((reply.statusCode() == 400 && code.equals("VALIDATION_FAILED"))
                    || (reply.statusCode() == 403 && code.equals("AUTHORIZATION_DENIED"))
                    || (reply.statusCode() == 409 && code.equals("MESSAGE_REQUEST_CONFLICT"))) {
                send(socket, "message.ack", id, rejection(code));
            } else {
                socket.close(CloseStatus.SERVER_ERROR);
            }
            return;
        }
        var seq = body.path("seq");
        if (!input.requestId().toString().equals(body.path("requestId").textValue())
                || !input.conversationId().toString().equals(body.path("conversationId").textValue())
                || !seq.isIntegralNumber() || !seq.canConvertToLong() || seq.longValue() < 1
                || !body.path("messageId").isTextual() || !body.path("createdAt").isTextual()) {
            socket.close(CloseStatus.SERVER_ERROR);
            return;
        }
        var message = body.get("messageId").textValue();
        Instant created;
        try {
            if (!UUID.fromString(message).toString().equals(message)) throw new IllegalArgumentException();
            created = Instant.parse(body.get("createdAt").textValue());
        } catch (IllegalArgumentException | DateTimeException invalid) {
            socket.close(CloseStatus.SERVER_ERROR);
            return;
        }
        send(socket, "message.ack", id, Map.of("status", "committed", "conversationId", input.conversationId(),
                "messageId", message, "seq", seq.longValue(), "createdAt", created.toString()));
    }

    private static Object rejection(String code) {
        return Map.of("status","rejected","error",Map.of("code",code,"message","Request rejected."));
    }
    private void reject(WebSocketSession socket,String type,String id,String code)throws IOException{
        try{send(socket,type,id,rejection(code));}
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
            if(e==null||!e.isObject()||e.size()!=4||!"1.0".equals(e.path("protocolVersion").textValue())||!e.path("type").isTextual()
                    ||!e.path("payload").isObject()||!e.path("requestId").asText().matches("[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}")){
                socket.close(CloseStatus.BAD_DATA);return;
            }
            String type=e.get("type").textValue(),id=e.get("requestId").textValue();JsonNode payload=e.get("payload");
            Binding current;
            synchronized(socket){
                current=bound.get(socket);
                if(type.equals("ping")||type.equals("pong")){
                    if(!payload.isEmpty()){socket.close(CloseStatus.BAD_DATA);return;}
                    if(current!=null)try{validate(current.claims());}catch(ApiFailure rejected){bound.remove(socket);socket.close();return;}
                    if(type.equals("ping"))send(socket,"pong",id,Map.of());return;
                }
                if(type.equals("auth.bind")){
                    if(current!=null||payload.size()!=1||!payload.path("accessToken").isTextual()){reject(socket,"auth.ack",id,"VALIDATION_FAILED");return;}
                    try{
                        String token=payload.get("accessToken").textValue();
                        var claims=tokens.parse(token);bound.put(socket,new Binding(claims,token));
                        try{validate(claims);send(socket,"auth.ack",id,Map.of("status","bound","userId",claims.userId(),"sessionId",claims.sessionId(),"clientType",claims.clientType(),"sessionEpoch",claims.epoch()));}
                        catch(Exception failure){bound.remove(socket);throw failure;}
                    }catch(ApiFailure rejected){reject(socket,"auth.ack",id,rejected.code);}
                    return;
                }
                if(!type.equals("message.send")){socket.close(CloseStatus.BAD_DATA);return;}
                if(current==null){reject(socket,"message.ack",id,"AUTH_REQUIRED");return;}
                try{validate(current.claims());}catch(ApiFailure rejected){reject(socket,"message.ack",id,rejected.code);return;}
            }
            // Do not delay revocation while waiting for Core to commit.
            byte[] raw = message.asBytes();
            if(raw.length > 65536){socket.close(CloseStatus.TOO_BIG_TO_PROCESS);return;}
            dispatch(socket, current, id, e, raw);
        }
    }
}
