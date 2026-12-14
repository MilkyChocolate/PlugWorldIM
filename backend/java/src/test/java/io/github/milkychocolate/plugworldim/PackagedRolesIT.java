package io.github.milkychocolate.plugworldim;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.milkychocolate.plugworldim.auth.Tokens;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import java.net.*;
import java.net.http.*;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.jar.JarFile;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/** Explicitly test a previously built JAR, including one produced outside this checkout. */
class PackagedRolesIT extends LocalNatsFixture {
    private static final String HOST = "127.0.0.1";
    private static final String DATABASE = "pwim_jar_test";
    private final ObjectMapper json = new ObjectMapper();
    private final List<Process> servers = new ArrayList<>();
    private final Map<String,String> passwords = Map.of(
            "core", Tokens.random(), "gateway", Tokens.random(), "migrator", Tokens.random());
    private final String signingKey = Tokens.random();

    @AfterEach void stopServers() throws Exception {
        for (var process : servers.reversed()) process.destroyForcibly().waitFor();
    }

    private void provision(int port, String user, String... args) throws Exception {
        var command = new ArrayList<String>();
        command.add(System.getenv().getOrDefault("PWIM_SOCIAL_PYTHON", "python"));
        command.addAll(List.of(args));
        var log = Files.createTempFile(directory, "database-", ".log");
        var builder = new ProcessBuilder(command).directory(Path.of("../..").toFile())
                .redirectErrorStream(true).redirectOutput(log.toFile());
        var env = builder.environment();
        env.keySet().removeIf(k -> k.startsWith("PG") || k.startsWith("PWIM_"));
        env.put("PGHOST", HOST);
        env.put("PGPORT", String.valueOf(port));
        env.put("PGDATABASE", DATABASE);
        env.put("PGUSER", user);
        String psql = System.getenv("PWIM_SOCIAL_PSQL");
        if (psql != null && !psql.isBlank()) env.put("PSQL", psql);
        if (user.equals("postgres")) {
            passwords.forEach((role, password) -> env.put("PWIM_" + role.toUpperCase(Locale.ROOT) + "_PASSWORD", password));
        } else {
            env.put("PGPASSWORD", passwords.get("migrator"));
        }
        var process = builder.start();
        try {
            assertThat(process.waitFor(120, TimeUnit.SECONDS)).as("database setup timeout").isTrue();
            assertThat(process.exitValue()).as("%s %s", args[0], args[1]).isZero();
        } finally {
            if (process.isAlive()) process.destroyForcibly().waitFor();
        }
    }

    private int launch(Path jar, String role, int databasePort, int corePort, HttpClient http) throws Exception {
        var dir = Files.createDirectory(directory.resolve(role));
        int port;
        try (var socket = new ServerSocket(0, 1, InetAddress.getByName(HOST))) {
            port = socket.getLocalPort();
        }
        var config = ConfigTest.write(dir, Map.of("postgresPort", databasePort, "postgresDatabase", DATABASE,
                "postgresUser", "pwim_jar_" + role, "coreUrl", "http://" + HOST + ":" + (corePort == 0 ? port : corePort),
                "natsUrl", natsUrl()));
        Files.writeString(dir.resolve("password.txt"), passwords.get(role));
        Files.writeString(dir.resolve("signing.txt"), signingKey);
        var builder = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-jar", jar.toString(), role).directory(dir.toFile())
                .redirectErrorStream(true).redirectOutput(dir.resolve("server.log").toFile());
        var env = builder.environment();
        env.keySet().removeIf(k -> k.startsWith("SPRING_") || k.startsWith("PWIM_") || k.startsWith("SERVER_"));
        env.put("SERVER_ADDRESS", HOST);
        env.put("PWIM_CONFIG_FILE", config.toAbsolutePath().toString());
        env.put("PWIM_LISTEN_PORT", String.valueOf(port));
        var server = builder.start();
        servers.add(server);
        var health = HttpRequest.newBuilder(URI.create("http://" + HOST + ":" + port + "/__infra/health"))
                .timeout(Duration.ofSeconds(3)).build();
        await().alias(role + " database readiness").atMost(Duration.ofSeconds(45)).until(() -> {
            if (!server.isAlive()) throw new IllegalStateException(role + " exited with " + server.exitValue());
            try {
                var response = http.send(health, HttpResponse.BodyHandlers.ofString());
                var body = json.readTree(response.body());
                return response.statusCode() == 200 && role.equals(body.path("role").asText())
                        && "UP".equals(body.path("database").asText());
            } catch (ConnectException starting) {
                return false;
            }
        });
        return port;
    }

