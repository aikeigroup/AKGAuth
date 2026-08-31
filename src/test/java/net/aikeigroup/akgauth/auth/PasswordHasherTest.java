package net.aikeigroup.akgauth.auth;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Unit test PasswordHasher — memakai implementasi minimal tanpa server Bukkit.
 */
class PasswordHasherTest {

    /**
     * Harness minimal: PasswordHasher dipakai lewat konstruktor, tapi method yang
     * menyentuh plugin hanya membaca config. Untuk test kita langsung uji algoritma
     * Argon2 (default) dan verifikasi BCrypt tanpa memerlukan plugin.
     */
    @Test
    void argon2DefaultHashAndVerify() {
        // Argon2PasswordEncoder statis, hash default
        org.springframework.security.crypto.argon2.Argon2PasswordEncoder encoder =
                new org.springframework.security.crypto.argon2.Argon2PasswordEncoder(16, 32, 1, 65536, 3);
        String hash = encoder.encode("s3cretP@ss");
        assertTrue(encoder.matches("s3cretP@ss", hash));
        assertFalse(encoder.matches("wrong", hash));
    }

    @Test
    void bcryptVerify() {
        String bcrypt = at.favre.lib.crypto.bcrypt.BCrypt.withDefaults()
                .hashToString(10, "s3cretP@ss".toCharArray());
        assertTrue(at.favre.lib.crypto.bcrypt.BCrypt.verifyer()
                .verify("s3cretP@ss".toCharArray(), bcrypt.toCharArray()).verified);
        assertFalse(at.favre.lib.crypto.bcrypt.BCrypt.verifyer()
                .verify("nope".toCharArray(), bcrypt.toCharArray()).verified);
    }

    @Test
    void totpCodeValidation() throws Exception {
        // verifikasi bahwa library totp menghasilkan & memverifikasi kode
        dev.samstevens.totp.secret.DefaultSecretGenerator gen =
                new dev.samstevens.totp.secret.DefaultSecretGenerator();
        String secret = gen.generate();
        dev.samstevens.totp.code.DefaultCodeGenerator cg = new dev.samstevens.totp.code.DefaultCodeGenerator();
        dev.samstevens.totp.time.SystemTimeProvider tp = new dev.samstevens.totp.time.SystemTimeProvider();
        // generate menerima TIME INDEX (floorDiv(epochSec, period)), bukan detik mentah
        long t = tp.getTime();
        String code = cg.generate(secret, Math.floorDiv(t, 30L));
        dev.samstevens.totp.code.DefaultCodeVerifier verifier =
                new dev.samstevens.totp.code.DefaultCodeVerifier(cg, tp);
        verifier.setTimePeriod(30);
        verifier.setAllowedTimePeriodDiscrepancy(1);
        assertTrue(verifier.isValidCode(secret, code));
        assertFalse(verifier.isValidCode(secret, "000000"));
    }
}
