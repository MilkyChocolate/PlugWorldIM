package io.github.milkychocolate.plugworldim;

import com.fasterxml.jackson.databind.*;
import io.github.milkychocolate.plugworldim.core.im.SocialHttp;
import java.net.URI;
import java.net.http.*;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mybatis.spring.boot.autoconfigure.MybatisAutoConfiguration;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration;
import org.springframework.boot.web.servlet.context.ServletWebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.*;
import static org.assertj.core.api.Assertions.*;

/** Real HTTP into an explicitly assembled adapter, production service/XML and restricted PG16 LOGIN. */
class SocialHttpPostgresTest {
    @TempDir static Path directory;
    static SocialHttpDatabase db;
    static ConfigurableApplicationContext context;
    static HttpClient client;
    static String base, aliceToken, bobToken, charlieToken;
    static JsonNode contract;
    static final ObjectMapper JSON = new ObjectMapper();
    static final UUID ALICE = UUID.fromString("7fffffff-ffff-ffff-ffff-ffffffffffff");
    static final UUID BOB = UUID.fromString("80000000-0000-0000-0000-000000000000");
    static final UUID CHARLIE = UUID.fromString("00000000-0000-0000-0000-000000000001");

    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration(exclude = {DataSourceAutoConfiguration.class, MybatisAutoConfiguration.class})
    @Import(SocialHttp.class)
    static class HttpAssembly { }

    @BeforeAll static void start() throws Exception {
        db = new SocialHttpDatabase(directory);
        try {
            contract = JSON.readTree(Files.readString(db.root.resolve("contracts/http/friends.openapi.json")));
            var app = new SpringApplication(HttpAssembly.class);
            app.addInitializers(c -> c.getBeanFactory().registerSingleton("social", db.social));
            app.setDefaultProperties(Map.of("server.port", 0, "server.address", "127.0.0.1", "spring.main.banner-mode", "off",
                    "server.error.include-message", "never", "server.error.include-stacktrace", "never", "server.error.include-binding-errors", "never"));
            context = app.run();
            base = "http://127.0.0.1:" + ((ServletWebServerApplicationContext)context).getWebServer().getPort();
            client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();
        } catch (Exception | Error failure) {
            if (context != null) context.close();
            db.close(); throw failure;
        }
    }
    @AfterAll static void stop() throws Exception {
        try {
            if (client != null) { client.close(); assertThat(client.isTerminated()).isTrue(); }
        } finally {
            try { if (context != null) { context.close(); assertThat(context.isActive()).isFalse(); } }
            finally { if (db != null) db.close(); }
        }
    }
    @BeforeEach void clean() throws Exception {
        db.admin.execute("TRUNCATE group_operation_receipts,user_sync_events,outbox_events,messages,conversation_members,friendships,conversations,sessions,users");
        aliceToken = db.seed(ALICE, "alice"); bobToken = db.seed(BOB, "bob"); charlieToken = db.seed(CHARLIE, "charlie");
    }
    static HttpResponse<String> send(String method, String path, String token, String body) throws Exception {
        var request = request(method, path, body);
        if (token != null) request.header("Authorization", "Bearer " + token);
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }
    static HttpRequest.Builder request(String method, String path, String body) {
        return HttpRequest.newBuilder(URI.create(base + path)).timeout(java.time.Duration.ofSeconds(20)).header("Accept", "application/json")
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
    }
    static HttpResponse<String> put(String token, UUID target) throws Exception { return send("PUT", "/v1/friends/" + target, token, null); }
    static JsonNode success(HttpResponse<String> response, int status, String schema) throws Exception {
        assertThat(response.statusCode()).isEqualTo(status);
        assertThat(response.headers().firstValue("Cache-Control")).contains("no-store");
        var value = JSON.readTree(response.body()); shape(value, contract.path("components").path("schemas").path(schema));
        return value;
    }
    // Checks the actual response against the local contract's strict object shape, UUID and array rules.
    static void shape(JsonNode value, JsonNode schema) {
        if (schema.has("$ref")) { shape(value, contract.at(schema.path("$ref").asText().substring(1))); return; }
        switch (schema.path("type").asText()) {
            case "object" -> {
                assertThat(value.isObject()).isTrue(); Set<String> names = new HashSet<>(); value.fieldNames().forEachRemaining(names::add);
                Set<String> expected = new HashSet<>(); schema.path("properties").fieldNames().forEachRemaining(expected::add);
                assertThat(names).containsExactlyInAnyOrderElementsOf(expected);
                schema.path("properties").fields().forEachRemaining(field -> shape(value.get(field.getKey()), field.getValue()));
            }
            case "array" -> {
                assertThat(value.isArray()).isTrue();
                if (schema.has("minItems")) assertThat(value.size()).isGreaterThanOrEqualTo(schema.path("minItems").asInt());
                if (schema.has("maxItems")) assertThat(value.size()).isLessThanOrEqualTo(schema.path("maxItems").asInt());
                if (schema.path("uniqueItems").asBoolean()) { Set<JsonNode> distinct = new HashSet<>(); value.forEach(distinct::add); assertThat(distinct).hasSize(value.size()); }
                value.forEach(item -> shape(item, schema.path("items")));
            }
            case "string" -> { assertThat(value.isTextual()).isTrue(); if (schema.path("format").asText().equals("uuid")) assertThat(UUID.fromString(value.asText()).toString()).isEqualToIgnoringCase(value.asText()); }
            case "boolean" -> assertThat(value.isBoolean()).isTrue();
            default -> throw new AssertionError("Unsupported response schema");
        }
    }
    static void error(HttpResponse<String> response, int status, String code) throws Exception {
        var value = success(response, status, "Error"); assertThat(value.path("error").path("code").asText()).isEqualTo(code); safe(response);
    }
    static void safe(HttpResponse<String> response) {
        assertThat(response.body()).doesNotContain(aliceToken, bobToken, charlieToken, "password_hash", "not-a-real-password-hash", "test-only-password", "signing-material", "org.postgresql", "PSQLException", "INSERT INTO", "SELECT ", "stackTrace", "pwim_social_http_core");
    }

