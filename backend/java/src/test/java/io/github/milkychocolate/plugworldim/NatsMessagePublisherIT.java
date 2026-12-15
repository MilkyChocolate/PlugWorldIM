package io.github.milkychocolate.plugworldim;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.milkychocolate.plugworldim.auth.AuthService;
import io.github.milkychocolate.plugworldim.config.Config;
import io.github.milkychocolate.plugworldim.core.im.MessagePublisher;
import io.github.milkychocolate.plugworldim.core.im.MessagePollingLifecycle;
import io.github.milkychocolate.plugworldim.core.im.MessageService;
import io.github.milkychocolate.plugworldim.core.im.Messages;
import io.github.milkychocolate.plugworldim.core.im.Social;
import io.github.milkychocolate.plugworldim.core.im.SpringMessageTransactions;
import io.nats.client.Connection;
import io.nats.client.Nats;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.boot.web.servlet.context.ServletWebServerApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import static org.assertj.core.api.Assertions.*;
import static org.awaitility.Awaitility.await;

/** Opt in with -Dtest=NatsMessagePublisherIT and -Dnats.server=<local executable>. */
class NatsMessagePublisherIT extends LocalNatsFixture {
    @Test void realBrokerReceivesMessageAndCanRedeliverAfterLostMark() throws Exception {
        startBroker();
        try(var pg=EmbeddedPostgres.builder().setPort(0).start();
            var nats=Nats.connect(natsUrl())) {
            CoreOutboxWiringTest.migrate(pg.getPostgresDatabase());
            var file=ConfigTest.write(directory,Map.of("postgresPort",pg.getPort(),
                    "postgresUser","postgres","postgresDatabase","postgres"));
            try(var core=Main.application(ServiceRole.CORE,Config.read(file.toString()),0).run()) {
                var db=new JdbcTemplate(pg.getPostgresDatabase());
                var auth=core.getBean(AuthService.class);
                auth.register("alice","a-secure-test-password","Alice");
                var bob=auth.register("bob","b-secure-test-password","Bob");
                var login=auth.login("alice","a-secure-test-password","pc");
                String token=(String)((Map<?,?>)login.get("tokens")).get("accessToken");
                UUID conversation=core.getBean(Social.class).add(token,bob.userId()).directConversationId();
                var service=core.getBean(MessageService.class);
                var received=nats.subscribe("message.created");
                nats.flush(Duration.ofSeconds(2));
                var transaction=new SpringMessageTransactions(core.getBean(SqlSessionTemplate.class),
                        core.getBean(DataSourceTransactionManager.class));
                var loseMark=new AtomicBoolean(false);
                var publisher=new MessagePublisher(transaction,new MessagePublisher.Transport() {
                    public void publish(String subject,byte[] data) {
                        assertThat(subject).isEqualTo("message.created");
                        nats.publish(subject,data);
                    }
                    public void flush(Duration timeout) throws TimeoutException,InterruptedException {
                        nats.flush(timeout);
                        if(loseMark.getAndSet(false)) throw new TimeoutException("isolated lost confirmation");
                    }
                });
                var first=service.send(token,new Messages.SendRequest(UUID.randomUUID(),conversation,"first"));
                assertThat(publisher.publishBatch()).isEqualTo(1);
                var json=new ObjectMapper();
                assertThat(json.readTree(received.nextMessage(Duration.ofSeconds(3)).getData())
                        .path("messageId").asText()).isEqualTo(first.messageId().toString());
                assertThat(db.queryForObject("SELECT count(*) FROM outbox_events WHERE published_at IS NOT NULL",Integer.class)).isEqualTo(1);

                var second=service.send(token,new Messages.SendRequest(UUID.randomUUID(),conversation,"second"));
                loseMark.set(true);
                assertThatThrownBy(publisher::publishBatch).isInstanceOf(IllegalStateException.class);
                var delivered=json.readTree(received.nextMessage(Duration.ofSeconds(3)).getData());
                assertThat(delivered.path("messageId").asText()).isEqualTo(second.messageId().toString());
                assertThat(db.queryForObject("SELECT count(*) FROM outbox_events WHERE published_at IS NULL",Integer.class)).isEqualTo(1);
                assertThat(publisher.publishBatch()).isEqualTo(1);
                assertThat(json.readTree(received.nextMessage(Duration.ofSeconds(3)).getData())).isEqualTo(delivered);
                assertThat(db.queryForObject("SELECT count(*) FROM outbox_events WHERE published_at IS NULL",Integer.class)).isZero();
            }
        }
    }

