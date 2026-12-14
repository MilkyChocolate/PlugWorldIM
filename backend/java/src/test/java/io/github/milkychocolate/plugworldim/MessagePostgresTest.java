package io.github.milkychocolate.plugworldim;

import io.github.milkychocolate.plugworldim.auth.ApiFailure;
import io.github.milkychocolate.plugworldim.auth.AuthService;
import io.github.milkychocolate.plugworldim.config.Config;
import io.github.milkychocolate.plugworldim.core.im.MessageService;
import io.github.milkychocolate.plugworldim.core.im.Messages;
import io.github.milkychocolate.plugworldim.core.persistence.MessageMapper;
import io.github.milkychocolate.plugworldim.core.persistence.UserMapper;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.*;
import javax.sql.DataSource;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.io.FileSystemResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.transaction.support.TransactionTemplate;
import static org.assertj.core.api.Assertions.*;

/** Real Core authentication and message transaction on the checked-in IM schema. */
class MessagePostgresTest {
    @TempDir static Path directory;
    static EmbeddedPostgres pg;
    static ConfigurableApplicationContext context;
    static JdbcTemplate db;
    static AuthService auth;
    static MessageService service;
    @BeforeAll static void start() throws Exception {
        pg=EmbeddedPostgres.builder().setPort(0).start();
        try {
            var file=ConfigTest.write(directory,Map.of("postgresPort",pg.getPort(),"postgresUser","postgres","postgresDatabase","postgres"));
            context=Main.application(ServiceRole.CORE,Config.read(file.toString()),0).run();
            var source=context.getBean(DataSource.class);
            db=new JdbcTemplate(source); auth=context.getBean(AuthService.class);
            Path root=Path.of("").toAbsolutePath();
            while(root!=null && !Files.isRegularFile(root.resolve("contracts/database/migrations/0001_im.up.sql"))) root=root.getParent();
            if(root==null) throw new IllegalStateException("IM migration unavailable");
            try(var connection=source.getConnection()) {
                connection.setAutoCommit(false);
                for(String name:new String[]{"0001_im.up.sql","0002_group_operations.up.sql"})
                    ScriptUtils.executeSqlScript(connection,new FileSystemResource(root.resolve("contracts/database/migrations").resolve(name)));
                connection.commit();
            }
            service=new MessageService(context.getBean(MessageMapper.class),context.getBean(UserMapper.class),auth,
                    context.getBean(TransactionTemplate.class));
        } catch(Exception failure) {if(context!=null)context.close();pg.close();throw failure;}
    }
    @AfterAll static void stop() throws Exception {try{if(context!=null)context.close();}finally{if(pg!=null)pg.close();}}
    @BeforeEach void clean(){db.execute("TRUNCATE group_operation_receipts,user_sync_events,outbox_events,messages,conversation_members,friendships,conversations,sessions,users");}
    record Fixture(String token,UUID sender,UUID conversation,UUID outsider) {}
    Fixture fixture() throws Exception {
        auth.register("alice","a-secure-test-password","Alice");
        auth.register("bob","b-secure-test-password","Bob");
        auth.register("charlie","c-secure-test-password","Charlie");
        UUID alice=db.queryForObject("SELECT user_id FROM users WHERE username='alice'",UUID.class);
        UUID bob=db.queryForObject("SELECT user_id FROM users WHERE username='bob'",UUID.class);
        UUID outsider=db.queryForObject("SELECT user_id FROM users WHERE username='charlie'",UUID.class);
        UUID conversation=UUID.randomUUID();
        db.update("INSERT INTO conversations(conversation_id,kind,created_by,group_create_request_id) VALUES(?,'GROUP',?,?)",conversation,alice,UUID.randomUUID());
        db.update("INSERT INTO conversation_members(conversation_id,user_id,role) VALUES(?,?,'OWNER')",conversation,alice);
        db.update("INSERT INTO conversation_members(conversation_id,user_id,role) VALUES(?,?,'MEMBER')",conversation,bob);
        var login=auth.login("alice","a-secure-test-password","pc");
        String token=(String)((Map<?,?>)login.get("tokens")).get("accessToken");
        return new Fixture(token,alice,conversation,outsider);
    }
    @Test void committedSendAndReplayKeepFirstResult() throws Exception {
        var f=fixture(); var request=new Messages.SendRequest(UUID.randomUUID(),f.conversation(),"hello");
        var first=service.send(f.token(),request);
        assertThat(service.send(f.token(),request)).isEqualTo(first);
        assertThat(first.seq()).isEqualTo(1);
        assertThat(db.queryForObject("SELECT next_seq FROM conversations WHERE conversation_id=?",Long.class,f.conversation())).isEqualTo(2);
        assertThat(db.queryForObject("SELECT count(*) FROM messages",Integer.class)).isEqualTo(1);
        assertThat(db.queryForObject("SELECT count(*) FROM outbox_events WHERE event_type='message.created'",Integer.class)).isEqualTo(1);
        assertThatThrownBy(()->service.send(f.token(),new Messages.SendRequest(request.requestId(),f.conversation(),"other")))
                .isInstanceOf(ApiFailure.class).extracting("code").isEqualTo("MESSAGE_REQUEST_CONFLICT");
    }
    @Test void nonMemberAndRevokedSessionCannotSend() throws Exception {
        var f=fixture();
        db.update("UPDATE conversation_members SET left_at=now() WHERE conversation_id=? AND user_id=?",f.conversation(),f.sender());
        assertThatThrownBy(()->service.send(f.token(),new Messages.SendRequest(UUID.randomUUID(),f.conversation(),"x")))
                .isInstanceOf(ApiFailure.class).extracting("code").isEqualTo("AUTHORIZATION_DENIED");
        assertThat(db.queryForObject("SELECT count(*) FROM messages",Integer.class)).isZero();
        db.update("UPDATE conversation_members SET left_at=NULL WHERE conversation_id=? AND user_id=?",f.conversation(),f.sender());
        auth.logout(f.token());
        assertThatThrownBy(()->service.send(f.token(),new Messages.SendRequest(UUID.randomUUID(),f.conversation(),"x")))
                .isInstanceOf(ApiFailure.class);
    }
    @Test void eventFailureRollsBackSequenceAndMessage() throws Exception {
        var f=fixture();
        db.execute("ALTER TABLE outbox_events ADD CONSTRAINT injected_failure CHECK(event_type <> 'message.created')");
        try {
            assertThatThrownBy(()->service.send(f.token(),new Messages.SendRequest(UUID.randomUUID(),f.conversation(),"x")))
                    .isInstanceOf(org.springframework.dao.DataAccessException.class);
        } finally {db.execute("ALTER TABLE outbox_events DROP CONSTRAINT injected_failure");}
        assertThat(db.queryForObject("SELECT count(*) FROM messages",Integer.class)).isZero();
        assertThat(db.queryForObject("SELECT next_seq FROM conversations WHERE conversation_id=?",Long.class,f.conversation())).isEqualTo(1);
    }
    @Test void concurrentReplayReturnsOneCommittedResult() throws Exception {
        var f=fixture(); var request=new Messages.SendRequest(UUID.randomUUID(),f.conversation(),"same request");
        var start=new CountDownLatch(1);
        try(var pool=Executors.newVirtualThreadPerTaskExecutor()) {
            var send=(Callable<MessageMapper.Message>)()->{start.await();return service.send(f.token(),request);};
            var a=pool.submit(send);var b=pool.submit(send); start.countDown();
            assertThat(a.get(10,TimeUnit.SECONDS)).isEqualTo(b.get(10,TimeUnit.SECONDS));
        }
        assertThat(db.queryForObject("SELECT count(*) FROM messages",Integer.class)).isEqualTo(1);
        assertThat(db.queryForObject("SELECT count(*) FROM outbox_events WHERE event_type='message.created'",Integer.class)).isEqualTo(1);
        assertThat(db.queryForObject("SELECT next_seq FROM conversations WHERE conversation_id=?",Long.class,f.conversation())).isEqualTo(2);
    }
    @Test void messageInsertFailureAlsoRollsBackSequence() throws Exception {
        var f=fixture();
        db.execute("ALTER TABLE messages ADD CONSTRAINT injected_failure CHECK(text_body <> 'block')");
        try {
            assertThatThrownBy(()->service.send(f.token(),new Messages.SendRequest(UUID.randomUUID(),f.conversation(),"block")))
                    .isInstanceOf(org.springframework.dao.DataAccessException.class);
        } finally {db.execute("ALTER TABLE messages DROP CONSTRAINT injected_failure");}
        assertThat(db.queryForObject("SELECT next_seq FROM conversations WHERE conversation_id=?",Long.class,f.conversation())).isEqualTo(1);
        assertThat(db.queryForObject("SELECT count(*) FROM outbox_events",Integer.class)).isZero();
    }
    @Test void differentSenderCannotReplayTheFirstSend() throws Exception {
        var f=fixture(); var request=new Messages.SendRequest(UUID.randomUUID(),f.conversation(),"same text");
        var first=service.send(f.token(),request);
        var bob=auth.login("bob","b-secure-test-password","pc");
        String token=(String)((Map<?,?>)bob.get("tokens")).get("accessToken");
        assertThatThrownBy(()->service.send(token,request)).isInstanceOf(ApiFailure.class)
                .extracting("code").isEqualTo("MESSAGE_REQUEST_CONFLICT");
        assertThat(db.queryForObject("SELECT count(*) FROM messages",Integer.class)).isEqualTo(1);
        assertThat(db.queryForObject("SELECT count(*) FROM outbox_events",Integer.class)).isEqualTo(1);
        assertThat(service.send(f.token(),request)).isEqualTo(first);
    }
    @Test void distinctConcurrentRequestsGetConsecutiveSequences() throws Exception {
        var f=fixture(); var start=new CountDownLatch(1);
        try(var pool=Executors.newVirtualThreadPerTaskExecutor()) {
            Callable<MessageMapper.Message> a=()->{start.await();return service.send(f.token(),new Messages.SendRequest(UUID.randomUUID(),f.conversation(),"a"));};
            Callable<MessageMapper.Message> b=()->{start.await();return service.send(f.token(),new Messages.SendRequest(UUID.randomUUID(),f.conversation(),"b"));};
            var first=pool.submit(a);var second=pool.submit(b);start.countDown();
            assertThat(java.util.Set.of(first.get(10,TimeUnit.SECONDS).seq(),second.get(10,TimeUnit.SECONDS).seq()))
                    .containsExactlyInAnyOrder(1L,2L);
        }
        assertThat(db.queryForObject("SELECT count(*) FROM messages",Integer.class)).isEqualTo(2);
        assertThat(db.queryForObject("SELECT count(*) FROM outbox_events",Integer.class)).isEqualTo(2);
        assertThat(db.queryForObject("SELECT next_seq FROM conversations WHERE conversation_id=?",Long.class,f.conversation())).isEqualTo(3);
    }
}
