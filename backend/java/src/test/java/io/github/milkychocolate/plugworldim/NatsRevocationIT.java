package io.github.milkychocolate.plugworldim;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.milkychocolate.plugworldim.AuthPostgresTest.Listener;
import io.github.milkychocolate.plugworldim.auth.AuthService;
import io.github.milkychocolate.plugworldim.config.Config;
import io.github.milkychocolate.plugworldim.core.im.RevocationPublisher;
import io.github.milkychocolate.plugworldim.core.im.RevocationPollingLifecycle;
import io.nats.client.Connection;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.DestructionAwareBeanPostProcessor;
import org.springframework.boot.web.servlet.context.ServletWebServerApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.ScheduledAnnotationBeanPostProcessor;
import org.springframework.scheduling.config.ScheduledTask;
import static io.github.milkychocolate.plugworldim.AuthPostgresTest.access;
import static io.github.milkychocolate.plugworldim.AuthPostgresTest.frame;
import static org.assertj.core.api.Assertions.*;
import static org.awaitility.Awaitility.await;

/** Explicit opt-in via -Dtest=NatsRevocationIT -Dnats.server=... */
class NatsRevocationIT extends LocalNatsFixture {
    private static WebSocket bind(HttpClient http, URI uri, Listener listener, String token) throws Exception {
        var socket = http.newWebSocketBuilder().buildAsync(uri, listener).get(10, TimeUnit.SECONDS);
        socket.sendText(frame("auth.bind", Map.of("accessToken", token)), true).join();
        assertThat(listener.next()).contains("auth.ack", "\"bound\"");
        return socket;
    }

    private static void assertRevoked(Listener listener, String session, String reason) throws Exception {
        var json = new ObjectMapper();
        var event = json.readTree(listener.next());
        assertThat(event.path("type").asText()).isEqualTo("session.revoked");
        assertThat(event.path("payload")).isEqualTo(json.valueToTree(Map.of("sessionId", session, "reason", reason)));
        assertThat(listener.next()).isEqualTo("CLOSED");
    }

    @Test void automaticallyRetriesAfterOutageAndStopsBeforeConnectionDestruction() throws Exception {
        startBroker();
        Connection sender;
        class CloseProbe implements DestructionAwareBeanPostProcessor {
            RevocationPollingLifecycle worker;
            Boolean runningAtClose;
            Connection.Status statusBeforeClose;

            @Override public boolean requiresDestruction(Object bean) { return bean instanceof Connection; }
            @Override public void postProcessBeforeDestruction(Object bean, String name) {
                if (bean instanceof Connection connection && worker != null) {
                    runningAtClose = worker.isRunning();
                    statusBeforeClose = connection.getStatus();
                }
            }
        }
        var probe = new CloseProbe();
        try (var pg = EmbeddedPostgres.builder().setPort(0).start()) {
            CoreOutboxWiringTest.migrate(pg.getPostgresDatabase());
            var file = ConfigTest.write(directory, Map.of("postgresPort", pg.getPort(), "postgresUser", "postgres",
                    "postgresDatabase", "postgres", "natsUrl", natsUrl(), "revocationPollMillis", 100));
            var config = Config.read(file.toString());
            var app = Main.application(ServiceRole.CORE, config, 0);
            // Spring records destruction callbacks during bean creation.
            app.addInitializers(ctx -> ctx.getBeanFactory().addBeanPostProcessor(probe));
            try (var core = app.run("--spring.profiles.active=default")) {
                sender = core.getBean(Connection.class);
                probe.worker = core.getBean(RevocationPollingLifecycle.class);
                assertThat(probe.worker.isRunning()).isTrue();
                var auth = core.getBean(AuthService.class);
                var db = new JdbcTemplate(core.getBean(DataSource.class));
                String password = "a-secure-test-password";
                auth.register("alice", password, "Alice");
                var token = access(auth.login("alice", password, "pc"));
                stopBroker();
                await().until(() -> sender.getStatus() != Connection.Status.CONNECTED);
                auth.logout(token);
                var pending = "SELECT count(*) FROM outbox_events WHERE published_at IS NULL";
                await().during(Duration.ofMillis(500)).until(() -> db.queryForObject(pending, Integer.class) == 1);
                startBroker();
                await().atMost(Duration.ofSeconds(15)).until(() ->
                        db.queryForObject("SELECT count(*) FROM outbox_events WHERE published_at IS NOT NULL", Integer.class) == 1);
                assertThat(db.queryForObject(pending, Integer.class)).isZero();
            }
            assertThat(probe.runningAtClose).isFalse();
            assertThat(probe.statusBeforeClose).isEqualTo(Connection.Status.CONNECTED);
            assertThat(sender.getStatus()).isEqualTo(Connection.Status.CLOSED);
        }
    }

    @Test void rejectsStopDeadlineAtSpringShutdownLimit() throws Exception {
        startBroker();
        var config = Config.read(ConfigTest.write(directory, Map.of("natsUrl", natsUrl())).toString());
        assertThatThrownBy(() -> {
            try (var ignored = Main.application(ServiceRole.CORE, config, 0).run(
                    "--spring.profiles.active=default", "--spring.lifecycle.timeout-per-shutdown-phase=15s")) {
                fail("Core should reject incompatible shutdown limits");
            }
        }).hasRootCauseMessage("Revocation stop timeout must be shorter than the Spring shutdown phase");
    }

