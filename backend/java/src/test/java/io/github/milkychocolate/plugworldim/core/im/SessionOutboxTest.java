package io.github.milkychocolate.plugworldim.core.im;

import java.util.Map;
import java.util.UUID;

/** Event contract checks only; this does not simulate or validate a database transaction. */
public final class SessionOutboxTest {
    private static int checks;
    private static void check(boolean value) { if (!value) throw new AssertionError(); checks++; }
    private static void rejectNull(Runnable action) {
        try { action.run(); }
        catch (NullPointerException expected) { checks++; return; }
        throw new AssertionError("Null event field accepted");
    }
    public static void main(String[] args) {
        UUID eventId = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa");
        UUID userId = UUID.fromString("bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb");
        UUID sessionId = UUID.fromString("cccccccc-cccc-4ccc-8ccc-cccccccccccc");
        for (SessionOutbox.Reason reason : SessionOutbox.Reason.values()) {
            var event = new SessionOutbox.Revocation(eventId, userId, sessionId, reason);
            check(event.eventId().equals(eventId) && event.userId().equals(userId));
            check(event.aggregateType().equals("session") && event.aggregateId().equals(sessionId));
            check(event.eventType().equals("session.revoked"));
            check(event.payload().equals(Map.of("sessionId", sessionId.toString(), "reason", reason.name())));
            try { event.payload().put("reason", "changed"); throw new AssertionError("Mutable payload"); }
            catch (UnsupportedOperationException expected) { checks++; }
        }
        rejectNull(() -> new SessionOutbox.Revocation(null, userId, sessionId, SessionOutbox.Reason.LOGOUT));
        rejectNull(() -> new SessionOutbox.Revocation(eventId, null, sessionId, SessionOutbox.Reason.LOGOUT));
        rejectNull(() -> new SessionOutbox.Revocation(eventId, userId, null, SessionOutbox.Reason.LOGOUT));
        rejectNull(() -> new SessionOutbox.Revocation(eventId, userId, sessionId, null));
        System.out.println("SessionOutbox event checks passed: " + checks);
    }
}
