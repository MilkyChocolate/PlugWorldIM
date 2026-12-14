package io.github.milkychocolate.plugworldim.core.im;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.milkychocolate.plugworldim.auth.ApiFailure;
import io.github.milkychocolate.plugworldim.auth.AuthService;
import jakarta.servlet.http.HttpServletRequest;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/** Core transport boundary. Queries must recheck the session and authorization in their transaction. */
@RestController
public final class SyncHttp {
    public interface Queries {
        UserPage user(String token, SyncRequest.User request, long position);
        ConversationPage conversation(String token, SyncRequest.Conversation request);
    }
    public record UserPage(List<?> events, String nextCursor, boolean hasMore) {}
    public record ConversationPage(List<?> messages, boolean hasMore) {}

    private static final ObjectMapper JSON = new ObjectMapper()
            .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(SyncHttp.class);
    private final AuthService auth;
    private final SyncCursor cursors;
    private final ObjectProvider<Queries> queries;

    public SyncHttp(AuthService auth, SyncCursor cursors, ObjectProvider<Queries> queries) {
        this.auth = auth;
        this.cursors = cursors;
        this.queries = queries;
    }

    @PostMapping("/v1/sync/user")
    public ResponseEntity<?> user(HttpServletRequest request) {
        return handle(request, true);
    }

    @PostMapping("/v1/sync/conversation")
    public ResponseEntity<?> conversation(HttpServletRequest request) {
        return handle(request, false);
    }

    private ResponseEntity<?> handle(HttpServletRequest request, boolean userPage) {
        UUID id = UUID.randomUUID();
        try {
            Object body = decode(request);
            if (body instanceof Map<?, ?> map && map.get("requestId") instanceof String value
                    && value.matches("[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}")) {
                id = UUID.fromString(value);
            }
            if (request.getQueryString() != null) throw invalid();
            var headers = Collections.list(request.getHeaders("Authorization"));
            if (headers.size() != 1 || !headers.getFirst().startsWith("Bearer ") || headers.getFirst().length() == 7)
                throw new ApiFailure(401, "AUTH_REQUIRED", "Authentication is required.");
            String token = headers.getFirst().substring(7);
            var claims = auth.authenticate(token);
            if (userPage) {
                var input = SyncRequest.user(body);
                long position = cursors.decode(UUID.fromString(claims.userId()), input.cursor());
                var page = service().user(token, input, position);
                return response(200, Map.of("syncVersion", "1.0", "type", "sync.user.page",
                        "requestId", id, "events", page.events(), "nextCursor", page.nextCursor(),
                        "hasMore", page.hasMore()));
            }
            var input = SyncRequest.conversation(body);
            var page = service().conversation(token, input);
            return response(200, Map.of("syncVersion", "1.0", "type", "sync.conversation.page",
                    "requestId", id, "conversationId", input.conversationId(), "messages", page.messages(),
                    "hasMore", page.hasMore()));
        } catch (SyncRequest.InvalidRequest error) {
            return error(id, error.status(), error.code(), error.getMessage());
        } catch (SyncCursor.InvalidCursor error) {
            return error(id, 400, error.code(), error.getMessage());
        } catch (ApiFailure error) {
            return error(id, error.status, error.code, error.publicMessage);
        } catch (IOException | RuntimeException failure) {
            LOG.error("Sync request {} failed ({})", id, failure.getClass().getSimpleName());
            return response(500, Map.of("requestId", id));
        }
    }

    private Queries service() {
        var handler = queries.getIfAvailable();
        if (handler == null) throw new ApiFailure(503, "SERVICE_UNAVAILABLE", "Sync queries are unavailable.");
        return handler;
    }

    private static Object decode(HttpServletRequest request) throws IOException {
        var types = Collections.list(request.getHeaders("Content-Type"));
        if (types.size() != 1 || !"application/json".equalsIgnoreCase(types.getFirst().split(";", 2)[0].strip()))
            throw invalid();
        byte[] raw = request.getInputStream().readNBytes(65537);
        if (raw.length > 65536) throw invalid();
        try {
            var bytes = new SyncInput(new ByteArrayInputStream(raw)).normalized();
            var text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes));
            return JSON.readValue(text.toString(), Object.class);
        } catch (JsonProcessingException | CharacterCodingException | SyncInput.InvalidSyncInput malformed) {
            throw invalid();
        }
    }

    private static ApiFailure invalid() {
        return new ApiFailure(400, "VALIDATION_FAILED", "Invalid sync request.");
    }

    private static ResponseEntity<?> error(UUID id, int status, String code, String message) {
        return response(status, Map.of("requestId", id, "error", Map.of("code", code, "message", message)));
    }

    private static ResponseEntity<?> response(int status, Object body) {
        return ResponseEntity.status(status).header("Cache-Control", "no-store").body(body);
    }
}
