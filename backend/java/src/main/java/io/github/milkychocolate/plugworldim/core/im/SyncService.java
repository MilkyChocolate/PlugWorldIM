package io.github.milkychocolate.plugworldim.core.im;

import io.github.milkychocolate.plugworldim.auth.ApiFailure;
import io.github.milkychocolate.plugworldim.auth.AuthService;
import io.github.milkychocolate.plugworldim.core.persistence.SyncMapper;
import io.github.milkychocolate.plugworldim.core.persistence.UserMapper;
import java.util.Objects;
import java.util.UUID;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;

/** Core-only queries. Lock before reading in separate READ COMMITTED statements. */
public final class SyncService implements SyncHttp.Queries {
    private final SyncMapper mapper;
    private final UserMapper users;
    private final AuthService auth;
    private final SyncCursor cursors;
    private final TransactionTemplate transaction;

    public SyncService(SyncMapper mapper, UserMapper users, AuthService auth, SyncCursor cursors,
                       DataSourceTransactionManager manager) {
        this.mapper = Objects.requireNonNull(mapper);
        this.users = Objects.requireNonNull(users);
        this.auth = Objects.requireNonNull(auth);
        this.cursors = Objects.requireNonNull(cursors);
        transaction = new TransactionTemplate(Objects.requireNonNull(manager));
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        transaction.setTimeout(10);
    }

    @Override public SyncHttp.UserPage user(String token, SyncRequest.User request, long position) {
        UUID user = identity(token);
        if (cursors.decode(user, request.cursor()) != position || request.limit() < 1 || request.limit() > 100)
            throw invalid();
        return Objects.requireNonNull(transaction.execute(status -> {
            lockIdentity(token, user);
            if (position != 0 && !mapper.cursorExists(user, position)) throw invalid();
            var page = SyncPages.user(user, cursors, request, position,
                    mapper.userEvents(user, position, request.limit() + 1));
            recheck(token, user);
            return new SyncHttp.UserPage(page.events(), page.nextCursor(), page.hasMore());
        }));
    }

    @Override public SyncHttp.ConversationPage conversation(String token, SyncRequest.Conversation request) {
        UUID user = identity(token);
        if (request.afterSeq() < 0 || request.limit() < 1 || request.limit() > 100) throw invalid();
        return Objects.requireNonNull(transaction.execute(status -> {
            lockIdentity(token, user);
            // Do not lock arbitrary conversations for a non-member. Producers lock users first.
            if (!mapper.activeMember(user, request.conversationId())) throw denied();
            Long next = mapper.lockNextSequence(request.conversationId());
            if (next == null || !mapper.activeMember(user, request.conversationId())) throw denied();
            if (next < 1) throw new IllegalStateException("Invalid conversation head");
            var page = SyncPages.conversation(request, next,
                    mapper.messages(request.conversationId(), request.afterSeq(), request.limit() + 1));
            recheck(token, user);
            return new SyncHttp.ConversationPage(page.messages(), page.hasMore());
        }));
    }

    private UUID identity(String token) { return UUID.fromString(auth.authenticate(token).userId()); }
    private void recheck(String token, UUID user) {
        if (!user.equals(identity(token))) throw new ApiFailure(401, "AUTH_TOKEN_INVALID", "Invalid session.");
    }
    private void lockIdentity(String token, UUID user) {
        if (!user.equals(users.lockUser(user))) throw new ApiFailure(401, "AUTH_SESSION_REVOKED", "Session has been revoked.");
        recheck(token, user);
    }
    private static ApiFailure invalid() { return new ApiFailure(400, "VALIDATION_FAILED", "Invalid sync request."); }
    private static ApiFailure denied() { return new ApiFailure(403, "AUTHORIZATION_DENIED", "Conversation is unavailable."); }
}
