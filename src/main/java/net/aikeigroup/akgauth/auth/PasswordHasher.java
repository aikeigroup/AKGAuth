package net.aikeigroup.akgauth.auth;

import at.favre.lib.crypto.bcrypt.BCrypt;
import net.aikeigroup.akgauth.AKGAuthPlugin;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.regex.Pattern;

/**
 * Password hashing:
 * - Default: Argon2id pure-Java (Spring Security Crypto + BouncyCastle) — tanpa native library.
 * - Fallback: BCrypt (untuk migrasi data lama / server lama).
 * - Verifikasi hash lama hasil migrasi: {bcrypt} dan {legacy} (AuthMe $SHA$/$SHA256$).
 */
public class PasswordHasher {

    private static final Argon2PasswordEncoder ARGON2 = new Argon2PasswordEncoder(16, 32, 1, 65536, 3);
    private static final Pattern VALID_PASSWORD = Pattern.compile("^[\\x21-\\x7E]+$");

    private final AKGAuthPlugin plugin;

    public PasswordHasher(AKGAuthPlugin plugin) {
        this.plugin = plugin;
    }

    public boolean isValidFormat(String password) {
        if (password == null || password.isEmpty()) return false;
        int min = plugin.getAkgauthConfig().getPasswordMinLength();
        int max = plugin.getAkgauthConfig().getPasswordMaxLength();
        if (password.length() < min || password.length() > max) return false;
        return VALID_PASSWORD.matcher(password).matches();
    }

    public String hash(String password) {
        String algo = plugin.getAkgauthConfig().getPasswordHash();
        if (algo.equals("bcrypt")) {
            return "{bcrypt}" + BCrypt.withDefaults().hashToString(
                    plugin.getAkgauthConfig().getBcryptStrength(), password.toCharArray());
        }
        return ARGON2.encode(password);
    }

    public boolean verify(String password, String storedHash) {
        if (storedHash == null) return false;
        try {
            if (storedHash.startsWith("{bcrypt}")) {
                return BCrypt.verifyer().verify(password.toCharArray(), storedHash.substring(8).toCharArray()).verified;
            }
            if (storedHash.startsWith("$2a$") || storedHash.startsWith("$2b$") || storedHash.startsWith("$2y$")) {
                return BCrypt.verifyer().verify(password.toCharArray(), storedHash.toCharArray()).verified;
            }
            if (storedHash.startsWith("{legacy}")) {
                return verifyLegacy(password, storedHash.substring(8));
            }
            return ARGON2.matches(password, storedHash);
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * Verifikasi hash legacy dari plugin auth lama (hasil migrasi).
     * Mendukung format AuthMe yang umum: $SHA$salt$hash, $SHA256$salt$hash,
     * $MD5$salt$hash, dan salt$hash polos. Format lain (md5 polos, dll.)
     * tidak diverifikasi demi keamanan — pemain wajib reset password.
     */
    private boolean verifyLegacy(String password, String legacyHash) {
        try {
            String h = legacyHash.trim();

            // AuthMe: $ALGO$salt$hash  (hash = hex dari algo(salt+password))
            if (h.startsWith("$") && h.contains("$")) {
                String[] parts = h.split("\\$");
                if (parts.length >= 4) {
                    String algo = parts[1].toUpperCase();
                    String salt = parts[2];
                    String expected = parts[3];
                    String digest = switch (algo) {
                        case "SHA" -> shaHex("SHA-1", salt + password);
                        case "SHA256" -> shaHex("SHA-256", salt + password);
                        case "MD5" -> md5Hex(salt + password);
                        default -> null;
                    };
                    if (digest != null) {
                        return constantTimeEquals(digest, expected);
                    }
                }
            }

            // Format lama AuthMe: salt$hash
            int idx = h.indexOf('$');
            if (idx > 0) {
                String salt = h.substring(0, idx);
                String expected = h.substring(idx + 1);
                String digest = shaHex("SHA-256", salt + password);
                return constantTimeEquals(digest, expected);
            }
        } catch (Exception ignored) {
        }
        // Format legacy lain tidak bisa diverifikasi aman -> dianggap salah
        return false;
    }

    private String shaHex(String algo, String input) throws Exception {
        MessageDigest md = MessageDigest.getInstance(algo);
        byte[] bytes = md.digest(input.getBytes(StandardCharsets.UTF_8));
        StringBuilder sb = new StringBuilder();
        for (byte b : bytes) sb.append(String.format("%02x", b));
        return sb.toString();
    }

    private String md5Hex(String input) throws Exception {
        return shaHex("MD5", input);
    }

    private boolean constantTimeEquals(String a, String b) {
        if (a == null || b == null || a.length() != b.length()) return false;
        int result = 0;
        for (int i = 0; i < a.length(); i++) {
            result |= a.charAt(i) ^ b.charAt(i);
        }
        return result == 0;
    }

    public boolean isBcryptHash(String storedHash) {
        return storedHash != null && (storedHash.startsWith("{bcrypt}") || storedHash.startsWith("$2a$")
                || storedHash.startsWith("$2b$") || storedHash.startsWith("$2y$"));
    }
}
