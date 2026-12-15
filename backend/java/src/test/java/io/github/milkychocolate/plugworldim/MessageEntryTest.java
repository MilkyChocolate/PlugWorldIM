package io.github.milkychocolate.plugworldim;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.milkychocolate.plugworldim.auth.ApiFailure;
import io.github.milkychocolate.plugworldim.auth.AuthService;
import io.github.milkychocolate.plugworldim.config.Config;
import io.github.milkychocolate.plugworldim.core.MessageHttp;
import io.github.milkychocolate.plugworldim.core.im.Social;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import java.net.URI;
import java.net.http.*;
import java.nio.file.Path;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.web.servlet.context.ServletWebServerApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import static org.assertj.core.api.Assertions.*;

class MessageEntryTest {
    @TempDir Path directory;
    private final ObjectMapper json = new ObjectMapper();

    @Test void validateAndDispatchBoundFrames() throws Exception {
        try (var pg = EmbeddedPostgres.builder().setPort(0).start(); var http = HttpClient.newHttpClient()) {
            CoreOutboxWiringTest.migrate(pg.getPostgresDatabase());
            var db = new JdbcTemplate(pg.getPostgresDatabase());
            var config = new HashMap<String,Object>(Map.of("postgresPort", pg.getPort(),
                    "postgresUser", "postgres", "postgresDatabase", "postgres"));
            var file = ConfigTest.write(directory, config);
            try (var core = Main.application(ServiceRole.CORE, Config.read(file.toString()), 0).run()) {
                var auth = core.getBean(AuthService.class);
                auth.register("alice", "a-secure-test-password", "Alice");
                var bob = auth.register("bob", "b-secure-test-password", "Bob");
                var login = auth.login("alice", "a-secure-test-password", "pc");
                var token = (String) ((Map<?,?>) login.get("tokens")).get("accessToken");
                var chat = core.getBean(Social.class).add(token, bob.userId()).directConversationId();
                config.put("coreUrl", "http://127.0.0.1:" + ((ServletWebServerApplicationContext) core).getWebServer().getPort());
                var gatewayConfig = Config.read(ConfigTest.write(directory, config).toString());
                try (var gateway = Main.application(ServiceRole.GATEWAY, gatewayConfig, 0).run()) {
                    assertThat(gateway.getBeansOfType(MessageHttp.class)).isEmpty();
                    int port = ((ServletWebServerApplicationContext) gateway).getWebServer().getPort();
                    var uri = URI.create("ws://127.0.0.1:" + port + "/v1/ws");
                    var message = AuthPostgresTest.frame("message.send", Map.of("conversationId", chat,
                            "content", Map.of("kind", "TEXT", "text", "sample")));
                    var id = json.readTree(message).get("requestId").asText();
                    var bind = AuthPostgresTest.frame("auth.bind", Map.of("accessToken", token));
                    var internal = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/internal/messages/send"))
                            .header("Content-Type", "application/json").header("Authorization", "Bearer " + token)
                            .POST(HttpRequest.BodyPublishers.ofString(message)).build();
                    assertThat(http.send(internal, HttpResponse.BodyHandlers.discarding()).statusCode()).isEqualTo(404);

                    for (var malformed : List.of(message + "{}", message.replace("\"1.0\"", "1.0"),
                            message.replace("\"TEXT\"", "\"TEXT\",\"kind\":\"TEXT\""))) {
                        var bad = new AuthPostgresTest.Listener();
                        var socket = http.newWebSocketBuilder().buildAsync(uri, bad).join();
                        socket.sendText(bind, true).join();
                        assertThat(bad.next()).contains("auth.ack");
                        socket.sendText(malformed, true).join();
                        assertThat(bad.next()).isEqualTo("CLOSED");
                    }

                    var listener = new AuthPostgresTest.Listener();
                    var socket = http.newWebSocketBuilder().buildAsync(uri, listener).join();
                    try {
                        socket.sendText(bind, true).join();
                        assertThat(listener.next()).contains("auth.ack");
                        socket.sendText(message.replace("sample", ""), true).join();
                        assertThat(listener.next()).contains(id, "VALIDATION_FAILED", "rejected");
                        socket.sendText(message.replace("sample", "x".repeat(4097)), true).join();
                        assertThat(listener.next()).contains(id, "VALIDATION_FAILED");
                        // Explicitly reject, then simulate the transaction service failing without a receipt.
                        var calls = new java.util.concurrent.atomic.AtomicInteger();
                        MessageHttp.Sender failures = (bearer, input) -> {
                            assertThat(bearer.equals(token)).isTrue();
                            assertThat(input.conversationId()).isEqualTo(chat);
                            assertThat(input.requestId().toString()).isEqualTo(id);
                            switch (calls.incrementAndGet()) {
                                case 1 -> throw new ApiFailure(403, "AUTHORIZATION_DENIED", "Denied");
                                case 2 -> throw new ApiFailure(409, "MESSAGE_REQUEST_CONFLICT", "Conflict");
                                case 4 -> {
                                    auth.logout(bearer);
                                    throw new ApiFailure(403, "AUTHORIZATION_DENIED", "Denied");
                                }
                                default -> throw new IllegalStateException("Commit unavailable");
                            }
                        };
                        ((org.springframework.context.support.GenericApplicationContext) core)
                                .registerBean("testSender", MessageHttp.Sender.class, () -> failures,
                                        definition -> definition.setPrimary(true));
                        socket.sendText(message, true).join();
                        assertThat(listener.next()).contains(id, "AUTHORIZATION_DENIED", "rejected");
                        socket.sendText(message, true).join();
                        assertThat(listener.next()).contains(id, "MESSAGE_REQUEST_CONFLICT", "rejected");
                        socket.sendText(message, true).join();
                        assertThat(listener.next()).isEqualTo("CLOSED");
                        assertThat(calls.get()).isEqualTo(3);
                        // Force revocation while Gateway awaits Core, with neither NATS nor reconciliation.
                        gateway.getBean(org.springframework.scheduling.annotation.ScheduledAnnotationBeanPostProcessor.class)
                                .getScheduledTasks().forEach(org.springframework.scheduling.config.ScheduledTask::cancel);
                        var stale = new AuthPostgresTest.Listener();
                        var pending = http.newWebSocketBuilder().buildAsync(uri, stale).join();
                        try {
                            pending.sendText(bind, true).join();
                            assertThat(stale.next()).contains("auth.ack");
                            pending.sendText(message, true).join();
                            assertThat(stale.next()).isEqualTo("CLOSED");
                            var direct = HttpRequest.newBuilder(internal, (name, value) -> true)
                                    .uri(URI.create(config.get("coreUrl") + "/internal/messages/send")).build();
                            assertThat(http.send(direct, HttpResponse.BodyHandlers.discarding()).statusCode()).isEqualTo(401);
                            assertThat(calls.get()).isEqualTo(4);
                        } finally {
                            pending.abort();
                        }
                        assertThat(db.queryForObject("SELECT count(*) FROM messages", Integer.class)).isZero();
                    } finally {
                        socket.abort();
                    }
                }
            }
        }
    }
}
