package io.github.milkychocolate.plugworldim.core.im;

import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Message request validation. Authentication and durable writes belong to the service transaction. */
public final class Messages {
    private Messages() {}

    public record SendRequest(UUID requestId, UUID conversationId, String text) {}

    public static final class InvalidMessage extends IllegalArgumentException {
        private InvalidMessage() { super("Message request is invalid."); }
        public String code() { return "VALIDATION_FAILED"; }
    }

    /** Accepts a decoded JSON object; does not authenticate, persist, or acknowledge it. */
    public static SendRequest validate(Object decoded) {
        Map<?, ?> envelope = object(decoded, Set.of("protocolVersion", "type", "requestId", "payload"));
        if (!"1.0".equals(envelope.get("protocolVersion")) || !"message.send".equals(envelope.get("type"))) {
            throw new InvalidMessage();
        }
        UUID requestId = id(envelope.get("requestId"));
        Map<?, ?> payload = object(envelope.get("payload"), Set.of("conversationId", "content"));
        UUID conversationId = id(payload.get("conversationId"));
        Map<?, ?> content = object(payload.get("content"), Set.of("kind", "text"));
        if (!"TEXT".equals(content.get("kind")) || !(content.get("text") instanceof String text)
                || text.isEmpty() || text.codePointCount(0, text.length()) > 4096) {
            throw new InvalidMessage();
        }
        return new SendRequest(requestId, conversationId, text);
    }

    private static Map<?, ?> object(Object value, Set<String> fields) {
        if (!(value instanceof Map<?, ?> map) || !map.keySet().equals(fields)) throw new InvalidMessage();
        return map;
    }

    private static UUID id(Object value) {
        if (!(value instanceof String text) || text.length() != 36) throw new InvalidMessage();
        final UUID id;
        try { id = UUID.fromString(text); }
        catch (IllegalArgumentException malformed) { throw new InvalidMessage(); }
        if (!id.toString().equalsIgnoreCase(text)) throw new InvalidMessage();
        return id;
    }
}
