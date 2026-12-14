package io.github.milkychocolate.plugworldim.core.im;

import io.github.milkychocolate.plugworldim.auth.ApiFailure;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.*;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/** HTTP adapter; the Core and Gateway owners register the production entry points. */
@RestController
public final class SocialHttp {
    private final Social social;

    public SocialHttp(Social social) { this.social = Objects.requireNonNull(social); }

    @GetMapping("/v1/friends")
    public ResponseEntity<?> list(HttpServletRequest request) throws IOException {
        String token = bearer(request);
        noInput(request);
        var friends = social.list(token).stream().map(friend -> Map.of(
                "user", Map.of("userId", friend.userId(), "username", friend.username(),
                        "displayName", friend.displayName()),
                "friendshipId", friend.directConversationId(),
                "directConversationId", friend.directConversationId())).toList();
        return ResponseEntity.ok().header("Cache-Control", "no-store").body(Map.of("friends", friends));
    }

    @PutMapping("/v1/friends/{friendUserId}")
    public ResponseEntity<?> add(@PathVariable String friendUserId, HttpServletRequest request) throws IOException {
        String token = bearer(request);
        noInput(request);
        UUID target;
        try {
            target = UUID.fromString(friendUserId);
            if (!target.toString().equalsIgnoreCase(friendUserId)) throw invalid();
        } catch (IllegalArgumentException malformed) { throw invalid(); }
        var result = social.add(token, target);
        return ResponseEntity.status(result.created() ? 201 : 200).header("Cache-Control", "no-store").body(Map.of(
                "friendshipId", result.directConversationId(),
                "directConversationId", result.directConversationId(),
                "normalizedPair", Map.of("lowUserId", result.lowUserId(), "highUserId", result.highUserId()),
                "memberUserIds", List.of(result.lowUserId(), result.highUserId()),
                "created", result.created()));
    }

    @ExceptionHandler(ApiFailure.class)
    public ResponseEntity<?> rejection(ApiFailure failure) {
        return ResponseEntity.status(failure.status).header("Cache-Control", "no-store").body(Map.of(
                "error", Map.of("code", failure.code, "message", failure.publicMessage),
                "requestId", UUID.randomUUID().toString()));
    }

    // Unexpected exceptions propagate as HTTP 500, never as an empty list or a successful write.
    private static void noInput(HttpServletRequest request) throws IOException {
        if (request.getQueryString() != null || request.getInputStream().read() != -1) throw invalid();
    }

    private static String bearer(HttpServletRequest request) {
        var values = Collections.list(request.getHeaders("Authorization"));
        if (values.size() != 1 || !values.getFirst().startsWith("Bearer ")) throw required();
        String token = values.getFirst().substring(7);
        if (token.isEmpty() || token.chars().anyMatch(c -> Character.isWhitespace(c) || c == ',')) throw required();
        return token;
    }
    private static ApiFailure invalid() { return new ApiFailure(400, "VALIDATION_FAILED", "Request fields are invalid."); }
    private static ApiFailure required() { return new ApiFailure(401, "AUTH_REQUIRED", "Authentication is required."); }
}
