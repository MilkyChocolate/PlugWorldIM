
package io.github.milkychocolate.plugworldim;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.milkychocolate.plugworldim.auth.ApiFailure;
import io.github.milkychocolate.plugworldim.auth.AuthService;
import io.github.milkychocolate.plugworldim.config.Config;
import io.github.milkychocolate.plugworldim.core.im.*;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import java.net.URI;
import java.net.http.*;
import java.nio.file.Path;
import java.util.*;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.web.servlet.context.ServletWebServerApplicationContext;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import static org.assertj.core.api.Assertions.*;

class SyncEntryTest {
    @TempDir Path directory;
    private final ObjectMapper json = new ObjectMapper();
    private final UUID id = UUID.randomUUID();
    private String base;
    private HttpClient http;

    private JsonNode request(String path, String body, String token, int status) throws Exception {
        var builder = HttpRequest.newBuilder(URI.create(base + "/v1/sync/" + path))
                .header("Content-Type", "application/json");
        if (token != null) builder.header("Authorization", "Bearer " + token);
        var response = http.send(builder.POST(HttpRequest.BodyPublishers.ofString(body)).build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(status);
        if (status == 413) return null;
        assertThat(response.headers().firstValue("Cache-Control")).contains("no-store");
        assertThat(response.body()).doesNotContain("private-error", "Bearer ");
        var result = json.readTree(response.body());
        assertThat(UUID.fromString(result.path("requestId").asText())).isNotNull();
        if (status >= 400) assertThat(result.has("nextCursor") || result.has("events") || result.has("messages")).isFalse();
        return result;
    }

    @FunctionalInterface
    private interface Scenario {
        void run(GenericApplicationContext core) throws Exception;
    }

    private void withRoles(Scenario scenario) throws Exception {
        try (var pg = EmbeddedPostgres.builder().setPort(0).start(); var client = HttpClient.newHttpClient()) {
            http = client;
            CoreOutboxWiringTest.migrate(pg.getPostgresDatabase());
            var config = new HashMap<String,Object>(Map.of("postgresPort", pg.getPort(),
                    "postgresUser", "postgres", "postgresDatabase", "postgres"));
            var file = ConfigTest.write(directory, config);
            try (var core = Main.application(ServiceRole.CORE, Config.read(file.toString()), 0).run()) {
                config.put("coreUrl", "http://127.0.0.1:" + ((ServletWebServerApplicationContext) core).getWebServer().getPort());
                var gatewayConfig = Config.read(ConfigTest.write(directory, config).toString());
                try (var gateway = Main.application(ServiceRole.GATEWAY, gatewayConfig, 0).run()) {
                    base = "http://127.0.0.1:" + ((ServletWebServerApplicationContext) gateway).getWebServer().getPort();
                    assertThat(gateway.getBeansOfType(SyncCursor.class)).isEmpty();
                    scenario.run((GenericApplicationContext) core);
                }
            }
        }
    }

    @Test void bothRolesValidateBeforeReadingAndNeverSynthesizePages() throws Exception {
        withRoles(core -> {
            var auth = core.getBean(AuthService.class);
            var user = auth.register("alice", "a-secure-test-password", "Alice");
            var token = AuthPostgresTest.access(auth.login("alice", "a-secure-test-password", "pc"));
            var cursor = core.getBean(SyncCursor.class);
            var input = """
                    {"syncVersion":"1.0","type":"sync.user.request","requestId":"%s","cursor":"0","limit":100}
                    """.formatted(id);
            var history = """
                    {"syncVersion":"1.0","type":"sync.conversation.request","requestId":"%s",
                     "conversationId":"%s","afterSeq":9223372036854775808,"limit":1e9999}
                    """.formatted(id, UUID.randomUUID());
            var future = input.replace("\"1.0\"", "\"2.0\"");
            assertThat(request("user", future, null, 401).at("/error/code").asText()).isEqualTo("AUTH_REQUIRED");
            assertThat(request("user", future, token, 426).path("requestId").asText()).isEqualTo(id.toString());
            request("conversation?limit=1", history, null, 400);
            request("user", " ".repeat(65537), token, 413);
            for (var invalid : List.of(input + "{}", input.replace(":100", ":1.00000000000000001"),
                    input.replace(":100", ":1e2e3"), input.replace(":100", ":0"), input.replace(":100", ":1,\"limit\":2"),
                    input.replace("\"0\"", "\"" + cursor.encode(UUID.randomUUID(), 9) + "\""))) {
                request("user", invalid, token, 400);
            }

            // PW-07: exercise the real default queries before injecting transport failures.
            assertThat(core.getBeansOfType(SyncHttp.Queries.class)).hasSize(1);
            assertThat(core.getBean(SyncHttp.Queries.class)).isInstanceOf(SyncService.class);
            var empty = request("user", input, token, 200);
            assertThat(empty.path("events").isArray()).isTrue();
            assertThat(empty.path("events").size()).isZero();
            assertThat(empty.path("nextCursor").asText()).isEqualTo("0");
            assertThat(empty.path("hasMore").asBoolean()).isFalse();
            request("user", input.replace(":100", ":1e9999"), token, 200);
            var missing = input.replace("\"0\"", "\"" + cursor.encode(user.userId(), 9) + "\"");
            request("user", missing, token, 400);
            assertThat(request("conversation", history, token, 403).at("/error/code").asText())
                    .isEqualTo("AUTHORIZATION_DENIED");

            // Force failures independently of whether the production query bean has landed.
            core.registerBean("failingQueries", SyncHttp.Queries.class, () -> new SyncHttp.Queries() {
                public SyncHttp.UserPage user(String bearer, SyncRequest.User decoded, long position) {
                    assertThat(position).isEqualTo(9);
                    assertThat(decoded.limit()).isEqualTo(100);
                    throw new IllegalStateException("private-error");
                }

                public SyncHttp.ConversationPage conversation(String bearer, SyncRequest.Conversation decoded) {
                    assertThat(decoded.afterSeq()).isEqualTo(Long.MAX_VALUE);
                    assertThat(decoded.limit()).isEqualTo(100);
                    throw new ApiFailure(403, "AUTHORIZATION_DENIED", "Conversation unavailable.");
                }
            }, definition -> definition.setPrimary(true));
            var signed = input.replace("\"0\"", "\"" + cursor.encode(user.userId(), 9) + "\"");
            assertThat(request("user", signed, token, 500).path("requestId").asText()).isEqualTo(id.toString());
            assertThat(request("conversation", history, token, 403).at("/error/code").asText())
                    .isEqualTo("AUTHORIZATION_DENIED");
            auth.logout(token);
            request("user", input, token, 401);
        });
    }

    @Test void pagesRoundTripThroughGatewayWithCommittedEventsAndMessages() throws Exception {
        withRoles(core -> {
            var auth = core.getBean(AuthService.class);
            var alice = auth.register("alice", "a-secure-test-password", "Alice");
            var bob = auth.register("bob", "b-secure-test-password", "Bob");
            var token = AuthPostgresTest.access(auth.login("alice", "a-secure-test-password", "pc"));
            var chat = core.getBean(Social.class).add(token, bob.userId()).directConversationId();
            var saved = core.getBean(MessageService.class).send(token,
                    new Messages.SendRequest(UUID.randomUUID(), chat, "line one\n第二行"));
            var cursor = core.getBean(SyncCursor.class);
            var db = new JdbcTemplate(core.getBean(DataSource.class));
            var positions = db.queryForList("SELECT cursor_id FROM user_sync_events WHERE user_id=? ORDER BY cursor_id",
                    Long.class, alice.userId());
            assertThat(positions).hasSize(2);

            // Never let a test fixture hide missing production query wiring.
            assertThat(core.getBeansOfType(SyncHttp.Queries.class)).hasSize(1);
            assertThat(core.getBean(SyncHttp.Queries.class)).isInstanceOf(SyncService.class);

            String next = "0";
            for (int i = 0; i < positions.size(); i++) {
                var pageId = UUID.randomUUID();
                var input = json.writeValueAsString(Map.of("syncVersion", "1.0", "type", "sync.user.request",
                        "requestId", pageId, "cursor", next, "limit", 1));

                if (i == 1) {
                    // A malformed member event is allowed by the current schema. It is the
                    // lookahead row here; the whole page must fail without a new cursor.
                    long bad = db.queryForObject("""
                            INSERT INTO user_sync_events(user_id,event_type,payload)
                            VALUES(?,'membership.changed',CAST(? AS jsonb)) RETURNING cursor_id
                            """, Long.class, alice.userId(), json.writeValueAsString(Map.of(
                            "kind", "membership.changed", "eventId", UUID.randomUUID(),
                            "subjectId", chat, "revision", 1)));
                    try {
                        assertThat(request("user", input, token, 500).path("requestId").asText())
                                .isEqualTo(pageId.toString());
                    } finally {
                        assertThat(db.update("DELETE FROM user_sync_events WHERE user_id=? AND cursor_id=?",
                                alice.userId(), bad)).isOne();
                    }
                    // Retry the identical input after repairing the isolated fixture.
                }

                var page = request("user", input, token, 200);
                assertThat(page.path("requestId").asText()).isEqualTo(pageId.toString());
                assertThat(page.path("type").asText()).isEqualTo("sync.user.page");
                assertThat(page.path("events").size()).isOne();
                assertThat(page.at("/events/0/kind").asText()).isEqualTo(i == 0 ? "friend.changed" : "conversation.changed");
                assertThat(page.at("/events/0/subjectId").asText()).isEqualTo(chat.toString());
                assertThat(page.get("hasMore").booleanValue()).isEqualTo(i == 0);
                next = page.get("nextCursor").textValue();
                assertThat(next).isEqualTo(page.at("/events/0/cursor").asText());
                assertThat(cursor.decode(alice.userId(), next)).isEqualTo(positions.get(i));

                if (i == 0) {
                    var other = AuthPostgresTest.access(auth.login("bob", "b-secure-test-password", "pc"));
                    request("user", input.replace("\"0\"", "\"" + next + "\""), other, 400);
                }
            }

            var exhausted = json.writeValueAsString(Map.of("syncVersion", "1.0", "type", "sync.user.request",
                    "requestId", UUID.randomUUID(), "cursor", next, "limit", 1));
            var empty = request("user", exhausted, token, 200);
            assertThat(empty.path("events").isArray()).isTrue();
            assertThat(empty.path("events").size()).isZero();
            assertThat(empty.path("nextCursor").asText()).isEqualTo(next);
            assertThat(empty.path("hasMore").asBoolean()).isFalse();

            var history = json.writeValueAsString(Map.of("syncVersion", "1.0", "type", "sync.conversation.request",
                    "requestId", id, "conversationId", chat, "afterSeq", 0, "limit", 1));
            var page = request("conversation", history, token, 200);
            assertThat(page.path("requestId").asText()).isEqualTo(id.toString());
            assertThat(page.path("type").asText()).isEqualTo("sync.conversation.page");
            assertThat(page.path("conversationId").asText()).isEqualTo(chat.toString());
            assertThat(page.path("messages").size()).isOne();
            assertThat(page.at("/messages/0/requestId").asText()).isEqualTo(saved.requestId().toString());
            assertThat(page.at("/messages/0/senderId").asText()).isEqualTo(alice.userId().toString());
            assertThat(page.at("/messages/0/messageId").asText()).isEqualTo(saved.messageId().toString());
            assertThat(page.at("/messages/0/content/text").asText()).isEqualTo(saved.text());
            assertThat(page.at("/messages/0/seq").asLong()).isOne();

            var end = request("conversation", history.replace("\"afterSeq\":0", "\"afterSeq\":1")
                    .replace(id.toString(), UUID.randomUUID().toString()), token, 200);
            assertThat(end.get("messages").isEmpty()).isTrue();
            assertThat(end.get("hasMore").booleanValue()).isFalse();
            assertThat(request("conversation", history.replace("\"afterSeq\":0", "\"afterSeq\":9223372036854775808"),
                    token, 200).path("messages").size()).isZero();
        });
    }
}
