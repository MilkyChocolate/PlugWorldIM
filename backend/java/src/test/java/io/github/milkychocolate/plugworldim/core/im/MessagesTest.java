package io.github.milkychocolate.plugworldim.core.im;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class MessagesTest {
    private static final String REQUEST = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa";
    private static final String CONVERSATION = "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb";
    private static int checks;
    private static Map<String, Object> frame(Object content) {
        return new HashMap<>(Map.of("protocolVersion", "1.0", "type", "message.send", "requestId", REQUEST,
            "payload", Map.of("conversationId", CONVERSATION, "content", content)));
    }
    private static Map<String, Object> text(String text) { return frame(Map.of("kind", "TEXT", "text", text)); }
    private static void reject(Object input) {
        try { Messages.validate(input); }
        catch (Messages.InvalidMessage expected) {
            if (!"VALIDATION_FAILED".equals(expected.code()) || !"Message request is invalid.".equals(expected.getMessage()))
                throw new AssertionError("Unexpected error contract");
            checks++; return;
        }
        throw new AssertionError("Invalid message accepted");
    }
    private static void accept(String text) {
        var result = Messages.validate(text(text));
        if (!result.requestId().equals(UUID.fromString(REQUEST))
                || !result.conversationId().equals(UUID.fromString(CONVERSATION)) || !result.text().equals(text))
            throw new AssertionError("Request changed");
        checks++;
    }
    public static void main(String[] args) {
        accept("hello"); accept("  "); accept("中文\n"); accept("x".repeat(4096));
        accept("\ud83d\ude00".repeat(4096));
        reject(text("")); reject(text("x".repeat(4097))); reject(text("\ud83d\ude00".repeat(4097)));
        reject(null); reject(List.of()); reject(frame(List.of()));
        reject(frame(Map.of("kind", "IMAGE", "text", "x")));
        reject(frame(Map.of("kind", "TEXT", "text", 1)));
        reject(frame(Map.of("kind", "TEXT", "text", "x", "extra", true)));
        for (String key : List.of("protocolVersion", "type", "requestId", "payload")) {
            var missing = text("x"); missing.remove(key); reject(missing);
            var nil = text("x"); nil.put(key, null); reject(nil);
        }
        for (String id : List.of("1-1-1-1-1", "bad", "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaag")) {
            var input = text("x"); input.put("requestId", id); reject(input);
        }
        var extra = text("x"); extra.put("senderId", REQUEST); reject(extra);
        var version = text("x"); version.put("protocolVersion", "2.0"); reject(version);
        var type = text("x"); type.put("type", "message.ack"); reject(type);
        var badConversation = text("x"); badConversation.put("payload", Map.of("conversationId", "bad", "content", Map.of("kind", "TEXT", "text", "x"))); reject(badConversation);
        System.out.println("Messages checks passed: " + checks);
    }
}
