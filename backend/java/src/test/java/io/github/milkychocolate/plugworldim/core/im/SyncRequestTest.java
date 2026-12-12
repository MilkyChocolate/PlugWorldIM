package io.github.milkychocolate.plugworldim.core.im;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class SyncRequestTest {
    private static final String ID = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa";
    private static int checks;
    private static Map<String, Object> user() {
        return new HashMap<>(Map.of("syncVersion", "1.0", "type", "sync.user.request", "requestId", ID, "cursor", "0", "limit", 100));
    }
    private static Map<String, Object> conversation() {
        var body = user(); body.remove("cursor"); body.put("type", "sync.conversation.request");
        body.put("conversationId", ID); body.put("afterSeq", 0); return body;
    }
    private static void check(boolean value) { if (!value) throw new AssertionError(); checks++; }
    private static void reject(Runnable action, int status) {
        try { action.run(); }
        catch (SyncRequest.InvalidRequest failure) {
            check(failure.status() == status && failure.code().equals(status == 426 ? "PROTOCOL_VERSION_UNSUPPORTED" : "VALIDATION_FAILED")); return;
        }
        throw new AssertionError("Invalid request accepted");
    }
    public static void main(String[] args) {
        check(SyncRequest.user(user()).cursor().equals("0"));
        check(SyncRequest.conversation(conversation()).afterSeq() == 0);
        for (Object limit : List.of(101, Long.MAX_VALUE, BigInteger.TEN.pow(200), new BigDecimal("1e100000"))) {
            var body = user(); body.put("limit", limit); check(SyncRequest.user(body).limit() == 100);
        }
        for (Object limit : List.of(1, new BigDecimal("1.000"), new BigDecimal("10e-1"))) {
            var body = user(); body.put("limit", limit); check(SyncRequest.user(body).limit() == 1);
        }
        for (Object limit : List.of(0, -1, "100", true, 1.0, new BigDecimal("1.5"))) {
            var body = user(); body.put("limit", limit); reject(() -> SyncRequest.user(body), 400);
        }
        for (Object after : List.of(BigInteger.TEN.pow(100), Long.MAX_VALUE)) {
            var body = conversation(); body.put("afterSeq", after); check(SyncRequest.conversation(body).afterSeq() == Long.MAX_VALUE);
        }
        for (Object after : List.of(-1, "0", new BigDecimal("0.5"), Double.NaN)) {
            var body = conversation(); body.put("afterSeq", after); reject(() -> SyncRequest.conversation(body), 400);
        }
        for (String field : user().keySet()) {
            var missing = user(); missing.remove(field); reject(() -> SyncRequest.user(missing), 400);
            var nil = user(); nil.put(field, null); reject(() -> SyncRequest.user(nil), 400);
        }
        for (String cursor : List.of("", "x".repeat(257))) {
            var body = user(); body.put("cursor", cursor); reject(() -> SyncRequest.user(body), 400);
        }
        var opaque = user(); opaque.put("cursor", "opaque-token"); check(SyncRequest.user(opaque).cursor().equals("opaque-token"));
        var version = user(); version.put("syncVersion", "2.0"); reject(() -> SyncRequest.user(version), 426);
        var extra = user(); extra.put("userId", ID); reject(() -> SyncRequest.user(extra), 400);
        var badId = conversation(); badId.put("conversationId", "1-1-1-1-1"); reject(() -> SyncRequest.conversation(badId), 400);
        reject(() -> SyncRequest.user(conversation()), 400);
        reject(() -> SyncRequest.user(null), 400);
        reject(() -> SyncRequest.user(List.of()), 400);
        System.out.println("SyncRequest checks passed: " + checks);
    }
}
