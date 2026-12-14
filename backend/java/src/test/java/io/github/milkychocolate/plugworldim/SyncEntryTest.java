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
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.web.servlet.context.ServletWebServerApplicationContext;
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

    @Test void bothRolesValidateBeforeReadingAndNeverSynthesizePages() throws Exception {
        try (var pg = EmbeddedPostgres.builder().setPort(0).start(); var client = HttpClient.newHttpClient()) {
            http = client;
            CoreOutboxWiringTest.migrate(pg.getPostgresDatabase());
            var config = new HashMap<String,Object>(Map.of("postgresPort", pg.getPort(),
                    "postgresUser", "postgres", "postgresDatabase", "postgres"));
            var file = ConfigTest.write(directory, config);
            try (var core = Main.application(ServiceRole.CORE, Config.read(file.toString()), 0).run()) {
                var auth = core.getBean(AuthService.class);
                var user = auth.register("alice", "a-secure-test-password", "Alice");
                var login = auth.login("alice", "a-secure-test-password", "pc");
                var token = (String) ((Map<?,?>) login.get("tokens")).get("accessToken");
                var cursor = core.getBean(SyncCursor.class);
                config.put("coreUrl", "http://127.0.0.1:" + ((ServletWebServerApplicationContext) core).getWebServer().getPort());
                var gatewayConfig = Config.read(ConfigTest.write(directory, config).toString());
                try (var gateway = Main.application(ServiceRole.GATEWAY, gatewayConfig, 0).run()) {
                    base = "http://127.0.0.1:" + ((ServletWebServerApplicationContext) gateway).getWebServer().getPort();
                    assertThat(gateway.getBeansOfType(SyncCursor.class)).isEmpty();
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
                    request("user", input, token, 503);
                    request("user", input.replace(":100", ":1e9999"), token, 503);
                    request("conversation", history, token, 503);
                    // Inspect the handoff and force query failures without returning fabricated pages.
                    core.getBeanFactory().registerSingleton("testQueries", new SyncHttp.Queries() {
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
                    });
                    var signed = input.replace("\"0\"", "\"" + cursor.encode(user.userId(), 9) + "\"");
                    assertThat(request("user", signed, token, 500).path("requestId").asText()).isEqualTo(id.toString());
                    assertThat(request("conversation", history, token, 403).at("/error/code").asText())
                            .isEqualTo("AUTHORIZATION_DENIED");
                    auth.logout(token);
                    request("user", input, token, 401);
                }
            }
        }
    }
}
