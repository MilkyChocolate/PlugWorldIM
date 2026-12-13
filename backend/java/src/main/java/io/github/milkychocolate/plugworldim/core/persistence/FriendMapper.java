package io.github.milkychocolate.plugworldim.core.persistence;

import java.util.List;
import java.util.UUID;
import org.apache.ibatis.annotations.Param;

/** Social SQL only; every mutation participates in the caller's Spring transaction. */
public interface FriendMapper {
    List<UUID> lockUsers(@Param("actor") UUID actor, @Param("target") UUID target);
    Friendship lockFriendship(@Param("low") UUID low, @Param("high") UUID high);
    Direct lockDirect(@Param("low") UUID low, @Param("high") UUID high);
    List<Member> lockMembers(@Param("conversation") UUID conversation);
    int insertDirect(@Param("id") UUID id, @Param("low") UUID low, @Param("high") UUID high, @Param("actor") UUID actor);
    int insertFriendship(@Param("low") UUID low, @Param("high") UUID high, @Param("conversation") UUID conversation);
    int insertMember(@Param("conversation") UUID conversation, @Param("user") UUID user, @Param("role") String role);
    int insertEvent(@Param("recipient") UUID recipient, @Param("eventId") UUID eventId,
                    @Param("kind") String kind, @Param("subject") UUID subject, @Param("revision") long revision);
    List<FriendView> list(@Param("actor") UUID actor);

    record Friendship(UUID conversationId, UUID lowUserId, UUID highUserId, long revision) { }
    record Direct(UUID conversationId, UUID lowUserId, UUID highUserId, UUID createdBy, long revision) { }
    record Member(UUID userId, String role, boolean active) { }
    /** Public profile fields only, plus internal canonical relationship identifiers. */
    record FriendView(UUID userId, String username, String displayName, UUID directConversationId,
                      UUID lowUserId, UUID highUserId) { }
}