    private JsonNode post(HttpClient http, URI base, String path, Map<String,String> body,
                          String bearer, int status) throws Exception {
        var request = HttpRequest.newBuilder(base.resolve(path)).timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
        if (bearer != null) request.header("Authorization", "Bearer " + bearer);
        var response = http.send(request.build(), HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).as(path).isEqualTo(status);
        return json.readTree(response.body());
    }

    @Test void oneJarRunsBothRolesWithFormalGrants() throws Exception {
        var jar = Path.of(Objects.requireNonNull(System.getProperty("pwim.jar"), "Set -Dpwim.jar")).toRealPath();
        try (var archive = new JarFile(jar.toFile());
             var files = Files.walk(Path.of("src/main/resources/mappers"))) {
            var expected = files.filter(Files::isRegularFile).toList();
            assertThat(expected).isNotEmpty();
            for (var file : expected) {
                var name = "BOOT-INF/classes/" + Path.of("src/main/resources").relativize(file).toString().replace('\\', '/');
                assertThat(archive.getEntry(name)).as(name).isNotNull();
            }
            var properties = archive.getEntry("BOOT-INF/classes/application.properties");
            if (properties != null) {
                var packaged = new Properties();
                try (var input = archive.getInputStream(properties)) {
                    packaged.load(input);
                }
                assertThat(packaged.getProperty("spring.profiles.active")).isNotEqualTo("db-only");
            }
        }
        startBroker();
        try (var pg = EmbeddedPostgres.builder().setPort(0).start(); var http = HttpClient.newHttpClient()) {
            new JdbcTemplate(pg.getPostgresDatabase()).execute("CREATE DATABASE " + DATABASE);
            String roles = "contracts/database/provision_roles.py";
            provision(pg.getPort(), "postgres", roles, "bootstrap", "--confirm-database", DATABASE, "--role-prefix", "pwim_jar");
            provision(pg.getPort(), "pwim_jar_migrator", "contracts/database/migrate.py", "--directory", "contracts/database/migrations");
            provision(pg.getPort(), "postgres", roles, "grant", "--confirm-database", DATABASE, "--role-prefix", "pwim_jar");
            int core = launch(jar, "core", pg.getPort(), 0, http);
            int gateway = launch(jar, "gateway", pg.getPort(), core, http);
            var base = URI.create("http://" + HOST + ":" + gateway);
            String password = Tokens.random();
            post(http, base, "/v1/auth/register", Map.of("username", "alice", "password", password,
                    "displayName", "Alice"), null, 201);
            var login = post(http, base, "/v1/auth/login", Map.of("username", "alice", "password", password,
                    "clientType", "DESKTOP", "deviceId", "pc", "clientVersion", "test", "protocolVersion", "1"), null, 200);
            String access = login.path("tokens").path("accessToken").asText();
            var listener = new AuthPostgresTest.Listener();
            var socket = http.newWebSocketBuilder().buildAsync(URI.create("ws://" + HOST + ":" + gateway + "/v1/ws"),
                    listener).get(10, TimeUnit.SECONDS);
            try {
                socket.sendText(AuthPostgresTest.frame("auth.bind", Map.of("accessToken", access)), true).join();
                assertThat(listener.next()).contains("auth.ack", "\"bound\"");
                post(http, base, "/v1/auth/logout", Map.of(), access, 204);
                var event = json.readTree(listener.next());
                assertThat(event.path("type").asText()).isEqualTo("session.revoked");
                assertThat(event.path("payload").path("reason").asText()).isEqualTo("LOGOUT");
                assertThat(listener.next()).isEqualTo("CLOSED");
            } finally {
                socket.abort();
            }
        }
    }
}
