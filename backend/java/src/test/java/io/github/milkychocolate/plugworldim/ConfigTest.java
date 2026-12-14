package io.github.milkychocolate.plugworldim;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.milkychocolate.plugworldim.config.Config;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import static org.assertj.core.api.Assertions.*;

class ConfigTest {
    @TempDir Path directory;

    @Test void cursorKeyIsStableSeparateAndDefensivelyCopied() throws Exception {
        var first = config(directory);
        byte[] derived = first.cursorSigningKey();
        assertThat(derived).hasSize(32).isNotEqualTo(first.signingKey());
        assertThat(config(directory).cursorSigningKey()).containsExactly(derived);
        var path = write(directory, Map.of("syncCursorKeyFile", "cursor.txt"));
        var key = directory.resolve("cursor.txt");
        for (String bad : java.util.List.of("short", Files.readString(directory.resolve("signing.txt")))) {
            Files.writeString(key, bad);
            assertThatIllegalArgumentException().isThrownBy(() -> Config.read(path.toString()));
        }
        Files.writeString(key, "z".repeat(32));
        var configured = Config.read(path.toString());
        configured.cursorSigningKey()[0] = 0;
        assertThat(configured.cursorSigningKey()).containsExactly("z".repeat(32).getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    static Config config(Path directory) throws Exception {
        return Config.read(write(directory, Map.of()).toString());
    }

    static Path write(Path directory, Map<String, Object> overrides) throws Exception {
        Files.writeString(directory.resolve("password.txt"), "test-only-password");
        Files.writeString(directory.resolve("signing.txt"), "test-only-signing-material-32-bytes-minimum");
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("postgresHost", "127.0.0.1");
        fields.put("postgresPort", 1);
        fields.put("postgresUser", "test_user");
        fields.put("postgresDatabase", "test_database");
        fields.put("postgresPasswordFile", "password.txt");
        fields.put("jwtSigningKeyFile", "signing.txt");
        fields.put("coreUrl", "http://127.0.0.1:8080");
        fields.put("natsUrl", "nats://127.0.0.1:4222");
        fields.putAll(overrides);
        Path file = directory.resolve("config.json");
        new ObjectMapper().writeValue(file.toFile(), fields);
        return file;
    }

    @Test void loadsRelativeSecretsAndProtectsKey() throws Exception {
        Config c = config(directory);
        assertThat(c.databasePassword()).isEqualTo("test-only-password");
        assertThat(c.accessTokenSeconds).isEqualTo(900);
        assertThat(c.refreshTokenSeconds).isEqualTo(2592000);
        assertThat(c.revocationPollMillis).isEqualTo(1000);
        assertThat(c.revocationStopTimeoutMillis).isEqualTo(15000);
        byte first = c.signingKey()[0];
        byte[] changed = c.signingKey(); changed[0] = 0;
        assertThat(c.signingKey()[0]).isEqualTo(first);
        assertThat(c.toString()).doesNotContain("test-only-password", "signing-material");
    }

    @Test void requiresConfigPath() {
        assertThatThrownBy(() -> Config.read(null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Config.read(" ")).isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest @ValueSource(strings = {"null", "[]", "{}", "{} {}", "{\"unknown\":\"private-value\"}"})
    void rejectsMalformedOrIncompleteConfigWithoutEcho(String json) throws Exception {
        Path file = directory.resolve("bad.json"); Files.writeString(file, json);
        assertThatThrownBy(() -> Config.read(file.toString()))
                .isInstanceOf(IllegalArgumentException.class).hasMessageNotContaining("private-value");
    }

    @ParameterizedTest @ValueSource(ints = {0, -1, 65536})
    void rejectsInvalidPorts(int port) throws Exception {
        Path file = write(directory, Map.of("postgresPort", port));
        assertThatThrownBy(() -> Config.read(file.toString())).hasMessage("Invalid database port");
    }

    @Test void rejectsInvalidTokenDurations() throws Exception {
        Path file = write(directory, Map.of("accessTokenSeconds", 10, "refreshTokenSeconds", 10));
        assertThatThrownBy(() -> Config.read(file.toString())).isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest @ValueSource(strings = {"revocationPollMillis", "revocationStopTimeoutMillis"})
    void rejectsInvalidRevocationDurations(String key) throws Exception {
        for (int value : new int[]{0, -1}) {
            Path file = write(directory, Map.of(key, value));
            assertThatThrownBy(() -> Config.read(file.toString())).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @ParameterizedTest @ValueSource(strings = {"localhost", "http://localhost", "https://localhost/", "https://user:secret@localhost", "https://localhost?q=1", "https://localhost#fragment", "https://localhost:99999", "bad uri"})
    void rejectsInvalidPublicOrigin(String origin) throws Exception {
        Path file = write(directory, Map.of("publicOrigin", origin));
        assertThatThrownBy(() -> Config.read(file.toString()))
                .isInstanceOf(IllegalArgumentException.class).hasMessageNotContaining("secret");
    }

    @Test void acceptsHttpsOrigin() throws Exception {
        Path file = write(directory, Map.of("publicOrigin", "https://localhost:8443"));
        assertThat(Config.read(file.toString()).publicOrigin).isEqualTo("https://localhost:8443");
    }

    @Test void rejectsShortSecret() throws Exception {
        Path file = write(directory, Map.of());
        Files.writeString(directory.resolve("signing.txt"), "short");
        assertThatThrownBy(() -> Config.read(file.toString())).hasMessage("Runtime credentials are invalid");
    }
}
