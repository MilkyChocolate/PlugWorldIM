package io.github.milkychocolate.plugworldim;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.milkychocolate.plugworldim.auth.ApiFailure;
import io.github.milkychocolate.plugworldim.auth.AuthService;
import io.github.milkychocolate.plugworldim.config.Config;
import io.github.milkychocolate.plugworldim.core.im.*;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import java.nio.file.Path;
import java.sql.Connection;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import javax.sql.DataSource;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import static org.assertj.core.api.Assertions.*;
import static org.awaitility.Awaitility.await;

/** Actual Core queries against the checked-in PostgreSQL migrations. */
class SyncPostgresTest {
    @TempDir static Path directory;
    static EmbeddedPostgres pg;
    static ConfigurableApplicationContext context;
    static DataSource source;
    static JdbcTemplate db;
    static AuthService auth;
    static SyncService service;
    static SyncCursor cursors;
    static MessageService messages;
    static final ObjectMapper JSON = new ObjectMapper();
    record Fixture(UUID user, UUID other, UUID conversation, String token, String otherToken) {}

    @BeforeAll static void start() throws Exception {
        pg = EmbeddedPostgres.builder().setPort(0).start();
        try {
            CoreOutboxWiringTest.migrate(pg.getPostgresDatabase());
            var file = ConfigTest.write(directory, Map.of("postgresPort", pg.getPort(),
                    "postgresUser", "postgres", "postgresDatabase", "postgres"));
            context = Main.application(ServiceRole.CORE, Config.read(file.toString()), 0).run();
            source = context.getBean(DataSource.class);
            db = new JdbcTemplate(source);
            auth = context.getBean(AuthService.class);
            service = context.getBean(SyncService.class);
            cursors = context.getBean(SyncCursor.class);
            messages = context.getBean(MessageService.class);
        } catch (Exception failure) {
            if (context != null) context.close();
            pg.close(); throw failure;
        }
    }
    @AfterAll static void stop() throws Exception {
        try { if (context != null) context.close(); } finally { if (pg != null) pg.close(); }
    }
    @BeforeEach void clear() {
        db.execute("TRUNCATE group_operation_receipts,user_sync_events,outbox_events,messages,conversation_members,friendships,conversations,sessions,users");
    }
    Fixture fixture() throws Exception {
        UUID user = auth.register("alice", "a-secure-test-password", "Alice").userId();
        UUID other = auth.register("bob", "b-secure-test-password", "Bob").userId();
        UUID conversation = UUID.randomUUID();
        db.update("INSERT INTO conversations(conversation_id,kind,created_by,group_create_request_id) VALUES(?,'GROUP',?,?)",
                conversation,user,UUID.randomUUID());
        db.update("INSERT INTO conversation_members(conversation_id,user_id,role) VALUES(?,?,'OWNER')",conversation,user);
        return new Fixture(user, other, conversation, token("alice", "a-secure-test-password"), token("bob", "b-secure-test-password"));
    }
    String token(String username,String password) throws Exception {
        return (String)((Map<?,?>)auth.login(username,password,"pc").get("tokens")).get("accessToken");
    }
    String event(String kind, UUID subject, String member) throws Exception {
        Map<String,Object> payload = new HashMap<>(Map.of("kind",kind,"eventId",UUID.randomUUID(),"subjectId",subject,"revision",1));
        if (member != null) payload.put("userId", member);
        return JSON.writeValueAsString(payload);
    }
    long insert(UUID user, String kind, String payload) {
        return db.queryForObject("INSERT INTO user_sync_events(user_id,event_type,payload) VALUES(?,?,CAST(? AS jsonb)) RETURNING cursor_id",
                Long.class,user,kind,payload);
    }
    SyncHttp.UserPage user(Fixture f,String cursor,int limit) {
        return service.user(f.token(),new SyncRequest.User(UUID.randomUUID(),cursor,limit),cursors.decode(f.user(),cursor));
    }
    SyncHttp.ConversationPage conversation(Fixture f,String token,long after,int limit) {
        return service.conversation(token,new SyncRequest.Conversation(UUID.randomUUID(),f.conversation(),after,limit));
    }
    Map<?,?> row(List<?> rows,int index) { return (Map<?,?>) rows.get(index); }