    @Test void broadcastsCommittedRevocationsAndRetriesAfterDisconnect() throws Exception {
        startBroker();
        Connection sender, receiver;
        try (var pg = EmbeddedPostgres.builder().setPort(0).start(); var http = HttpClient.newHttpClient()) {
            CoreOutboxWiringTest.migrate(pg.getPostgresDatabase());
            var file = ConfigTest.write(directory, Map.of("postgresPort", pg.getPort(), "postgresUser", "postgres",
                    "postgresDatabase", "postgres", "natsUrl", natsUrl()));
            var config = Config.read(file.toString());
            try (var core = Main.application(ServiceRole.CORE, config, 0).run("--spring.profiles.active=default");
                 var gateway = Main.application(ServiceRole.GATEWAY, config, 0).run("--spring.profiles.active=default")) {
                // Do not allow the one-second database sweep to mask missing NATS delivery.
                gateway.getBean(ScheduledAnnotationBeanPostProcessor.class).getScheduledTasks().forEach(ScheduledTask::cancel);
                sender = core.getBean(Connection.class);
                receiver = gateway.getBean(Connection.class);
                assertThat(gateway.getBeansOfType(RevocationPublisher.class)).isEmpty();
                assertThat(gateway.getBeansOfType(RevocationPollingLifecycle.class)).isEmpty();
                var worker = core.getBean(RevocationPollingLifecycle.class);
                assertThat(worker.isRunning()).isTrue();
                var publisher = core.getBean(RevocationPublisher.class);
                var auth = core.getBean(AuthService.class);
                var source = core.getBean(DataSource.class);
                var db = new JdbcTemplate(source);
                var pending = "SELECT count(*) FROM outbox_events WHERE published_at IS NULL";
                var uri = URI.create("ws://127.0.0.1:" + ((ServletWebServerApplicationContext) gateway)
                        .getWebServer().getPort() + "/v1/ws");
                String password = "a-secure-test-password";
                auth.register("alice", password, "Alice");
                var first = access(auth.login("alice", password, "pc"));
                var oldId = auth.authenticate(first).sessionId();
                var old = new Listener();
                var other = new Listener();
                var current = new Listener();
                var one = bind(http, uri, old, first);
                var two = bind(http, uri, other, first);
                var second = access(auth.login("alice", password, "pc"));
                var newId = auth.authenticate(second).sessionId();
                var live = bind(http, uri, current, second);
                try {
                    String event = "{\"sessionId\":\"%s\",\"reason\":\"LOGOUT\"}";
                    for (var invalid : new String[]{"", event + "{}", event.replace("LOGOUT", "UNKNOWN"),
                            event.replace("}", ",\"reason\":\"LOGOUT\"}"), event.replace("}", ",\"extra\":1}")}) {
                        sender.publish("session.revoked", invalid.formatted(newId).getBytes(StandardCharsets.UTF_8));
                    }
                    assertRevoked(old, oldId, "REPLACED");
                    assertRevoked(other, oldId, "REPLACED");
                    await().until(() -> db.queryForObject(pending, Integer.class) == 0);
                    // Exercise the single-batch API separately, after the Gateway resubscribes.
                    worker.stop();
                    var duplicate = event.replace("LOGOUT", "REPLACED").formatted(oldId);
                    sender.publish("session.revoked", duplicate.getBytes(StandardCharsets.UTF_8));
                    sender.flush(Duration.ofSeconds(2));
                    live.sendText(frame("ping", Map.of()), true).join();
                    assertThat(current.next()).contains("pong");

                    stopBroker();
                    await().until(() -> sender.getStatus() != Connection.Status.CONNECTED
                            && receiver.getStatus() != Connection.Status.CONNECTED);
                    auth.logout(second);
                    assertThatThrownBy(publisher::publishBatch).isInstanceOf(IllegalStateException.class)
                            .hasMessageContaining("NATS unavailable");
                    assertThat(db.queryForObject(pending, Integer.class)).isOne();
                    startBroker();
                    await().atMost(Duration.ofSeconds(15)).until(() -> sender.getStatus() == Connection.Status.CONNECTED
                            && receiver.getStatus() == Connection.Status.CONNECTED);
                    receiver.flush(Duration.ofSeconds(2));
                    assertThat(sender.getStatistics().getReconnects()).isPositive();
                    assertThat(publisher.publishBatch()).isOne();
                    assertRevoked(current, newId, "LOGOUT");
                    assertThat(db.queryForObject(pending, Integer.class)).isZero();
                } finally {
                    one.abort();
                    two.abort();
                    live.abort();
                }
            }
            assertThat(sender.getStatus()).isEqualTo(Connection.Status.CLOSED);
            assertThat(receiver.getStatus()).isEqualTo(Connection.Status.CLOSED);
        }
    }
}
