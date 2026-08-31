package net.aikeigroup.akgauth.auth;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Test verifikasi hash legacy hasil migrasi (AuthMe $SHA$/$SHA256$, dll).
 * Memakai PasswordHasher dengan plugin null hanya jika method yang dipanggil
 * tidak menyentuh config — verify() dengan {legacy} tidak menyentuh config.
 */
class LegacyHashVerifyTest {

    private static String shaHex(String algo, String input) throws Exception {
        MessageDigest md = MessageDigest.getInstance(algo);
        StringBuilder sb = new StringBuilder();
        for (byte b : md.digest(input.getBytes(StandardCharsets.UTF_8))) {
            sb.append(String.format("%02x", b));
        }
        return sb.toString();
    }

    @Test
    void authMeSha1FormatVerifies() throws Exception {
        String salt = "sUp3rSalt";
        String expected = shaHex("SHA-1", salt + "hunter2");
        String stored = "{legacy}$SHA$" + salt + "$" + expected;
        assertTrue(new PasswordHasher(null).verify("hunter2", stored));
        assertFalse(new PasswordHasher(null).verify("wrongpass", stored));
    }

    @Test
    void authMeSha256FormatVerifies() throws Exception {
        String salt = "anotherSalt";
        String expected = shaHex("SHA-256", salt + "pass123");
        String stored = "{legacy}$SHA256$" + salt + "$" + expected;
        assertTrue(new PasswordHasher(null).verify("pass123", stored));
        assertFalse(new PasswordHasher(null).verify("nope", stored));
    }

    @Test
    void unknownLegacyFormatFailsSafely() {
        // Format yang tidak dikenal (mis. md5 polos) TIDAK diverifikasi —
        // aman: pemain wajib reset password, tidak ada bypass.
        assertFalse(new PasswordHasher(null).verify("anything", "{legacy}5f4dcc3b5aa765d61d8327deb882cf99"));
    }
}