    @Test void userLimitOnePreservesCursorAndProjectsAffectedMember() throws Exception {
        var f=fixture();
        long first=insert(f.user(),"conversation.changed",event("conversation.changed",f.conversation(),null));
        insert(f.user(),"session.revoked",JSON.writeValueAsString(Map.of("sessionId",UUID.randomUUID(),"reason","LOGOUT")));
        insert(f.other(),"friend.changed",event("friend.changed",f.conversation(),null));
        long second=insert(f.user(),"membership.changed",event("membership.changed",f.conversation(),f.other().toString()));
        var a=user(f,"0",1);
        assertThat(a.events()).hasSize(1); assertThat(a.hasMore()).isTrue();
        assertThat(a.nextCursor()).isEqualTo(cursors.encode(f.user(),first));
        var b=user(f,a.nextCursor(),1);
        assertThat(b.events()).hasSize(1); assertThat(b.hasMore()).isFalse();
        assertThat(row(b.events(),0).get("userId")).isEqualTo(f.other());
        assertThat(b.nextCursor()).isEqualTo(cursors.encode(f.user(),second));
        var c=user(f,b.nextCursor(),1);
        assertThat(c.events()).isEmpty(); assertThat(c.nextCursor()).isEqualTo(b.nextCursor()); assertThat(c.hasMore()).isFalse();
    }
    @Test void signedMissingExcludedAndOtherUserCursorsRejected() throws Exception {
        var f=fixture();
        long excluded=insert(f.user(),"session.revoked",JSON.writeValueAsString(Map.of("sessionId",UUID.randomUUID(),"reason","LOGOUT")));
        long foreign=insert(f.other(),"friend.changed",event("friend.changed",f.conversation(),null));
        assertThat(user(f,"0",1).events()).isEmpty();
        for(long p:new long[]{excluded,foreign,Long.MAX_VALUE})
            assertThatThrownBy(()->user(f,cursors.encode(f.user(),p),1)).isInstanceOf(ApiFailure.class).extracting("code").isEqualTo("VALIDATION_FAILED");
        assertThatThrownBy(()->user(f,cursors.encode(f.other(),foreign),1)).isInstanceOf(SyncCursor.InvalidCursor.class);
    }
    @Test void corruptOrRevokedEventsFailWithoutSuccessfulPage() throws Exception {
        var f=fixture();
        insert(f.user(),"conversation.changed",event("conversation.changed",f.conversation(),null));
        long bad=insert(f.user(),"membership.changed",event("membership.changed",f.conversation(),null));
        assertThatThrownBy(()->user(f,"0",1)).isInstanceOf(IllegalStateException.class); // includes lookahead
        db.update("UPDATE user_sync_events SET payload=CAST(? AS jsonb) WHERE cursor_id=?",
                event("membership.changed",f.conversation(),"bad-uuid"),bad);
        assertThatThrownBy(()->user(f,"0",2)).isInstanceOf(IllegalStateException.class);
        db.update("UPDATE user_sync_events SET payload=CAST(? AS jsonb) WHERE cursor_id=?",
                event("membership.changed",f.conversation(),f.other().toString()),bad);
        db.update("UPDATE conversation_members SET left_at=now() WHERE user_id=? AND conversation_id=?",f.user(),f.conversation());
        assertThatThrownBy(()->user(f,"0",2)).isInstanceOf(IllegalStateException.class);
        db.update("UPDATE conversation_members SET left_at=NULL WHERE user_id=? AND conversation_id=?",f.user(),f.conversation());
        assertThat(user(f,"0",2).events()).hasSize(2);
    }
    @Test void historyPreservesOriginalRequestAndChecksMembershipEvenAtMaxSequence() throws Exception {
        var f=fixture();
        UUID a=UUID.randomUUID(), b=UUID.randomUUID();
        var saved=messages.send(f.token(),new Messages.SendRequest(a,f.conversation(),"first"));
        messages.send(f.token(),new Messages.SendRequest(b,f.conversation(),"second"));
        var p=conversation(f,f.token(),0,1);
        assertThat(p.hasMore()).isTrue();
        assertThat(row(p.messages(),0).get("requestId")).isEqualTo(a);
        assertThat(row(p.messages(),0).get("messageId")).isEqualTo(saved.messageId());
        assertThat(row(p.messages(),0).get("seq")).isEqualTo(1L);
        var q=conversation(f,f.token(),1,1);
        assertThat(q.hasMore()).isFalse(); assertThat(row(q.messages(),0).get("requestId")).isEqualTo(b);
        assertThat(conversation(f,f.token(),Long.MAX_VALUE,1).messages()).isEmpty();
        assertThatThrownBy(()->conversation(f,f.otherToken(),Long.MAX_VALUE,1)).isInstanceOf(ApiFailure.class).extracting("code").isEqualTo("AUTHORIZATION_DENIED");
        db.update("INSERT INTO conversation_members(conversation_id,user_id,role) VALUES(?,?,'MEMBER')",f.conversation(),f.other());
        assertThat(conversation(f,f.otherToken(),0,2).messages()).hasSize(2);
        db.update("UPDATE conversation_members SET left_at=now() WHERE conversation_id=? AND user_id=?",f.conversation(),f.other());
        assertThatThrownBy(()->conversation(f,f.otherToken(),0,1)).isInstanceOf(ApiFailure.class);
    }
    @Test void missingHistoryFailsRatherThanSkipping() throws Exception {
        var f=fixture();
        db.update("UPDATE conversations SET next_seq=3 WHERE conversation_id=?",f.conversation());
        db.update("INSERT INTO messages(server_message_id,conversation_id,sender_id,request_id,seq,kind,text_body) VALUES(?,?,?,?,2,'TEXT','gap')",
                UUID.randomUUID(),f.conversation(),f.user(),UUID.randomUUID());
        assertThatThrownBy(()->conversation(f,f.token(),0,1)).isInstanceOf(IllegalStateException.class);
        db.update("DELETE FROM messages WHERE conversation_id=?",f.conversation());
        assertThatThrownBy(()->conversation(f,f.token(),0,1)).isInstanceOf(IllegalStateException.class);
    }
    private void lock(Connection writer,UUID user) throws Exception {
        try(var statement=writer.prepareStatement("SELECT user_id FROM users WHERE user_id=? FOR UPDATE")) {
            statement.setObject(1,user); try(var rows=statement.executeQuery()) { assertThat(rows.next()).isTrue(); }
        }
    }
    private long insert(Connection writer,Fixture f) throws Exception {
        try(var statement=writer.prepareStatement("INSERT INTO user_sync_events(user_id,event_type,payload) VALUES(?,'conversation.changed',CAST(? AS jsonb)) RETURNING cursor_id")) {
            statement.setObject(1,f.user()); statement.setString(2,event("conversation.changed",f.conversation(),null));
            try(var rows=statement.executeQuery()) { assertThat(rows.next()).isTrue(); return rows.getLong(1); }
        }
    }
    private void awaitReaderLock(int writerPid) {
        await().atMost(Duration.ofSeconds(5)).until(()->Boolean.TRUE.equals(db.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM pg_stat_activity WHERE datname=current_database()
                  AND wait_event_type='Lock' AND query ILIKE '%FROM users WHERE%FOR UPDATE%'
                  AND ?=ANY(pg_blocking_pids(pid)))
                """,Boolean.class,writerPid)));
    }
    @Test void readAfterLockWaitSeesCommittedPrefixNotOldSnapshot() throws Exception {
        var f=fixture();
        for(boolean commit:new boolean[]{true,false}) {
            try(var writer=source.getConnection();var pool=Executors.newVirtualThreadPerTaskExecutor()) {
                writer.setAutoCommit(false);
                int pid; try(var s=writer.createStatement();var r=s.executeQuery("SELECT pg_backend_pid()")){r.next();pid=r.getInt(1);}
                lock(writer,f.user()); long position=insert(writer,f);
                var future=pool.submit(()->user(f,"0",1));
                try {
                    awaitReaderLock(pid);
                    assertThat(future.isDone()).isFalse();
                    if(commit)writer.commit();else writer.rollback();
                    var page=future.get(10,TimeUnit.SECONDS);
                    if(commit)assertThat(page.nextCursor()).isEqualTo(cursors.encode(f.user(),position));
                    else assertThat(page.events()).isEmpty();
                } finally {writer.rollback();}
            }
            db.update("DELETE FROM user_sync_events WHERE user_id=?",f.user());
        }
    }
    @Test void competingWritersAllocateOnlyAfterAcquiringSameUserLock() throws Exception {
        var f=fixture();
        try(var writer=source.getConnection();var pool=Executors.newVirtualThreadPerTaskExecutor()) {
            writer.setAutoCommit(false);
            int pid; try(var st=writer.createStatement();var r=st.executeQuery("SELECT pg_backend_pid()")){r.next();pid=r.getInt(1);}
            lock(writer,f.user()); long first=insert(writer,f);
            var competing=pool.submit(()->{
                try(var second=source.getConnection()) {
                    second.setAutoCommit(false);
                    lock(second,f.user()); long position=insert(second,f);
                    second.commit(); return position;
                }
            });
            try {
                awaitReaderLock(pid); // observes competing writer's identical users-row lock
                assertThat(competing.isDone()).isFalse();
                writer.commit();
                long next=competing.get(10,TimeUnit.SECONDS);
                assertThat(next).isGreaterThan(first);
                var a=user(f,"0",1);
                assertThat(a.nextCursor()).isEqualTo(cursors.encode(f.user(),first));
                assertThat(a.hasMore()).isTrue();
                var b=user(f,a.nextCursor(),1);
                assertThat(b.nextCursor()).isEqualTo(cursors.encode(f.user(),next));
                assertThat(b.hasMore()).isFalse();
            } finally {writer.rollback();}
        }
    }
    @Test void actualSocialWriterEventsAreReadable() throws Exception {
        var f=fixture();
        context.getBean(Social.class).add(f.token(),f.other());
        var page=user(f,"0",100);
        assertThat(page.events()).hasSize(2);
        assertThat(row(page.events(),0).get("kind")).isEqualTo("friend.changed");
        assertThat(row(page.events(),1).get("kind")).isEqualTo("conversation.changed");
        assertThat(page.hasMore()).isFalse();
    }
    @Test void revokedSessionIsRejected() throws Exception {
        var f=fixture(); auth.logout(f.token());
        assertThatThrownBy(()->user(f,"0",1)).isInstanceOf(ApiFailure.class);
        assertThatThrownBy(()->conversation(f,f.token(),0,1)).isInstanceOf(ApiFailure.class);
    }
}
