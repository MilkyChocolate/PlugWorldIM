package io.github.milkychocolate.plugworldim;

import io.github.milkychocolate.plugworldim.auth.ApiFailure;
import io.github.milkychocolate.plugworldim.core.im.Groups;
import java.nio.file.Path;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.transaction.UnexpectedRollbackException;
import static org.assertj.core.api.Assertions.*;

/** Formal PG16 migrations, real Core LOGIN/XML and actual concurrent transactions. */
class GroupCreatePostgresTest {
    @TempDir static Path directory;
    static GroupCreateDatabase db;
    static final UUID A=UUID.fromString("7fffffff-ffff-ffff-ffff-ffffffffffff");
    static final UUID B=UUID.fromString("80000000-0000-0000-0000-000000000000");
    static final UUID C=UUID.fromString("00000000-0000-0000-0000-000000000001");
    static String a,b,c;
    @BeforeAll static void start()throws Exception {db=new GroupCreateDatabase(directory);}
    @AfterAll static void stop()throws Exception {if(db!=null) db.close();}
    @BeforeEach void clean()throws Exception {db.clear();a=db.seed(A,"alice");b=db.seed(B,"bob");c=db.seed(C,"charlie");db.friend(a,B);db.friend(a,C);}
    @AfterEach void faultCleanup() {db.removeFault();}
    static Groups.CreateResult create(UUID request,UUID... targets) {return db.groups.create(a,request,List.of(targets));}
    static void code(org.assertj.core.api.ThrowableAssert.ThrowingCallable operation,String expected) {
        assertThatThrownBy(operation).isInstanceOf(ApiFailure.class).hasMessage(expected);
    }
    @Test void restrictedLoginHasFormalSchemaWithoutOwnerOrDdlRights() {
        assertThat(db.core.queryForObject("SELECT current_user",String.class)).isEqualTo("pwim_group_create_core");
        assertThat(db.admin.queryForObject("SELECT count(*) FROM pwim_migration.history",Integer.class)).isEqualTo(2);
        assertThat(db.core.queryForObject("SELECT rolsuper OR rolcreatedb OR rolcreaterole OR rolbypassrls FROM pg_roles WHERE rolname=current_user",Boolean.class)).isFalse();
        assertThatThrownBy(()->db.core.execute("CREATE TABLE group_forbidden(id int)")).isInstanceOf(org.springframework.dao.DataAccessException.class);
        assertThat(db.admin.queryForObject("SELECT tableowner FROM pg_tables WHERE tablename='group_operation_receipts'",String.class)).isEqualTo("pwim_group_create_migrator");
    }
    @Test void createInitialRolesCanonicalIdsReceiptsAndMemberSpecificEvents()throws Exception {
        UUID request=UUID.randomUUID();var result=create(request,B,C,B);
        assertThat(result.requestId()).isEqualTo(request);assertThat(result.addedMemberUserIds()).containsExactly(C,A,B);
        assertThat(result.createdAt()).isBeforeOrEqualTo(Instant.now());assertThat(db.groupCount()).isEqualTo(1);
        assertThat(db.admin.queryForList("SELECT role FROM conversation_members WHERE conversation_id=? ORDER BY user_id",String.class,result.conversationId())).containsExactly("MEMBER","OWNER","MEMBER");
        assertThat(db.admin.queryForObject("SELECT target_user_ids::text FROM group_operation_receipts",String.class)).isEqualTo("{"+C+","+B+"}");
        assertThat(db.count("user_sync_events")).isEqualTo(12);assertThat(db.count("outbox_events")).isZero();
        assertThat(db.admin.queryForObject("SELECT count(DISTINCT payload->>'eventId') FROM user_sync_events",Integer.class)).isEqualTo(12);
        assertThat(db.admin.queryForObject("SELECT count(*) FROM user_sync_events WHERE payload->>'subjectId'<>? OR payload->>'kind'<>event_type OR (payload->>'revision')::bigint<>1",Integer.class,result.conversationId().toString())).isZero();
        for(UUID recipient:List.of(C,A,B)) {
            assertThat(db.admin.queryForObject("SELECT count(*) FROM user_sync_events WHERE user_id=? AND event_type='conversation.changed'",Integer.class,recipient)).isEqualTo(1);
            assertThat(db.admin.queryForList("SELECT (payload->>'userId')::uuid FROM user_sync_events WHERE user_id=? AND event_type='membership.changed' ORDER BY (payload->>'userId')::uuid",UUID.class,recipient)).containsExactly(C,A,B);
        }
    }
    @Test void sameKeyReplaysOriginalResultAfterMembershipAndRevisionChanges() {
        UUID request=UUID.randomUUID();var first=create(request,B);
        db.admin.update("INSERT INTO conversation_members(conversation_id,user_id,role) VALUES(?,?,'MEMBER')",first.conversationId(),C);
        db.admin.update("UPDATE conversation_members SET revision=7 WHERE conversation_id=?",first.conversationId());
        db.admin.update("UPDATE conversations SET revision=9 WHERE conversation_id=?",first.conversationId());
        assertThat(create(request,B,B)).isEqualTo(first);assertThat(db.count("group_operation_receipts")).isEqualTo(1);
        assertThat(db.count("user_sync_events")).isEqualTo(6);
        assertThatThrownBy(()->first.addedMemberUserIds().add(C)).isInstanceOf(UnsupportedOperationException.class);
    }
    @Test void rawLimitPrecedesDeduplicationAndSelfIsRejectedInsteadOfRemoved() {
        UUID request=UUID.randomUUID();
        code(()->db.groups.create(a,request,Collections.nCopies(101,B)),"VALIDATION_FAILED");
        code(()->create(request,A,B),"VALIDATION_FAILED");code(()->create(request),"VALIDATION_FAILED");
        code(()->db.groups.create(a,null,List.of(B)),"VALIDATION_FAILED");
        code(()->db.groups.create(a,request,Arrays.asList(B,null)),"VALIDATION_FAILED");db.noGroupWrites();
    }
    @Test void unknownAndNonfriendRejectWholeBatchAndReplayChecksCurrentFriendship() {
        code(()->create(UUID.randomUUID(),B,UUID.randomUUID()),"AUTHORIZATION_DENIED");
        db.admin.update("DELETE FROM friendships WHERE user_low_id=? AND user_high_id=?",C,A);
        code(()->create(UUID.randomUUID(),B,C),"AUTHORIZATION_DENIED");db.noGroupWrites();
        UUID request=UUID.randomUUID();var first=create(request,B);
        db.admin.update("DELETE FROM friendships WHERE user_low_id=? AND user_high_id=?",A,B);
        code(()->create(request,B),"AUTHORIZATION_DENIED");assertThat(db.groupCount()).isEqualTo(1);
        assertThat(db.count("user_sync_events")).isEqualTo(6);assertThat(first.addedMemberUserIds()).containsExactly(A,B);
    }
    @Test void sameKeyDifferentCanonicalTargetsIsExplicitConflict() {
        UUID request=UUID.randomUUID();create(request,B);
        code(()->create(request,C),"GROUP_REQUEST_CONFLICT");assertThat(db.groupCount()).isEqualTo(1);assertThat(db.count("user_sync_events")).isEqualTo(6);
    }
    @Test void sameRequestIsIndependentAcrossActors() {
        UUID request=UUID.randomUUID();var one=create(request,B);
        var two=db.groups.create(b,request,List.of(A));
        assertThat(one.conversationId()).isNotEqualTo(two.conversationId());assertThat(db.groupCount()).isEqualTo(2);
        assertThat(db.count("group_operation_receipts")).isEqualTo(2);assertThat(db.count("user_sync_events")).isEqualTo(12);
    }
    @Test void eightConcurrentSameIdentityHaveOneImmutableResult()throws Exception {
        UUID request=UUID.randomUUID();var start=new CountDownLatch(1);var results=new ArrayList<Groups.CreateResult>();
        try(var pool=Executors.newFixedThreadPool(8)) {
            var futures=new ArrayList<Future<Groups.CreateResult>>();
            for(int i=0;i<8;i++) {boolean duplicates=i%2==0;futures.add(pool.submit(()->{start.await();return duplicates?create(request,B,C,B):create(request,C,B);}));}
            start.countDown();for(var result:futures)results.add(result.get(30,TimeUnit.SECONDS));
        }
        assertThat(results).containsOnly(results.getFirst());assertThat(db.groupCount()).isEqualTo(1);
        assertThat(db.count("group_operation_receipts")).isEqualTo(1);assertThat(db.count("user_sync_events")).isEqualTo(12);
    }
    @Test void concurrentDifferentTargetsCommitOneResultAndOneConflict()throws Exception {
        UUID request=UUID.randomUUID();var start=new CountDownLatch(1);
        try(var pool=Executors.newFixedThreadPool(2)) {
            var futures=List.of(pool.submit(()->{start.await();return create(request,B);}),pool.submit(()->{start.await();return create(request,C);}));
            start.countDown();int successes=0,conflicts=0;
            for(var future:futures) try {future.get(30,TimeUnit.SECONDS);successes++;} catch(ExecutionException failure) {
                assertThat(failure.getCause()).isInstanceOf(ApiFailure.class).hasMessage("GROUP_REQUEST_CONFLICT");conflicts++;
            }
            assertThat(successes).isEqualTo(1);assertThat(conflicts).isEqualTo(1);
        }
        assertThat(db.groupCount()).isEqualTo(1);assertThat(db.count("group_operation_receipts")).isEqualTo(1);assertThat(db.count("user_sync_events")).isEqualTo(6);
    }
    @ParameterizedTest @ValueSource(strings={"revoked","expired","epoch","token-expired"})
    void rejectedIdentityCannotReplayOrCreate(String mode)throws Exception {
        UUID request=UUID.randomUUID();create(request,B);String token=a;
        switch(mode) {
            case "revoked"->db.admin.update("UPDATE sessions SET status='REVOKED' WHERE user_id=?",A);
            case "expired"->db.admin.update("UPDATE sessions SET expires_at=now()-interval '1 second' WHERE user_id=?",A);
            case "epoch"->db.admin.update("UPDATE sessions SET session_epoch=2 WHERE user_id=?",A);
            case "token-expired"->{UUID sid=db.admin.queryForObject("SELECT session_id FROM sessions WHERE user_id=?",UUID.class,A);token=db.token(A,sid,Instant.now().getEpochSecond()-100,Instant.now().getEpochSecond()-1);}
        }
        String invalidToken=token, expected=mode.equals("epoch")?"AUTH_SESSION_EPOCH_STALE":mode.equals("token-expired")?"AUTH_TOKEN_EXPIRED":"AUTH_SESSION_REVOKED";
        code(()->db.groups.create(invalidToken,request,List.of(B)),expected);
        code(()->db.groups.create(invalidToken,UUID.randomUUID(),List.of(B)),expected);assertThat(db.groupCount()).isEqualTo(1);assertThat(db.count("user_sync_events")).isEqualTo(6);
    }
    @Test void missingOriginalReceiptFailsWithoutRecreation() {
        UUID request=UUID.randomUUID();create(request,B);db.admin.execute("DELETE FROM group_operation_receipts");
        assertThatThrownBy(()->create(request,B)).isInstanceOf(IllegalStateException.class);
        assertThat(db.groupCount()).isEqualTo(1);assertThat(db.count("group_operation_receipts")).isZero();assertThat(db.count("user_sync_events")).isEqualTo(6);
    }
    @Test void malformedPersistedReceiptOrderIsNotSilentlyNormalized() {
        UUID request=UUID.randomUUID();create(request,B,C);
        db.admin.update("UPDATE group_operation_receipts SET target_user_ids=?::uuid[]","{"+B+","+C+"}");
        assertThatThrownBy(()->create(request,B,C)).isInstanceOf(IllegalStateException.class);
        assertThat(db.groupCount()).isEqualTo(1);assertThat(db.count("user_sync_events")).isEqualTo(12);
    }
    @ParameterizedTest @ValueSource(strings={"conversation","member","receipt","conversation-event","membership-event","second-recipient","commit"})
    void anyWriteOrDeferredCommitFailureRollsBackEverythingAndRetrySucceeds(String stage) {
        UUID request=UUID.randomUUID();db.fail(stage);
        assertThatThrownBy(()->create(request,B)).isInstanceOf(RuntimeException.class);db.noGroupWrites();
        db.removeFault();create(request,B);assertThat(db.groupCount()).isEqualTo(1);assertThat(db.count("group_operation_receipts")).isEqualTo(1);assertThat(db.count("user_sync_events")).isEqualTo(6);
    }
    @Test void outerCallerCannotCatchFailureAndCommitThePartialGroup() {
        db.fail("membership-event");
        assertThatThrownBy(()->db.transaction.executeWithoutResult(status->{
            try {create(UUID.randomUUID(),B);} catch(RuntimeException expected) { /* Required nested transaction stays rollback-only. */ }
        })).isInstanceOf(UnexpectedRollbackException.class);db.noGroupWrites();
    }
    @Test void differentActorsShareRecipientLockBeforeAnyCursorAllocation()throws Exception {
        try(var lock=Objects.requireNonNull(db.admin.getDataSource()).getConnection();var pool=Executors.newFixedThreadPool(2)) {
            lock.setAutoCommit(false);
            try(var statement=lock.prepareStatement("SELECT user_id FROM users WHERE user_id=? FOR UPDATE")){statement.setObject(1,A);statement.executeQuery().close();}
            var first=pool.submit(()->create(UUID.randomUUID(),B));
            var second=pool.submit(()->db.groups.create(b,UUID.randomUUID(),List.of(A)));
            try {db.awaitBlocked(2);assertThat(first.isDone()).isFalse();assertThat(second.isDone()).isFalse();db.noGroupWrites();}
            finally {lock.commit();}
            first.get(30,TimeUnit.SECONDS);second.get(30,TimeUnit.SECONDS);
        }
        assertThat(db.count("user_sync_events")).isEqualTo(12);
        var subjects=db.admin.queryForList("SELECT payload->>'subjectId' FROM user_sync_events WHERE user_id=? ORDER BY cursor_id",String.class,A);
        assertThat(new HashSet<>(subjects.subList(0,3))).hasSize(1);assertThat(new HashSet<>(subjects.subList(3,6))).hasSize(1);
        assertThat(subjects.getFirst()).isNotEqualTo(subjects.getLast());
    }
    @Test void sessionIsRevalidatedAfterRealUserLockWait()throws Exception {
        try(var lock=Objects.requireNonNull(db.admin.getDataSource()).getConnection();var pool=Executors.newSingleThreadExecutor()) {
            lock.setAutoCommit(false);
            try(var statement=lock.prepareStatement("SELECT user_id FROM users WHERE user_id=? FOR UPDATE")){statement.setObject(1,A);statement.executeQuery().close();}
            var future=pool.submit(()->create(UUID.randomUUID(),B));
            try {db.awaitBlocked(1);db.admin.update("UPDATE sessions SET session_epoch=2 WHERE user_id=?",A);db.noGroupWrites();}
            finally {lock.commit();}
            assertThatThrownBy(()->future.get(30,TimeUnit.SECONDS)).isInstanceOf(ExecutionException.class).hasCauseInstanceOf(ApiFailure.class).hasRootCauseMessage("AUTH_SESSION_EPOCH_STALE");
        }
        db.noGroupWrites();
    }
}