    @Test void defaultCorePublishesToBoundGatewayClients() throws Exception {
        startBroker();
        try(var pg=EmbeddedPostgres.builder().setPort(0).start();
            var http=HttpClient.newHttpClient()) {
            CoreOutboxWiringTest.migrate(pg.getPostgresDatabase());
            var settings=new HashMap<String,Object>(Map.of("postgresPort",pg.getPort(),
                    "postgresUser","postgres","postgresDatabase","postgres",
                    "natsUrl",natsUrl(),"revocationPollMillis",100));
            var coreFile=ConfigTest.write(directory,settings);
            try(var core=Main.application(ServiceRole.CORE,Config.read(coreFile.toString()),0)
                    .run("--spring.profiles.active=default")) {
                assertThat(core.getBean(MessagePollingLifecycle.class).isRunning()).isTrue();
                int corePort=((ServletWebServerApplicationContext)core).getWebServer().getPort();
                settings.put("coreUrl","http://127.0.0.1:"+corePort);
                var gatewayFile=ConfigTest.write(directory,settings);
                try(var gateway=Main.application(ServiceRole.GATEWAY,Config.read(gatewayFile.toString()),0)
                        .run("--spring.profiles.active=default")) {
                    var db=new JdbcTemplate(pg.getPostgresDatabase());
                    var auth=core.getBean(AuthService.class);
                    auth.register("alice","a-secure-test-password","Alice");
                    var bob=auth.register("bob","b-secure-test-password","Bob");
                    String alice=(String)((Map<?,?>)auth.login("alice","a-secure-test-password","pc").get("tokens"))
                            .get("accessToken");
                    String bobToken=(String)((Map<?,?>)auth.login("bob","b-secure-test-password","pc").get("tokens"))
                            .get("accessToken");
                    UUID conversation=core.getBean(Social.class).add(alice,bob.userId()).directConversationId();
                    int gatewayPort=((ServletWebServerApplicationContext)gateway).getWebServer().getPort();
                    var uri=URI.create("ws://127.0.0.1:"+gatewayPort+"/v1/ws");
                    var sender=new AuthPostgresTest.Listener();
                    var recipient=new AuthPostgresTest.Listener();
                    var first=http.newWebSocketBuilder().buildAsync(uri,sender).join();
                    var second=http.newWebSocketBuilder().buildAsync(uri,recipient).join();
                    try {
                        first.sendText(AuthPostgresTest.frame("auth.bind",Map.of("accessToken",alice)),true).join();
                        second.sendText(AuthPostgresTest.frame("auth.bind",Map.of("accessToken",bobToken)),true).join();
                        assertThat(sender.next()).contains("auth.ack","bound");
                        assertThat(recipient.next()).contains("auth.ack","bound");
                        first.sendText(AuthPostgresTest.frame("message.send",Map.of("conversationId",conversation,
                                "content",Map.of("kind","TEXT","text","live delivery"))),true).join();
                        List<String> own=List.of(sender.next(),sender.next());
                        var ack=own.stream().filter(value -> value.contains("message.ack")).findFirst().orElseThrow();
                        var push=own.stream().filter(value -> value.contains("message.created")).findFirst().orElseThrow();
                        var json=new ObjectMapper();
                        assertThat(json.readTree(ack).path("payload").path("status").asText()).isEqualTo("committed");
                        var id=json.readTree(ack).path("payload").path("messageId").asText();
                        assertThat(json.readTree(push).path("payload").path("messageId").asText()).isEqualTo(id);
                        assertThat(json.readTree(recipient.next()).path("payload").path("messageId").asText()).isEqualTo(id);
                        await().atMost(Duration.ofSeconds(10)).until(() ->
                                db.queryForObject("SELECT count(*) FROM outbox_events WHERE event_type='message.created' AND published_at IS NOT NULL",Integer.class)==1);
                        assertThat(db.queryForObject("SELECT count(*) FROM messages",Integer.class)).isEqualTo(1);

                        stopBroker();
                        await().atMost(Duration.ofSeconds(10)).until(() ->
                                core.getBean(Connection.class).getStatus()!=Connection.Status.CONNECTED);
                        first.sendText(AuthPostgresTest.frame("message.send",Map.of("conversationId",conversation,
                                "content",Map.of("kind","TEXT","text","after outage"))),true).join();
                        assertThat(sender.next()).contains("message.ack","committed");
                        await().during(Duration.ofMillis(300)).until(() ->
                                db.queryForObject("SELECT count(*) FROM outbox_events WHERE event_type='message.created' AND published_at IS NULL",Integer.class)==1);
                        startBroker();
                        await().atMost(Duration.ofSeconds(15)).until(() ->
                                db.queryForObject("SELECT count(*) FROM outbox_events WHERE event_type='message.created' AND published_at IS NOT NULL",Integer.class)==2);
                    } finally {first.abort();second.abort();}
                }
            }
        }
    }
}
