package io.github.milkychocolate.plugworldim.core.persistence;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.apache.ibatis.annotations.Param;

/** Group creation SQL; all operations share the caller's Spring transaction. */
public interface GroupMapper {
    List<UUID> lockUsers(@Param("users") List<UUID> users);
    boolean friends(@Param("actor") UUID actor, @Param("target") UUID target);
    Receipt receipt(@Param("actor") UUID actor, @Param("request") UUID request);
    Conversation creation(@Param("actor") UUID actor, @Param("request") UUID request);
    int insertGroup(@Param("conversation") UUID conversation, @Param("actor") UUID actor, @Param("request") UUID request);
    int insertMember(@Param("conversation") UUID conversation, @Param("user") UUID user, @Param("role") String role);
    Instant insertReceipt(@Param("actor") UUID actor, @Param("request") UUID request,
                          @Param("conversation") UUID conversation, @Param("targets") String targets, @Param("added") String added);
    List<Member> members(@Param("conversation") UUID conversation);
    int insertEvent(@Param("recipient") UUID recipient, @Param("eventId") UUID eventId,
                    @Param("kind") String kind, @Param("conversation") UUID conversation,
                    @Param("revision") long revision, @Param("member") UUID member);
    record Receipt(UUID conversationId, String targetsJson, String addedJson, Instant createdAt) { }
    record Conversation(UUID conversationId, String kind, UUID createdBy, UUID requestId, long revision) { }
    record Member(UUID userId, String role, boolean active, long revision) { }
}
