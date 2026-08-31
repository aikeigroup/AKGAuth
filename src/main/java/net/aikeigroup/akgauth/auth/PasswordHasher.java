package net.aikeigroup.akgauth.auth;

import at.favre.lib.crypto.bcrypt.BCrypt;
import net.aikeigroup.akgauth.AKGAuthPlugin;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;

import java.util.regex.Pattern;

/**
 * Password hashing:
 * - Default: Argon2id pure-Java (Spring Security Crypto + BouncyCastle) — tanpa native library.
 * - Fallback: BCrypt (untuk migrasi data lama / server lama).
 * Mendukung verifikasi hash lama yang memakai format {bcrypt}.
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
            return ARGON2.matches(password, storedHash);
        } catch (Exception e) {
            return false;
        }
    }

    public boolean isBcryptHash(String storedHash) {
        return storedHash != null && (storedHash.startsWith("{bcrypt}") || storedHash.startsWith("$2a$")
                || storedHash.startsWith("$2b$") || storedHash.startsWith("$2y$"));
    }
}
