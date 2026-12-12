package io.github.milkychocolate.plugworldim.auth;

import java.util.UUID;

/** Adapter port for the Outbox module. Implementations must join the caller's transaction. */
@FunctionalInterface
public interface RevocationWriter {
    void enqueue(UUID eventId, UUID userId, UUID sessionId, String reason);
}
