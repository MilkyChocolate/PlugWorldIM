package io.github.milkychocolate.plugworldim.config;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;

/** Validated configuration. Secret values are never included in toString(). */
public final class Config {
    public String postgresHost, postgresUser, postgresDatabase;
    public String postgresPasswordFile, jwtSigningKeyFile, coreUrl, natsUrl, publicOrigin;
    public String syncCursorKeyFile;
    public int postgresPort;
    public int accessTokenSeconds = 900;
    public int refreshTokenSeconds = 2592000;
    public int revocationPollMillis = 1000;
    public int revocationStopTimeoutMillis = 15000;
    private String password;
    private byte[] signingKey;
    private byte[] cursorKey;

    public static Config read(String filename) throws IOException {
        if (filename == null || filename.isBlank()) {
            throw new IllegalArgumentException("PWIM_CONFIG_FILE is required");
        }
        Path file = Path.of(filename).toAbsolutePath();
        Config config;
        try {
            config = new ObjectMapper().enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                    .readValue(Files.readAllBytes(file), Config.class);
        } catch (com.fasterxml.jackson.core.JsonProcessingException invalid) {
            throw new IllegalArgumentException("Runtime configuration must be a valid JSON object");
        }
        if (config == null) {
            throw new IllegalArgumentException("Runtime configuration must be a JSON object");
        }
        config.validate();
        Path parent = file.getParent();
        config.password = Files.readString(parent.resolve(config.postgresPasswordFile)).strip();
        config.signingKey = Files.readString(parent.resolve(config.jwtSigningKeyFile))
                .strip().getBytes(StandardCharsets.UTF_8);
        if (config.password.isEmpty() || config.signingKey.length < 32) {
            throw new IllegalArgumentException("Runtime credentials are invalid");
        }
        if (config.syncCursorKeyFile != null) {
            if (config.syncCursorKeyFile.isBlank()) throw new IllegalArgumentException("Empty cursor key path");
            config.cursorKey = Files.readString(parent.resolve(config.syncCursorKeyFile))
                    .strip().getBytes(StandardCharsets.UTF_8);
            if (config.cursorKey.length < 32 || java.util.Arrays.equals(config.cursorKey, config.signingKey)) {
                throw new IllegalArgumentException("Use a separate cursor key of at least 32 bytes");
            }
        }
        return config;
    }

    private void validate() {
        for (String value : new String[]{postgresHost, postgresUser, postgresDatabase,
                postgresPasswordFile, jwtSigningKeyFile, coreUrl, natsUrl}) {
            if (value == null || value.isBlank()) {
                throw new IllegalArgumentException("Runtime configuration is incomplete");
            }
        }
        if (postgresPort < 1 || postgresPort > 65535) {
            throw new IllegalArgumentException("Invalid database port");
        }
        if (accessTokenSeconds <= 0 || refreshTokenSeconds <= accessTokenSeconds) {
            throw new IllegalArgumentException("Refresh duration must exceed positive access duration");
        }
        if (revocationPollMillis <= 0 || revocationStopTimeoutMillis <= 0) {
            throw new IllegalArgumentException("Revocation polling durations must be positive");
        }
        endpoint(coreUrl, Set.of("http", "https"), "coreUrl", false);
        endpoint(natsUrl, Set.of("nats", "tls"), "natsUrl", false);
        if (publicOrigin != null) {
            endpoint(publicOrigin, Set.of("https"), "publicOrigin", true);
        }
    }

    private static void endpoint(String value, Set<String> schemes, String field, boolean origin) {
        URI uri;
        try {
            uri = URI.create(value);
        } catch (IllegalArgumentException invalid) {
            throw new IllegalArgumentException("Invalid " + field);
        }
        if (uri.getScheme() == null || !schemes.contains(uri.getScheme()) || uri.getHost() == null || uri.getRawUserInfo() != null
                || uri.getRawQuery() != null || uri.getRawFragment() != null
                || (uri.getPort() != -1 && (uri.getPort() < 1 || uri.getPort() > 65535))
                || (origin && !uri.getRawPath().isEmpty())
                || (!origin && !uri.getRawPath().isEmpty() && !uri.getRawPath().equals("/"))) {
            throw new IllegalArgumentException("Invalid " + field);
        }
    }

    public String databasePassword() { return password; }
    public byte[] signingKey() { return signingKey.clone(); }
    public byte[] cursorSigningKey() {
        if (cursorKey != null) return cursorKey.clone();
        // Domain separation for installations with only the original signing secret.
        try {
            var mac = javax.crypto.Mac.getInstance("HmacSHA256");
            mac.init(new javax.crypto.spec.SecretKeySpec(signingKey, "HmacSHA256"));
            return mac.doFinal("plugworldim:sync-cursor-key:v1".getBytes(StandardCharsets.UTF_8));
        } catch (java.security.GeneralSecurityException failure) {
            throw new IllegalStateException("Cannot derive sync key", failure);
        }
    }
}
