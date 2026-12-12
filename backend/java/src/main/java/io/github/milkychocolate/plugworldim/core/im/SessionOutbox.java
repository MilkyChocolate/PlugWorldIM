package io.github.milkychocolate.plugworldim.core.im;

import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * CoreAuth integration contract. No persistence implementation is registered yet.
 * Implementations must require an existing Spring transaction and use its DataSource
 * for both Outbox and user event inserts. Any failure must roll back the caller's
 * session update. This method neither commits nor publishes to NATS.
 */
public interface SessionOutbox {
    void enqueueRevocation(Revocation event);

    enum Reason { LOGOUT, REPLACED, REVOKED }

    /** Identifiers are supplied by the authenticated session operation, not by a client payload. */
    record Revocation(UUID eventId, UUID userId, UUID sessionId, Reason reason) {
        public Revocation {
            Objects.requireNonNull(eventId, "eventId");
            Objects.requireNonNull(userId, "userId");
            Objects.requireNonNull(sessionId, "sessionId");
            Objects.requireNonNull(reason, "reason");
        }

        public String eventType() { return "session.revoked"; }
        public String aggregateType() { return "session"; }
        public UUID aggregateId() { return sessionId; }

        /** Internal NATS/JSONB payload; the Gateway owns any WSS envelope wrapping. */
        public Map<String, String> payload() {
            return Map.of("sessionId", sessionId.toString(), "reason", reason.name());
        }
    }
}