    @Test void emptyListIsACompleteSuccessfulSnapshot() throws Exception {
        assertThat(success(send("GET", "/v1/friends", aliceToken, null), 200, "FriendList").path("friends")).isEmpty(); db.noWrites();
    }
    @Test void createLostResponseRetryAndReverseReplayHaveTheSameCanonicalReceipt() throws Exception {
        var first = success(put(aliceToken, BOB), 201, "AddFriendResult");
        assertThat(first.path("created").asBoolean()).isTrue();
        assertThat(first.path("friendshipId")).isEqualTo(first.path("directConversationId"));
        assertThat(first.path("normalizedPair").path("lowUserId").asText()).isEqualTo(ALICE.toString());
        assertThat(first.path("normalizedPair").path("highUserId").asText()).isEqualTo(BOB.toString());
        assertThat(first.path("memberUserIds").get(0).asText()).isEqualTo(ALICE.toString());
        assertThat(first.path("memberUserIds").get(1).asText()).isEqualTo(BOB.toString());
        for (var replay : List.of(success(put(aliceToken, BOB), 200, "AddFriendResult"), success(put(bobToken, ALICE), 200, "AddFriendResult"))) {
            assertThat(replay.path("created").asBoolean()).isFalse();
            assertThat(((com.fasterxml.jackson.databind.node.ObjectNode)replay).put("created", true)).isEqualTo(first);
        }
        assertThat(db.count("friendships")).isEqualTo(1); assertThat(db.count("conversations")).isEqualTo(1);
        assertThat(db.count("conversation_members")).isEqualTo(2); assertThat(db.count("user_sync_events")).isEqualTo(4);
    }
    @Test void listIsSortedBilateralAndContainsOnlyPublicPeerFields() throws Exception {
        put(aliceToken, CHARLIE); var receipt = success(put(aliceToken, BOB), 201, "AddFriendResult");
        var response = send("GET", "/v1/friends", aliceToken, null); safe(response);
        var friends = success(response, 200, "FriendList").path("friends"); assertThat(friends.size()).isEqualTo(2);
        assertThat(friends.get(0).path("user").path("username").asText()).isEqualTo("bob");
        assertThat(friends.get(1).path("user").path("username").asText()).isEqualTo("charlie");
        for (var friend : friends) assertThat(friend.path("friendshipId")).isEqualTo(friend.path("directConversationId"));
        var reverse = success(send("GET", "/v1/friends", bobToken, null), 200, "FriendList").path("friends");
        assertThat(reverse.size()).isEqualTo(1); assertThat(reverse.get(0).path("user").path("userId").asText()).isEqualTo(ALICE.toString());
        assertThat(reverse.get(0).path("directConversationId")).isEqualTo(receipt.path("directConversationId"));
    }
    @Test void newRelationshipCanReuseAnExistingLegalDirect() throws Exception {
        UUID id = existingDirect(true);
        var receipt = success(put(bobToken, ALICE), 201, "AddFriendResult");
        assertThat(receipt.path("created").asBoolean()).isTrue(); assertThat(receipt.path("directConversationId").asText()).isEqualTo(id.toString());
        assertThat(db.count("conversations")).isEqualTo(1); assertThat(db.count("conversation_members")).isEqualTo(2);
    }
    @ParameterizedTest @ValueSource(strings = {"put-body", "put-query", "get-body", "get-query"})
    void bodyAndQueryCannotOverrideIdentityOrRequestPagination(String mode) throws Exception {
        boolean put = mode.startsWith("put"); String path = "/v1/friends" + (put ? "/" + BOB : "");
        String body = mode.endsWith("body") ? "{\"actorUserId\":\"" + CHARLIE + "\"}" : null;
        if (mode.endsWith("query")) path += "?actorUserId=" + CHARLIE + "&limit=1";
        error(send(put ? "PUT" : "GET", path, aliceToken, body), 400, "VALIDATION_FAILED"); db.noWrites();
    }
    @ParameterizedTest @ValueSource(strings = {"1-1-1-1-1", "not-a-uuid", "80000000-0000-0000-0000-000000000000extra"})
    void pathMustBeACompleteUuid(String target) throws Exception {
        error(send("PUT", "/v1/friends/" + target, aliceToken, null), 400, "VALIDATION_FAILED"); db.noWrites();
    }
    @ParameterizedTest @ValueSource(strings = {"missing", "wrong-scheme", "empty", "space", "duplicate", "comma"})
    void bearerHeaderIsRequiredAndUnambiguous(String mode) throws Exception {
        var request = request("PUT", "/v1/friends/" + BOB, null);
        switch (mode) {
            case "wrong-scheme" -> request.header("Authorization", "Basic x");
            case "empty" -> request.header("Authorization", "Bearer");
            case "space" -> request.header("Authorization", "Bearer a b");
            case "duplicate" -> request.header("Authorization", "Bearer " + aliceToken).header("Authorization", "Bearer " + bobToken);
            case "comma" -> request.header("Authorization", "Bearer " + aliceToken + ",Bearer " + bobToken);
            case "missing" -> { }
            default -> throw new AssertionError();
        }
        error(client.send(request.build(), HttpResponse.BodyHandlers.ofString()), 401, "AUTH_REQUIRED"); db.noWrites();
    }
    @ParameterizedTest @ValueSource(strings = {"invalid", "expired-token", "revoked", "expired-session", "epoch"})
    void actualAuthenticationRejectsBothReadsAndWrites(String mode) throws Exception {
        String token = aliceToken, code = "AUTH_SESSION_REVOKED";
        switch (mode) {
            case "invalid" -> { token = "invalid.jwt"; code = "AUTH_TOKEN_INVALID"; }
            case "expired-token" -> {
                UUID session = db.admin.queryForObject("SELECT session_id FROM sessions WHERE user_id=?", UUID.class, ALICE);
                long now = Instant.now().getEpochSecond(); token = db.token(ALICE, session, now - 1000, now - 1); code = "AUTH_TOKEN_EXPIRED";
            }
            case "revoked" -> db.admin.update("UPDATE sessions SET status='REVOKED' WHERE user_id=?", ALICE);
            case "expired-session" -> db.admin.update("UPDATE sessions SET expires_at=now()-interval '1 second' WHERE user_id=?", ALICE);
            case "epoch" -> { db.admin.update("UPDATE sessions SET session_epoch=2 WHERE user_id=?", ALICE); code = "AUTH_SESSION_EPOCH_STALE"; }
            default -> throw new AssertionError();
        }
        error(put(token, BOB), 401, code); error(send("GET", "/v1/friends", token, null), 401, code); db.noWrites();
    }
    @Test void selfAndUnknownTargetsAreExplicitRejections() throws Exception {
        error(put(aliceToken, ALICE), 422, "FRIEND_SELF_NOT_ALLOWED"); error(put(aliceToken, UUID.randomUUID()), 404, "USER_NOT_FOUND"); db.noWrites();
    }
    @Test void conflictingStoredMembersReturn409WithoutRepair() throws Exception {
        existingDirect(false); error(put(aliceToken, BOB), 409, "FRIENDSHIP_STATE_CONFLICT");
        assertThat(db.count("friendships")).isZero(); assertThat(db.count("conversation_members")).isZero(); assertThat(db.count("user_sync_events")).isZero();
    }
    @Test void databaseInsertFailureIs500AndRollsBackBeforeRetry() throws Exception {
        db.admin.execute("ALTER TABLE user_sync_events ADD CONSTRAINT http_injected_failure CHECK(event_type<>'conversation.changed')");
        try { var response = put(aliceToken, BOB); assertThat(response.statusCode()).isEqualTo(500); safe(response); db.noWrites(); }
        finally { db.admin.execute("ALTER TABLE user_sync_events DROP CONSTRAINT http_injected_failure"); }
        success(put(aliceToken, BOB), 201, "AddFriendResult"); assertThat(db.count("user_sync_events")).isEqualTo(4);
    }
    @Test void listStorageFailureIs500InsteadOfAFalseEmptySnapshot() throws Exception {
        put(aliceToken, BOB); db.admin.execute("ALTER TABLE friendships RENAME TO http_unavailable_friendships");
        try {
            var response = send("GET", "/v1/friends", aliceToken, null); assertThat(response.statusCode()).isEqualTo(500); safe(response);
            assertThat(JSON.readTree(response.body()).has("friends")).isFalse();
        } finally { db.admin.execute("ALTER TABLE http_unavailable_friendships RENAME TO friendships"); }
        assertThat(success(send("GET", "/v1/friends", aliceToken, null), 200, "FriendList").path("friends").size()).isEqualTo(1);
    }
    @Test void concurrentOppositeHttpRequestsCommitOnlyOneRelationship() throws Exception {
        var start = new CountDownLatch(1); List<HttpResponse<String>> responses = new ArrayList<>();
        try (var pool = Executors.newFixedThreadPool(8)) {
            List<Future<HttpResponse<String>>> futures = new ArrayList<>();
            for (int i = 0; i < 8; i++) { boolean reverse = i % 2 == 1; futures.add(pool.submit(() -> { start.await(); return put(reverse ? bobToken : aliceToken, reverse ? ALICE : BOB); })); }
            start.countDown(); for (var future : futures) responses.add(future.get(30, TimeUnit.SECONDS));
        }
        assertThat(responses.stream().filter(r -> r.statusCode() == 201).count()).isEqualTo(1);
        Set<String> ids = new HashSet<>();
        for (var response : responses) {
            var receipt = success(response, response.statusCode() == 201 ? 201 : 200, "AddFriendResult");
            assertThat(receipt.path("created").asBoolean()).isEqualTo(response.statusCode() == 201); ids.add(receipt.path("directConversationId").asText());
        }
        assertThat(ids).hasSize(1); assertThat(db.count("friendships")).isEqualTo(1); assertThat(db.count("conversations")).isEqualTo(1);
        assertThat(db.count("conversation_members")).isEqualTo(2); assertThat(db.count("user_sync_events")).isEqualTo(4);
    }
    static UUID existingDirect(boolean members) {
        UUID id = UUID.randomUUID(); db.admin.update("INSERT INTO conversations(conversation_id,kind,direct_user_low_id,direct_user_high_id,created_by) VALUES(?,'DIRECT',?,?,?)", id, ALICE, BOB, ALICE);
        if (members) db.admin.update("INSERT INTO conversation_members(conversation_id,user_id,role) VALUES(?,?,'OWNER'),(?,?,'MEMBER')", id, ALICE, id, BOB);
        return id;
    }
}
