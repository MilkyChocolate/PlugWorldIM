package io.github.milkychocolate.plugworldim;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.milkychocolate.plugworldim.auth.AuthService;
import io.github.milkychocolate.plugworldim.config.Config;
import io.github.milkychocolate.plugworldim.core.im.MessagePublisher;
import io.github.milkychocolate.plugworldim.core.im.MessageService;
import io.github.milkychocolate.plugworldim.core.im.Messages;
import io.github.milkychocolate.plugworldim.core.im.Social;
import io.github.milkychocolate.plugworldim.core.im.SpringMessageTransactions;
import io.nats.client.Nats;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import static org.assertj.core.api.Assertions.*;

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
}
