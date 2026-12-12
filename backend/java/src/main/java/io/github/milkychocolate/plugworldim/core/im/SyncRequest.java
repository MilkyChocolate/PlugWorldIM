package io.github.milkychocolate.plugworldim.core.im;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Validates decoded JSON after authentication; does not authorize or query data. */
public final class SyncRequest {
    private SyncRequest() {}
    public record User(UUID requestId, String cursor, int limit) {}
    public record Conversation(UUID requestId, UUID conversationId, long afterSeq, int limit) {}

    public static final class InvalidRequest extends IllegalArgumentException {
        private final boolean unsupportedVersion;
        private InvalidRequest(boolean unsupportedVersion) {
            super(unsupportedVersion ? "Sync version is unsupported." : "Sync request is invalid.");
            this.unsupportedVersion = unsupportedVersion;
        }
        public int status() { return unsupportedVersion ? 426 : 400; }
        public String code() { return unsupportedVersion ? "PROTOCOL_VERSION_UNSUPPORTED" : "VALIDATION_FAILED"; }
    }
    private static InvalidRequest invalid() { return new InvalidRequest(false); }

    public static User user(Object decoded) {
        var body = body(decoded, "sync.user.request", Set.of("syncVersion", "type", "requestId", "cursor", "limit"));
        if (!(body.get("cursor") instanceof String cursor) || cursor.isEmpty()
                || cursor.codePointCount(0, cursor.length()) > 256) throw invalid();
        return new User(id(body.get("requestId")), cursor, (int) integer(body.get("limit"), 1, 100));
    }

    public static Conversation conversation(Object decoded) {
        var body = body(decoded, "sync.conversation.request",
                Set.of("syncVersion", "type", "requestId", "conversationId", "afterSeq", "limit"));
        return new Conversation(id(body.get("requestId")), id(body.get("conversationId")),
                integer(body.get("afterSeq"), 0, Long.MAX_VALUE), (int) integer(body.get("limit"), 1, 100));
    }

    private static Map<?, ?> body(Object decoded, String type, Set<String> keys) {
        if (!(decoded instanceof Map<?, ?> body) || !(body.get("syncVersion") instanceof String version)) throw invalid();
        if (!version.equals("1.0")) throw new InvalidRequest(true);
        if (!body.keySet().equals(keys) || !type.equals(body.get("type"))) throw invalid();
        return body;
    }

    private static UUID id(Object value) {
        if (!(value instanceof String text) || text.length() != 36) throw invalid();
        final UUID id;
        try { id = UUID.fromString(text); }
        catch (IllegalArgumentException malformed) { throw invalid(); }
        if (!id.toString().equalsIgnoreCase(text)) throw invalid();
        return id;
    }

    private static long integer(Object value, long minimum, long cap) {
        BigDecimal number;
        if (value instanceof BigDecimal decimal) number = decimal;
        else if (value instanceof BigInteger integer) number = new BigDecimal(integer);
        else if (value instanceof Byte || value instanceof Short || value instanceof Integer || value instanceof Long)
            number = BigDecimal.valueOf(((Number) value).longValue());
        else throw invalid(); // Float/Double may already have lost precision; never silently truncate them.
        if (number.compareTo(BigDecimal.valueOf(minimum)) < 0 || number.stripTrailingZeros().scale() > 0) throw invalid();
        return number.compareTo(BigDecimal.valueOf(cap)) >= 0 ? cap : number.longValueExact();
    }
}
