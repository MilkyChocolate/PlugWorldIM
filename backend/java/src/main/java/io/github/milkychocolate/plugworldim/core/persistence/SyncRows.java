package io.github.milkychocolate.plugworldim.core.persistence;

import java.time.Instant;
import java.util.UUID;

/** Raw persisted projections; validation belongs to the sync page assembler. */
public final class SyncRows {
    private SyncRows() {}

    public record Event(long position, String kind, String payloadKind, String eventId,
                        String subjectId, String revision, String memberId, boolean subjectExists, boolean accessible) {}

    public record Message(UUID conversationId, long seq, UUID messageId, UUID senderId,
                          UUID requestId, Instant createdAt, String kind, String text) {}
}
