package io.github.milkychocolate.plugworldim.core;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.milkychocolate.plugworldim.auth.ApiFailure;
import io.github.milkychocolate.plugworldim.auth.AuthService;
import io.github.milkychocolate.plugworldim.core.im.Messages;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.time.Instant;
import java.util.*;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.bind.annotation.*;

/** Internal Core endpoint. Gateway never exposes this path through the HTTP proxy. */
@RestController
public final class MessageHttp {
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(MessageHttp.class);
    public record Receipt(UUID requestId, UUID conversationId, UUID messageId, long seq, Instant createdAt) {}
    @FunctionalInterface
    public interface Sender {
        /** Recheck identity and membership inside the transaction. Return only after commit. */
        Receipt send(String token, Messages.SendRequest request);
    }

    private static final ObjectMapper JSON = new ObjectMapper()
            .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    private final AuthService auth;
    private final ObjectProvider<Sender> senders;

    public MessageHttp(AuthService auth, ObjectProvider<Sender> senders) {
        this.auth = auth;
        this.senders = senders;
    }

    @PostMapping(value = "/internal/messages/send", consumes = "application/json")
    public ResponseEntity<?> send(HttpServletRequest request) throws IOException {
        var headers = Collections.list(request.getHeaders("Authorization"));
        if (headers.size() != 1 || !headers.getFirst().startsWith("Bearer ") || headers.getFirst().length() == 7)
            return rejection(401, "AUTH_REQUIRED");
        String token = headers.getFirst().substring(7);
        if (request.getQueryString() != null) return rejection(400, "VALIDATION_FAILED");
        byte[] raw = request.getInputStream().readNBytes(65537);
        if (raw.length > 65536) return rejection(400, "VALIDATION_FAILED");
        try {
            auth.authenticate(token);
            var input = Messages.validate(JSON.readValue(raw, Object.class));
            var sender = senders.getIfAvailable();
            if (sender == null || TransactionSynchronizationManager.isActualTransactionActive())
                return ResponseEntity.status(503).build();
            var receipt = sender.send(token, input);
            if (!input.requestId().equals(receipt.requestId()) || !input.conversationId().equals(receipt.conversationId())
                    || receipt.seq() < 1 || receipt.messageId() == null || receipt.createdAt() == null)
                throw new IllegalStateException("Inconsistent message receipt");
            return ResponseEntity.ok().header("Cache-Control", "no-store").body(Map.of(
                    "requestId", receipt.requestId(), "conversationId", receipt.conversationId(),
                    "messageId", receipt.messageId(), "seq", receipt.seq(), "createdAt", receipt.createdAt().toString()));
        } catch (ApiFailure failure) {
            return rejection(failure.status, failure.code);
        } catch (JsonProcessingException | Messages.InvalidMessage invalid) {
            return rejection(400, "VALIDATION_FAILED");
        } catch (RuntimeException failure) {
            LOG.error("Message dispatch failed ({})", failure.getClass().getSimpleName());
            return ResponseEntity.internalServerError().build();
        }
    }

    private static ResponseEntity<?> rejection(int status, String code) {
        return ResponseEntity.status(status).header("Cache-Control", "no-store").body(Map.of("code", code));
    }
}
