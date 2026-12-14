package io.github.milkychocolate.plugworldim;

import io.github.milkychocolate.plugworldim.auth.ApiFailure;
import io.github.milkychocolate.plugworldim.auth.AuthService;
import io.github.milkychocolate.plugworldim.config.Config;
import io.github.milkychocolate.plugworldim.core.im.MessageService;
import io.github.milkychocolate.plugworldim.core.im.MessagePublisher;
import io.github.milkychocolate.plugworldim.core.im.SpringMessageTransactions;
import io.github.milkychocolate.plugworldim.core.im.Messages;
import io.github.milkychocolate.plugworldim.core.persistence.MessageMapper;
import io.github.milkychocolate.plugworldim.core.persistence.UserMapper;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.milkychocolate.plugworldim.core.MessageHttp;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.boot.web.servlet.context.ServletWebServerApplicationContext;
import org.springframework.core.io.FileSystemResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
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
    static SpringMessageTransactions publication;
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
            publication=new SpringMessageTransactions(context.getBean(SqlSessionTemplate.class),
                    context.getBean(DataSourceTransactionManager.class));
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

    @Test void messagePublicationMarksOnlyAfterTransportFlush() throws Exception {
        var f=fixture(); var saved=service.send(f.token(),new Messages.SendRequest(UUID.randomUUID(),f.conversation(),"hello"));
        var sent=new ArrayList<byte[]>();
        var publisher=new MessagePublisher(publication,new MessagePublisher.Transport() {
            public void publish(String subject,byte[] data) {assertThat(subject).isEqualTo("message.created");sent.add(data);}
            public void flush(Duration timeout) {assertThat(timeout).isPositive();}
        });
        assertThat(publisher.publishBatch()).isEqualTo(1);
        assertThat(publisher.publishBatch()).isZero();
        assertThat(sent).hasSize(1);
        var json=new ObjectMapper().readTree(sent.getFirst());
        assertThat(json.path("messageId").asText()).isEqualTo(saved.messageId().toString());
        assertThat(json.path("seq").asLong()).isEqualTo(saved.seq());
        assertThat(json.path("content").path("text").asText()).isEqualTo("hello");
        assertThat(db.queryForObject("SELECT published_at IS NOT NULL FROM outbox_events",Boolean.class)).isTrue();
        assertThat(db.queryForObject("SELECT attempts FROM outbox_events",Integer.class)).isEqualTo(1);
    }

    @Test void failedFlushLeavesMessagePendingForRetry() throws Exception {
        var f=fixture();service.send(f.token(),new Messages.SendRequest(UUID.randomUUID(),f.conversation(),"retry"));
        var sends=new AtomicInteger();var flushes=new AtomicInteger();
        var publisher=new MessagePublisher(publication,new MessagePublisher.Transport() {
            public void publish(String subject,byte[] data) {sends.incrementAndGet();}
            public void flush(Duration timeout) throws TimeoutException {
                if(flushes.getAndIncrement()==0) throw new TimeoutException("isolated failure");
            }
        });
        assertThatThrownBy(publisher::publishBatch).isInstanceOf(IllegalStateException.class);
        assertThat(db.queryForObject("SELECT published_at IS NULL FROM outbox_events",Boolean.class)).isTrue();
        assertThat(db.queryForObject("SELECT attempts FROM outbox_events",Integer.class)).isZero();
        assertThat(publisher.publishBatch()).isEqualTo(1);
        assertThat(sends).hasValue(2);
        assertThat(db.queryForObject("SELECT attempts FROM outbox_events",Integer.class)).isEqualTo(1);
    }

    @Test void inconsistentMessagePayloadIsNeverPublished() throws Exception {
        var f=fixture();service.send(f.token(),new Messages.SendRequest(UUID.randomUUID(),f.conversation(),"valid"));
        db.update("UPDATE outbox_events SET payload='{}'::jsonb WHERE event_type='message.created'");
        var sends=new AtomicInteger();
        var publisher=new MessagePublisher(publication,new MessagePublisher.Transport() {
            public void publish(String subject,byte[] data) {sends.incrementAndGet();}
            public void flush(Duration timeout) { }
        });
        assertThatThrownBy(publisher::publishBatch).isInstanceOf(IllegalStateException.class);
        assertThat(sends).hasValue(0);
        assertThat(db.queryForObject("SELECT published_at IS NULL FROM outbox_events",Boolean.class)).isTrue();
    }

    @Test void defaultGatewayAcknowledgesCommittedSendAndReplay() throws Exception {
        var f=fixture();
        assertThat(context.getBean(MessageHttp.Sender.class)).isNotNull();
        int corePort=((ServletWebServerApplicationContext)context).getWebServer().getPort();
        var gatewayFile=ConfigTest.write(directory,Map.of("postgresPort",pg.getPort(),
                "postgresUser","postgres","postgresDatabase","postgres",
                "coreUrl","http://127.0.0.1:"+corePort));
        try(var gateway=Main.application(ServiceRole.GATEWAY,Config.read(gatewayFile.toString()),0).run();
            var http=HttpClient.newHttpClient()) {
            int port=((ServletWebServerApplicationContext)gateway).getWebServer().getPort();
            var listener=new AuthPostgresTest.Listener();
            var socket=http.newWebSocketBuilder()
                    .buildAsync(URI.create("ws://127.0.0.1:"+port+"/v1/ws"),listener).join();
            try {
                socket.sendText(AuthPostgresTest.frame("auth.bind",Map.of("accessToken",f.token())),true).join();
                assertThat(listener.next()).contains("auth.ack","bound");
                String frame=AuthPostgresTest.frame("message.send",Map.of("conversationId",f.conversation(),
                        "content",Map.of("kind","TEXT","text","gateway test")));
                socket.sendText(frame,true).join();
                var first=new ObjectMapper().readTree(listener.next());
                assertThat(first.path("type").asText()).isEqualTo("message.ack");
                assertThat(first.path("payload").path("status").asText()).isEqualTo("committed");
                socket.sendText(frame,true).join();
                var second=new ObjectMapper().readTree(listener.next());
                assertThat(second.path("payload")).isEqualTo(first.path("payload"));
                assertThat(db.queryForObject("SELECT count(*) FROM messages",Integer.class)).isEqualTo(1);
                assertThat(db.queryForObject("SELECT count(*) FROM outbox_events WHERE event_type='message.created'",Integer.class)).isEqualTo(1);
            } finally {socket.abort();}
        }
    }
}
