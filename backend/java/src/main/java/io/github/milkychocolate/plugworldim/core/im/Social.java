package io.github.milkychocolate.plugworldim.core.im;

import io.github.milkychocolate.plugworldim.auth.ApiFailure;
import io.github.milkychocolate.plugworldim.auth.AuthService;
import io.github.milkychocolate.plugworldim.core.persistence.FriendMapper;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.transaction.support.TransactionTemplate;

/** Transaction core. HTTP representation and production registration are separate integrations. */
public final class Social {
    private final FriendMapper friends;
    private final AuthService auth;
    private final TransactionTemplate transaction;

    public Social(FriendMapper friends, AuthService auth, TransactionTemplate transaction) {
        this.friends = Objects.requireNonNull(friends);
        this.auth = Objects.requireNonNull(auth);
        this.transaction = Objects.requireNonNull(transaction);
    }

    public AddResult add(String token, UUID targetUserId) {
        if (targetUserId == null) throw failure(400, "VALIDATION_FAILED");
        UUID actor = identity(token);
        if (actor.equals(targetUserId)) throw failure(422, "FRIEND_SELF_NOT_ALLOWED");
        return Objects.requireNonNull(transaction.execute(status -> {
            // PostgreSQL uuid ordering is unsigned; UUID.compareTo is not compatible.
            List<UUID> ordered = friends.lockUsers(actor, targetUserId);
            identity(token); // Login replacement may have committed while acquiring the locks.
            if (ordered.size() != 2 || !ordered.contains(actor) || !ordered.contains(targetUserId))
                throw failure(404, "USER_NOT_FOUND");
            UUID low = ordered.getFirst(), high = ordered.getLast();
            var relationship = friends.lockFriendship(low, high);
            var direct = friends.lockDirect(low, high);
            boolean created = relationship == null;
            if (direct == null) {
                if (!created) throw conflict();
                UUID id = UUID.randomUUID();
                one(friends.insertDirect(id, low, high, actor));
                for (UUID user : ordered)
                    one(friends.insertMember(id, user, user.equals(actor) ? "OWNER" : "MEMBER"));
                direct = Objects.requireNonNull(friends.lockDirect(low, high));
            }
            if (!low.equals(direct.lowUserId()) || !high.equals(direct.highUserId())) throw conflict();
            validateMembers(direct, ordered);
            if (created) {
                one(friends.insertFriendship(low, high, direct.conversationId()));
                relationship = Objects.requireNonNull(friends.lockFriendship(low, high));
            }
            if (!direct.conversationId().equals(relationship.conversationId())
                    || !low.equals(relationship.lowUserId()) || !high.equals(relationship.highUserId())) throw conflict();
            if (created) {
                for (UUID recipient : ordered) {
                    one(friends.insertEvent(recipient, UUID.randomUUID(), "friend.changed",
                            direct.conversationId(), relationship.revision()));
                    one(friends.insertEvent(recipient, UUID.randomUUID(), "conversation.changed",
                            direct.conversationId(), direct.revision()));
                }
            }
            identity(token);
            return new AddResult(direct.conversationId(), low, high, created);
        }));
    }

    public List<FriendMapper.FriendView> list(String token) {
        UUID actor = identity(token);
        return Objects.requireNonNull(transaction.execute(status -> {
            friends.lockUsers(actor, actor);
            identity(token);
            return List.copyOf(friends.list(actor));
        }));
    }

    private UUID identity(String token) { return UUID.fromString(auth.authenticate(token).userId()); }
    private void validateMembers(FriendMapper.Direct direct, List<UUID> users) {
        var members = friends.lockMembers(direct.conversationId());
        if (members.size() != 2 || !users.contains(direct.createdBy())) throw conflict();
        for (int i = 0; i < users.size(); i++) {
            var member = members.get(i);
            String expectedRole = member.userId().equals(direct.createdBy()) ? "OWNER" : "MEMBER";
            if (!users.get(i).equals(member.userId()) || !member.active() || !expectedRole.equals(member.role()))
                throw conflict();
        }
    }
    private static void one(int count) {
        if (count != 1) throw new IllegalStateException("Unexpected Social affected row count");
    }
    private static ApiFailure conflict() { return failure(409, "FRIENDSHIP_STATE_CONFLICT"); }
    private static ApiFailure failure(int status, String code) { return new ApiFailure(status, code, code); }
    public record AddResult(UUID directConversationId, UUID lowUserId, UUID highUserId, boolean created) { }
}
