package io.github.milkychocolate.plugworldim.core.im;

import java.util.Arrays;
import java.util.Base64;
import java.util.UUID;

public final class SyncCursorTest {
    private static final UUID USER = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa");
    private static final UUID OTHER = UUID.fromString("bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb");
    private static final String VECTOR = "AAAAAAAAACpy-evnsec73i1xW7kFc0Z0HgaO4Vo96T1aJFYKy9rtow";
    private static int checks;
    private static void check(boolean value) { if (!value) throw new AssertionError(); checks++; }
    private static void reject(SyncCursor cursor, UUID user, String value) {
        try { cursor.decode(user, value); }
        catch (SyncCursor.InvalidCursor expected) {
            check("VALIDATION_FAILED".equals(expected.code())); return;
        }
        throw new AssertionError("Invalid cursor accepted");
    }
    public static void main(String[] args) {
        byte[] key = new byte[32]; for (int i = 0; i < key.length; i++) key[i] = (byte) i;
        SyncCursor cursor = new SyncCursor(key);
        // Fixed vector independently calculated with Python hmac/hashlib.
        check(cursor.encode(USER, 42).equals(VECTOR));
        check(cursor.decode(USER, VECTOR) == 42);
        check(cursor.decode(USER, "0") == 0);
        for (long position : new long[]{1, 100, Integer.MAX_VALUE, Long.MAX_VALUE})
            check(cursor.decode(USER, cursor.encode(USER, position)) == position);
        Arrays.fill(key, (byte) 7);
        check(cursor.encode(USER, 42).equals(VECTOR));
        reject(new SyncCursor(key), USER, VECTOR);
        reject(cursor, OTHER, VECTOR);
        reject(cursor, USER, null); reject(cursor, USER, ""); reject(cursor, USER, "42");
        reject(cursor, USER, VECTOR + "=="); reject(cursor, USER, "!".repeat(54));
        reject(cursor, USER, VECTOR.substring(0, 53) + "x"); // Same decoded bytes, noncanonical trailing bits.
        byte[] bytes = Base64.getUrlDecoder().decode(VECTOR);
        for (int i = 0; i < bytes.length; i++) {
            byte[] changed = bytes.clone(); changed[i] ^= 1;
            reject(cursor, USER, Base64.getUrlEncoder().withoutPadding().encodeToString(changed));
        }
        for (long position : new long[]{0, -1}) {
            try { cursor.encode(USER, position); throw new AssertionError("Nonpositive position accepted"); }
            catch (IllegalArgumentException expected) { checks++; }
        }
        try { new SyncCursor(new byte[0]); throw new AssertionError("Empty key accepted"); }
        catch (IllegalArgumentException expected) { checks++; }
        System.out.println("SyncCursor checks passed: " + checks);
    }
}
