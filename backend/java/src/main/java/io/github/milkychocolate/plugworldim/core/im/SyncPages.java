package io.github.milkychocolate.plugworldim.core.im;

import io.github.milkychocolate.plugworldim.core.persistence.SyncRows;
import java.util.*;

/** Pure validation and projection of a bounded database page. No cursor escapes a failed page. */
final class SyncPages {
    private SyncPages() {}
    record UserResult(List<Map<String,Object>> events, String nextCursor, boolean hasMore) {}
    record ConversationResult(List<Map<String,Object>> messages, boolean hasMore) {}

    static UserResult user(UUID user, SyncCursor cursors, SyncRequest.User request,
                           long position, List<SyncRows.Event> rows) {
        int limit = request.limit();
        if (rows.size() > limit + 1) throw corrupt();
        long previous = position;
        Set<UUID> ids = new HashSet<>();
        List<Map<String,Object>> result = new ArrayList<>();
        for (var row : rows) {
            if (row.position() <= previous || !Set.of("friend.changed", "conversation.changed",
                    "membership.changed").contains(row.kind()) || !row.kind().equals(row.payloadKind())) throw corrupt();
            previous = row.position();
            UUID event = uuid(row.eventId()), subject = uuid(row.subjectId());
            if (!ids.add(event)) throw corrupt();
            long revision = revision(row.revision());
            UUID member = "membership.changed".equals(row.kind()) ? uuid(row.memberId()) : null;
            // The 1.0 SDK rejects extra keys. Until the access-loss contract is agreed,
            // fail closed rather than send a misleading success or advance past this event.
            if (!row.subjectExists()) throw corrupt();
            if (!row.accessible()) throw new AccessUnavailable();
            if (result.size() == limit) continue; // Validate lookahead, but never return its cursor.
            Map<String,Object> item = new LinkedHashMap<>();
            item.put("eventId", event);
            item.put("cursor", cursors.encode(user, row.position()));
            item.put("kind", row.kind());
            item.put("subjectId", subject);
            item.put("revision", revision);
            if (member != null) item.put("userId", member);
            result.add(Map.copyOf(item));
        }
        return new UserResult(List.copyOf(result), result.isEmpty() ? request.cursor()
                : (String) result.getLast().get("cursor"), rows.size() > limit);
    }

    static ConversationResult conversation(SyncRequest.Conversation request, long nextSeq,
                                            List<SyncRows.Message> rows) {
        if (nextSeq < 1) throw corrupt();
        long head = nextSeq - 1;
        long after = request.afterSeq();
        int limit = request.limit();
        int expected = after >= head ? 0 : (int) Math.min(head - after, (long) limit + 1);
        if (rows.size() != expected) throw corrupt();
        long previous = after;
        Set<UUID> ids = new HashSet<>(), requests = new HashSet<>();
        List<Map<String,Object>> result = new ArrayList<>();
        for (var row : rows) {
            if (row.seq() != Math.addExact(previous, 1) || !request.conversationId().equals(row.conversationId())
                    || row.messageId() == null || row.requestId() == null || row.senderId() == null
                    || !ids.add(row.messageId()) || !requests.add(row.requestId())
                    || row.createdAt() == null || !"TEXT".equals(row.kind()) || row.text() == null
                    || row.text().isEmpty() || row.text().codePointCount(0, row.text().length()) > 4096) throw corrupt();
            previous = row.seq();
            if (result.size() == limit) continue;
            result.add(Map.of("conversationId", row.conversationId(), "seq", row.seq(), "messageId", row.messageId(),
                    "senderId", row.senderId(), "requestId", row.requestId(), "createdAt", row.createdAt().toString(),
                    "content", Map.of("kind", row.kind(), "text", row.text())));
        }
        return new ConversationResult(List.copyOf(result), rows.size() > limit);
    }

    private static UUID uuid(String text) {
        if (text == null || text.length() != 36) throw corrupt();
        try {
            UUID id = UUID.fromString(text);
            if (!id.toString().equalsIgnoreCase(text)) throw corrupt();
            return id;
        } catch (IllegalArgumentException malformed) { throw corrupt(); }
    }

    private static long revision(String text) {
        if (text == null || !text.matches("[1-9][0-9]{0,18}")) throw corrupt();
        try { return Long.parseLong(text); }
        catch (NumberFormatException malformed) { throw corrupt(); }
    }

    // Internal diagnostic only: the 1.0 HTTP contract still returns a generic 500.
    // No subject ID, membership data or cursor is exposed by this exception.
    static final class AccessUnavailable extends IllegalStateException {
        AccessUnavailable() { super("Sync event access unavailable"); }
    }

    private static IllegalStateException corrupt() { return new IllegalStateException("Persisted sync page is inconsistent"); }
}
