package io.github.milkychocolate.plugworldim.core.im;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.Objects;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** User-bound opaque cursor. Database existence and session checks remain mandatory. */
public final class SyncCursor {
    private final byte[] key;

    public SyncCursor(byte[] signingKey) {
        Objects.requireNonNull(signingKey, "signingKey");
        if (signingKey.length == 0) throw new IllegalArgumentException("Signing key must not be empty.");
        key = signingKey.clone();
    }

    public static final class InvalidCursor extends IllegalArgumentException {
        private InvalidCursor() { super("Sync cursor is invalid."); }
        public String code() { return "VALIDATION_FAILED"; }
    }

    public String encode(UUID user, long position) {
        Objects.requireNonNull(user, "user");
        if (position <= 0) throw new IllegalArgumentException("Cursor position must be positive.");
        byte[] bytes = ByteBuffer.allocate(Long.BYTES).putLong(position).array();
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            mac.update(("plugworldim-sync-user-cursor-v1\0" + user + "\0").getBytes(StandardCharsets.UTF_8));
            byte[] signed = ByteBuffer.allocate(40).put(bytes).put(mac.doFinal(bytes)).array();
            return Base64.getUrlEncoder().withoutPadding().encodeToString(signed);
        } catch (GeneralSecurityException failure) {
            throw new IllegalStateException("Cannot sign sync cursor.", failure);
        }
    }

    public long decode(UUID user, String value) {
        Objects.requireNonNull(user, "user");
        if ("0".equals(value)) return 0;
        if (value == null || value.length() != 54) throw new InvalidCursor();
        final byte[] bytes;
        try { bytes = Base64.getUrlDecoder().decode(value); }
        catch (IllegalArgumentException malformed) { throw new InvalidCursor(); }
        if (bytes.length != 40) throw new InvalidCursor();
        long position = ByteBuffer.wrap(bytes).getLong();
        // Compare canonical text as well as the signature: alternate Base64 pad bits are not accepted.
        if (position <= 0 || !MessageDigest.isEqual(value.getBytes(StandardCharsets.UTF_8),
                encode(user, position).getBytes(StandardCharsets.US_ASCII))) throw new InvalidCursor();
        return position;
    }
}
