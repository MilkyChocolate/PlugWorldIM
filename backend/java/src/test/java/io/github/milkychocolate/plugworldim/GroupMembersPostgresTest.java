package io.github.milkychocolate.plugworldim;

import io.github.milkychocolate.plugworldim.auth.ApiFailure;
import io.github.milkychocolate.plugworldim.core.im.Groups;
import io.github.milkychocolate.plugworldim.core.persistence.GroupMapper;
import java.lang.reflect.*;
import java.nio.file.Path;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import static org.assertj.core.api.Assertions.*;

class GroupMembersPostgresTest {
    static final UUID A=UUID.fromString("10000000-0000-0000-0000-000000000001"), B=UUID.fromString("80000000-0000-0000-0000-000000000002"), C=UUID.fromString("f0000000-0000-0000-0000-000000000003"), D=UUID.fromString("50000000-0000-0000-0000-000000000004");
    @TempDir static Path directory;
    static GroupMembersDatabase db;
    String a,b,c,d;UUID group;
    @BeforeAll static void start()throws Exception {db=new GroupMembersDatabase(directory);}
    @AfterAll static void stop()throws Exception {if(db!=null)db.close();}
    @BeforeEach void seed()throws Exception {
        db.clear();a=db.seed(A,"alice");b=db.seed(B,"bob");c=db.seed(C,"charlie");d=db.seed(D,"david");
        db.friend(a,B);db.friend(a,C);db.friend(a,D);db.friend(b,C);db.friend(b,D);
        group=db.groups.create(a,UUID.randomUUID(),List.of(B)).conversationId();db.admin.execute("DELETE FROM user_sync_events");
    }
    @AfterEach void cleanFault(){db.removeFault();}
    int events(){return db.count("user_sync_events");}
    int receipts(){return db.admin.queryForObject("SELECT count(*) FROM group_operation_receipts WHERE operation='ADD'",Integer.class);}
    long revision(){return db.admin.queryForObject("SELECT revision FROM conversations WHERE conversation_id=?",Long.class,group);}
    static void denied(Runnable work){assertThatThrownBy(work::run).isInstanceOfSatisfying(ApiFailure.class,e->assertThat(e.status).isEqualTo(403));}
    @Test void realRoleAndAtomicEventsAndImmutableReplay() {
        assertThat(db.core.queryForObject("SELECT current_user",String.class)).isEqualTo("pwim_group_members_core");
        UUID key=UUID.randomUUID();var result=db.groups.add(a,group,key,List.of(C,C));
        assertThat(result.addedMemberUserIds()).containsExactly(C);assertThat(revision()).isEqualTo(2);assertThat(events()).isEqualTo(6);assertThat(receipts()).isEqualTo(1);
        assertThat(db.admin.queryForList("SELECT DISTINCT payload->>'userId' FROM user_sync_events WHERE event_type='membership.changed'",String.class)).containsExactly(C.toString());
        assertThat(db.admin.queryForObject("SELECT count(*) FROM user_sync_events WHERE event_type='membership.changed' AND payload->>'revision'='1'",Integer.class)).isEqualTo(3);
        assertThat(db.admin.queryForObject("SELECT count(*) FROM user_sync_events WHERE event_type='conversation.changed' AND payload->>'revision'='2'",Integer.class)).isEqualTo(3);
        db.groups.add(b,group,UUID.randomUUID(),List.of(D));int before=events();
        assertThat(db.groups.add(a,group,key,List.of(C))).isEqualTo(result);assertThat(events()).isEqualTo(before);
        assertThatThrownBy(()->result.addedMemberUserIds().add(D)).isInstanceOf(UnsupportedOperationException.class);
        assertThat(db.count("outbox_events")).isZero();
    }
    @Test void existingMemberNoopStillChecksFriendship() {
        var r=db.groups.add(a,group,UUID.randomUUID(),List.of(B));assertThat(r.addedMemberUserIds()).isEmpty();assertThat(receipts()).isEqualTo(1);assertThat(events()).isZero();assertThat(revision()).isEqualTo(1);
        db.admin.execute("DELETE FROM friendships");denied(()->db.groups.add(a,group,r.requestId(),List.of(B)));
    }
    @Test void reactivationIncrementsRevisionAndRenewsJoinedAt() {
        db.groups.add(a,group,UUID.randomUUID(),List.of(C));
        db.admin.update("UPDATE conversation_members SET left_at=now(),revision=5,joined_at=now()-interval '1 day' WHERE conversation_id=? AND user_id=?",group,C);
        Instant before=db.admin.queryForObject("SELECT joined_at FROM conversation_members WHERE conversation_id=? AND user_id=?",Instant.class,group,C);
        db.admin.execute("DELETE FROM user_sync_events");db.groups.add(a,group,UUID.randomUUID(),List.of(C));
        assertThat(db.admin.queryForObject("SELECT revision FROM conversation_members WHERE conversation_id=? AND user_id=?",Long.class,group,C)).isEqualTo(6);
        assertThat(db.admin.queryForObject("SELECT joined_at FROM conversation_members WHERE conversation_id=? AND user_id=?",Instant.class,group,C)).isAfter(before);
        assertThat(db.admin.queryForList("SELECT DISTINCT payload->>'revision' FROM user_sync_events WHERE event_type='membership.changed'",String.class)).containsExactly("6");
    }
    @Test void authorizationAndMixedBatch() {
        denied(()->db.groups.add(c,group,UUID.randomUUID(),List.of(D)));denied(()->db.groups.add(a,UUID.randomUUID(),UUID.randomUUID(),List.of(C)));
        UUID direct=db.social.add(a,C).directConversationId();denied(()->db.groups.add(a,direct,UUID.randomUUID(),List.of(C)));
        denied(()->db.groups.add(a,group,UUID.randomUUID(),List.of(C,UUID.randomUUID())));assertThat(receipts()).isZero();
        db.admin.update("DELETE FROM friendships WHERE user_high_id=? OR user_low_id=?",C,C);denied(()->db.groups.add(a,group,UUID.randomUUID(),List.of(C)));
    }
    @Test void validationAndConflictAndScopes() {
        for(List<UUID> targets:List.of(List.<UUID>of(),List.of(A),Collections.nCopies(101,C)))
            assertThatThrownBy(()->db.groups.add(a,group,UUID.randomUUID(),targets)).isInstanceOfSatisfying(ApiFailure.class,e->assertThat(e.status).isEqualTo(400));
        UUID key=UUID.randomUUID();db.groups.add(a,group,key,List.of(C));
        assertThatThrownBy(()->db.groups.add(a,group,key,List.of(D))).isInstanceOfSatisfying(ApiFailure.class,e->assertThat(e.code).isEqualTo("GROUP_REQUEST_CONFLICT"));
        assertThat(db.groups.add(b,group,key,List.of(C)).addedMemberUserIds()).isEmpty();
        UUID other=db.groups.create(a,UUID.randomUUID(),List.of(B)).conversationId();assertThat(db.groups.add(a,other,key,List.of(C)).addedMemberUserIds()).containsExactly(C);
    }
    @Test void concurrentSameKeyAndOverlappingActors()throws Exception {
        UUID key=UUID.randomUUID();var gate=new CyclicBarrier(8);var results=new ArrayList<Future<Groups.CreateResult>>();
        try(var pool=Executors.newFixedThreadPool(8)) {for(int i=0;i<8;i++)results.add(pool.submit(()->{gate.await(10,TimeUnit.SECONDS);return db.groups.add(a,group,key,List.of(C));}));var first=results.getFirst().get(20,TimeUnit.SECONDS);for(var result:results)assertThat(result.get(20,TimeUnit.SECONDS)).isEqualTo(first);}
        assertThat(receipts()).isEqualTo(1);assertThat(events()).isEqualTo(6);
        var two=new CyclicBarrier(2);
        try(var pool=Executors.newFixedThreadPool(2)){var left=pool.submit(()->{two.await();return db.groups.add(a,group,UUID.randomUUID(),List.of(D));});var right=pool.submit(()->{two.await();return db.groups.add(b,group,UUID.randomUUID(),List.of(D));});assertThat(left.get(20,TimeUnit.SECONDS).addedMemberUserIds().size()+right.get(20,TimeUnit.SECONDS).addedMemberUserIds().size()).isEqualTo(1);}
        assertThat(events()).isEqualTo(14);assertThat(revision()).isEqualTo(3);
    }
    @ParameterizedTest @ValueSource(strings={"conversation","member","receipt","conversation-event","membership-event","second-recipient","commit"})
    void rollbackAtEveryWriteAndCommit(String stage) {
        db.fail(stage);UUID key=UUID.randomUUID();assertThatThrownBy(()->db.groups.add(a,group,key,List.of(C))).isInstanceOf(RuntimeException.class);
        assertThat(receipts()).isZero();assertThat(events()).isZero();assertThat(revision()).isEqualTo(1);
        assertThat(db.mapper.activeMemberIds(group)).containsExactly(A,B);db.removeFault();assertThat(db.groups.add(a,group,key,List.of(C)).addedMemberUserIds()).containsExactly(C);
    }
    @Test void callerCatchCannotCommitPartialOperation() {
        db.fail("receipt");assertThatThrownBy(()->db.transaction.execute(s->{try{db.groups.add(a,group,UUID.randomUUID(),List.of(C));}catch(RuntimeException expected){}return null;})).isInstanceOf(org.springframework.transaction.UnexpectedRollbackException.class);
        assertThat(receipts()).isZero();assertThat(events()).isZero();assertThat(db.mapper.activeMemberIds(group)).containsExactly(A,B);
    }
    @Test void productionProducerExpansionRetriesWithoutMissingNewRecipient()throws Exception {
        var preRead=new CountDownLatch(1);var proceed=new CountDownLatch(1);var reads=new AtomicInteger();
        GroupMapper intercepted=(GroupMapper)Proxy.newProxyInstance(GroupMapper.class.getClassLoader(),new Class<?>[]{GroupMapper.class},(p,m,args)->{
            Object out;try{out=m.invoke(db.mapper,args);}catch(InvocationTargetException e){throw e.getCause();}
            if(m.getName().equals("activeMemberIds") && reads.incrementAndGet()==1){preRead.countDown();if(!proceed.await(15,TimeUnit.SECONDS))throw new AssertionError("Producer gate timed out");}return out;
        });
        var delayed=new Groups(intercepted,db.auth,db.transaction);
        try(var pool=Executors.newSingleThreadExecutor()) {
            var pending=pool.submit(()->delayed.add(b,group,UUID.randomUUID(),List.of(D)));
            assertThat(preRead.await(10,TimeUnit.SECONDS)).isTrue();db.groups.add(a,group,UUID.randomUUID(),List.of(C));proceed.countDown();
            assertThat(pending.get(20,TimeUnit.SECONDS).addedMemberUserIds()).containsExactly(D);
        }finally{proceed.countDown();}
        assertThat(reads.get()).isGreaterThanOrEqualTo(4);assertThat(events()).isEqualTo(14);assertThat(receipts()).isEqualTo(2);
        assertThat(db.admin.queryForObject("SELECT count(*) FROM user_sync_events WHERE user_id=? AND payload->>'userId'=?",Integer.class,C,D.toString())).isEqualTo(1);
    }
    @Test void fullVisibleTupleScanAndInvalidBoundaries() {
        db.groups.add(a,group,UUID.randomUUID(),List.of(C));
        var seen=new HashSet<String>();UUID after=null,member=null;int pages=0;boolean more;
        do {var page=db.groups.snapshot(a,UUID.randomUUID(),2,after,member);pages++;for(var row:page.items()){assertThat(seen.add(row.conversationId()+"/"+row.userId())).isTrue();assertThat(row.username()).isNotBlank();}more=page.hasMore();after=page.afterConversationId();member=page.afterMemberUserId();}while(more);
        assertThat(pages).isGreaterThan(1);assertThat(seen.size()).isEqualTo(db.admin.queryForObject("SELECT count(*) FROM conversation_members m WHERE m.left_at IS NULL AND EXISTS(SELECT 1 FROM conversation_members own WHERE own.user_id=? AND own.conversation_id=m.conversation_id AND own.left_at IS NULL)",Integer.class,A));
        assertThatThrownBy(()->db.groups.snapshot(c,UUID.randomUUID(),2,UUID.randomUUID(),A)).isInstanceOfSatisfying(ApiFailure.class,e->assertThat(e.status).isEqualTo(400));
        db.admin.update("UPDATE conversation_members SET left_at=now() WHERE conversation_id=? AND user_id=?",group,C);
        assertThat(db.groups.snapshot(c,UUID.randomUUID(),100,null,null).items()).noneMatch(r->r.conversationId().equals(group));
        assertThatThrownBy(()->db.groups.snapshot(a,UUID.randomUUID(),2,group,C)).isInstanceOf(ApiFailure.class);
    }
    @Test void emptyTerminalAndGreaterThanHundredMembersNoGlobalCap()throws Exception {
        UUID isolated=UUID.randomUUID();String isolatedToken=db.seed(isolated,"isolated");var empty=db.groups.snapshot(isolatedToken,UUID.randomUUID(),100,null,null);assertThat(empty.items()).isEmpty();assertThat(empty.hasMore()).isFalse();
        for(int i=0;i<105;i++){UUID user=UUID.randomUUID();db.admin.update("INSERT INTO users(user_id,username,display_name,password_hash) VALUES(?,?,?,'fixture')",user,"extra"+i,"Extra "+i);db.admin.update("INSERT INTO conversation_members(conversation_id,user_id,role) VALUES(?,?,'MEMBER')",group,user);}
        int total=0;UUID after=null,member=null;boolean more;do{var page=db.groups.snapshot(a,UUID.randomUUID(),100,after,member);total+=page.items().size();more=page.hasMore();after=page.afterConversationId();member=page.afterMemberUserId();}while(more);assertThat(total).isGreaterThan(100);
    }
    @Test void reactivationUpdateFailureRollsBackPriorState() {
        db.groups.add(a,group,UUID.randomUUID(),List.of(C));
        db.admin.update("UPDATE conversation_members SET left_at=now(),revision=5 WHERE conversation_id=? AND user_id=?",group,C);
        db.admin.execute("DELETE FROM user_sync_events");int baseline=receipts();long rev=revision();db.fail("reactivation");
        assertThatThrownBy(()->db.groups.add(a,group,UUID.randomUUID(),List.of(C))).isInstanceOf(RuntimeException.class);
        assertThat(db.mapper.activeMemberIds(group)).containsExactly(A,B);assertThat(receipts()).isEqualTo(baseline);assertThat(revision()).isEqualTo(rev);assertThat(events()).isZero();
        assertThat(db.admin.queryForObject("SELECT revision FROM conversation_members WHERE conversation_id=? AND user_id=?",Long.class,group,C)).isEqualTo(5);
    }
    @Test void corruptedAddReceiptFailsWithoutHealing() {
        UUID key=UUID.randomUUID();db.groups.add(a,group,key,List.of(C,D));int before=events();
        db.admin.update("UPDATE group_operation_receipts SET target_user_ids=ARRAY[?::uuid,?::uuid] WHERE actor_id=? AND operation='ADD' AND request_id=?",C,D,A,key);
        assertThatThrownBy(()->db.groups.add(a,group,key,List.of(C,D))).isInstanceOf(IllegalStateException.class);assertThat(events()).isEqualTo(before);assertThat(receipts()).isEqualTo(1);
    }
    @Test void identityEpochChangedWhileWaitingForUserLockCannotCommit()throws Exception {
        var held=new CountDownLatch(1);var release=new CountDownLatch(1);
        try(var pool=Executors.newFixedThreadPool(2)) {
            var blocker=pool.submit(()->db.transaction.execute(s->{db.mapper.lockUsers(List.of(A));held.countDown();try{if(!release.await(15,TimeUnit.SECONDS))throw new AssertionError("lock gate");}catch(InterruptedException e){throw new RuntimeException(e);}return null;}));
            assertThat(held.await(10,TimeUnit.SECONDS)).isTrue();var pending=pool.submit(()->db.groups.add(a,group,UUID.randomUUID(),List.of(C)));
            db.awaitBlocked(1);db.admin.update("UPDATE sessions SET session_epoch=session_epoch+1 WHERE user_id=?",A);release.countDown();blocker.get(15,TimeUnit.SECONDS);
            assertThatThrownBy(()->pending.get(15,TimeUnit.SECONDS)).hasCauseInstanceOf(ApiFailure.class);
        }finally{release.countDown();}
        assertThat(receipts()).isZero();assertThat(events()).isZero();assertThat(db.mapper.activeMemberIds(group)).containsExactly(A,B);
    }

}
