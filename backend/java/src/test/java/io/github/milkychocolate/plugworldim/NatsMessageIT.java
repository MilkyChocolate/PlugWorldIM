package io.github.milkychocolate.plugworldim;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.milkychocolate.plugworldim.AuthPostgresTest.Listener;
import io.github.milkychocolate.plugworldim.auth.AuthService;
import io.github.milkychocolate.plugworldim.config.Config;
import io.github.milkychocolate.plugworldim.core.im.Social;
import io.github.milkychocolate.plugworldim.core.persistence.DeliveryAccessMapper;
import io.nats.client.Connection;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.boot.web.servlet.context.ServletWebServerApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.ScheduledAnnotationBeanPostProcessor;
import org.springframework.scheduling.config.ScheduledTask;
import static io.github.milkychocolate.plugworldim.AuthPostgresTest.*;
import static org.assertj.core.api.Assertions.assertThat;

class NatsMessageIT extends LocalNatsFixture {
    private static final ObjectMapper JSON = new ObjectMapper();

    private static WebSocket bind(HttpClient http, URI uri, Listener listener, String token) throws Exception {
        var socket = http.newWebSocketBuilder().buildAsync(uri, listener).join();
        socket.sendText(frame("auth.bind", Map.of("accessToken", token)), true).join();
        assertThat(listener.next()).contains("auth.ack", "bound");
        return socket;
    }

    private static String committed(JdbcTemplate db, UUID chat, UUID sender, int seq) {
        var id = UUID.randomUUID();
        db.update("""
            INSERT INTO messages(server_message_id,conversation_id,sender_id,request_id,seq,kind,text_body)
            VALUES (?,?,?,?,?,'TEXT','hello')
            """, id, chat, sender, UUID.randomUUID(), seq);
        return db.queryForObject("""
            INSERT INTO outbox_events(event_id,aggregate_type,aggregate_id,event_type,conversation_id,message_id,payload)
            SELECT ?,'message',server_message_id,'message.created',conversation_id,server_message_id,
                jsonb_build_object('conversationId',conversation_id,'messageId',server_message_id,'senderId',sender_id,
                    'seq',seq,'createdAt',created_at::text,'content',jsonb_build_object('kind',kind,'text',text_body))
              FROM messages WHERE server_message_id=?
            RETURNING payload::text
            """, String.class, UUID.randomUUID(), id);
    }

    private static void publish(Connection connection, String event) {
        connection.publish("message.created", event.getBytes(StandardCharsets.UTF_8));
    }

    private static void received(Listener listener, String event) throws Exception {
        var frame = JSON.readTree(listener.next());
        assertThat(frame.path("type").asText()).isEqualTo("message.created");
        var expected = (com.fasterxml.jackson.databind.node.ObjectNode) JSON.readTree(event);
        var time = java.time.Instant.parse(frame.path("payload").path("createdAt").asText());
        expected.put("createdAt", time.toString());
        assertThat(frame.get("payload")).isEqualTo(expected);
    }

    @Test void checksCommittedPayloadActiveMembershipAndSessionOnEveryDelivery() throws Exception {
        startBroker();
        try (var pg = EmbeddedPostgres.builder().setPort(0).start(); var http = HttpClient.newHttpClient()) {
            CoreOutboxWiringTest.migrate(pg.getPostgresDatabase());
            var db = new JdbcTemplate(pg.getPostgresDatabase());
            var settings = new HashMap<String, Object>(Map.of("postgresPort", pg.getPort(), "postgresUser", "postgres",
                    "postgresDatabase", "postgres", "natsUrl", natsUrl()));
            var config = Config.read(ConfigTest.write(directory, settings).toString());
            // Keep Core offline from NATS so no revocation notification can hide stale authorization.
            try (var core = Main.application(ServiceRole.CORE, config, 0).run("--spring.profiles.active=db-only")) {
                int corePort = ((ServletWebServerApplicationContext) core).getWebServer().getPort();
                settings.put("coreUrl", "http://127.0.0.1:" + corePort);
                var gatewayConfig = Config.read(ConfigTest.write(directory, settings).toString());
                try (var gateway = Main.application(ServiceRole.GATEWAY, gatewayConfig, 0).run("--spring.profiles.active=default")) {
                    gateway.getBean(ScheduledAnnotationBeanPostProcessor.class).getScheduledTasks().forEach(ScheduledTask::cancel);
                    assertThat(gateway.getBeansOfType(DeliveryAccessMapper.class)).isEmpty();
                    var nats = gateway.getBean(Connection.class);
                    var auth = core.getBean(AuthService.class);
                    var password = "a-secure-test-password";
                    var alice = auth.register("alice", password, "Alice");
                    var bob = auth.register("bob", password, "Bob");
                    var eve = auth.register("eve", password, "Eve");
                    String a = access(auth.login("alice", password, "pc"));
                    String b = access(auth.login("bob", password, "pc"));
                    String e = access(auth.login("eve", password, "pc"));
                    var social = core.getBean(Social.class);
                    var chat = social.add(a, bob.userId()).directConversationId();
                    var other = social.add(a, eve.userId()).directConversationId();
                    int port = ((ServletWebServerApplicationContext) gateway).getWebServer().getPort();
                    var uri = URI.create("ws://127.0.0.1:" + port + "/v1/ws");
                    var one = new Listener();
                    var two = new Listener();
                    var three = new Listener();
                    var x = bind(http, uri, one, a);
                    var y = bind(http, uri, two, b);
                    var z = bind(http, uri, three, e);
                    try {
                        var first = committed(db, chat, alice.userId(), 1);
                        var second = committed(db, chat, alice.userId(), 2);
                        var barrier = committed(db, other, alice.userId(), 1);
                        for (String invalid : List.of(first + "{}", first.replace("hello", "forged"),
                                first.replaceFirst("\\{", "{\"seq\":1,"), first.replace("hello", "hello\" ,\"extra\":\"x")))
                            publish(nats, invalid);
                        publish(nats, first);
                        publish(nats, first);
                        publish(nats, second);
                        publish(nats, barrier);
                        nats.flush(Duration.ofSeconds(2));
                        received(one, first);
                        received(two, first);
                        received(two, second);
                        received(one, second);
                        received(one, barrier);
                        received(three, barrier);
                        db.update("UPDATE conversation_members SET left_at=now() WHERE conversation_id=? AND user_id=?",
                                chat, bob.userId());
                        var afterLeave = committed(db, chat, alice.userId(), 3);
                        publish(nats, afterLeave);
                        received(one, afterLeave);
                        var marker = committed(db, other, alice.userId(), 2);
                        publish(nats, marker);
                        received(three, marker);
                        received(one, marker);
                        assertThat(two.frames).isEmpty();
                        auth.logout(e);
                        var afterLogout = committed(db, other, alice.userId(), 3);
                        publish(nats, afterLogout);
                        publish(nats, committed(db, chat, alice.userId(), 4));
                        received(one, afterLogout);
                        assertThat(one.next()).contains("message.created");
                        assertThat(three.frames).isEmpty();
                        assertThat(two.frames).isEmpty();
                    } finally {
                        x.abort();
                        y.abort();
                        z.abort();
                    }
                }
            }
        }
    }
}
