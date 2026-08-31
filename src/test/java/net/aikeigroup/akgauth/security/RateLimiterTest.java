package net.aikeigroup.akgauth.security;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Test logika RateLimiter (anti-bruteforce & captcha) — murni in-memory,
 * tanpa server Bukkit (nilai config memakai default inline).
 */
class RateLimiterTest {

    // RateLimiter memakai config lewat plugin; untuk test, kita bangun instance
    // dengan subclass yang menyuntikkan nilai default (tanpa plugin server).
    private static RateLimiter newLimiter() {
        return new RateLimiter(null) {
            @Override
            public int maxFailures() {
                return 5;
            }

            @Override
            public int lockoutMinutes() {
                return 10;
            }

            @Override
            public int attackThreshold() {
                return 3;
            }

            @Override
            public int attackWindowMinutes() {
                return 60;
            }

            @Override
            public int delayBaseSeconds() {
                return 1;
            }
        };
    }

    @Test
    void progressiveDelayAndLockout() {
        RateLimiter rl = newLimiter();
        UUID uuid = UUID.randomUUID();
        String ip = "1.2.3.4";

        // kegagalan 1..3 -> delay progresif
        rl.recordFailure(uuid, ip);
        assertTrue(rl.check(uuid, ip) > 0, "setelah gagal ke-1 harus ada delay");
        rl.recordFailure(uuid, ip);
        rl.recordFailure(uuid, ip);
        assertTrue(rl.check(uuid, ip) > 0, "setelah gagal ke-3 masih ada delay");

        // gagal ke-4: batas delay (1..3) sudah lewat -> 0
        rl.recordFailure(uuid, ip);
        assertEquals(0, rl.check(uuid, ip));

        // gagal ke-5 -> lockout
        rl.recordFailure(uuid, ip);
        assertEquals(-1, rl.check(uuid, ip));
    }

    @Test
    void captchaIssuedAndVerified() {
        RateLimiter rl = newLimiter();
        UUID uuid = UUID.randomUUID();
        String code = rl.issueCaptcha(uuid);
        assertNotNull(code);
        assertTrue(rl.hasPendingCaptcha(uuid));
        assertTrue(rl.verifyCaptcha(uuid, code));
        assertFalse(rl.hasPendingCaptcha(uuid));
    }

    @Test
    void captchaWrongAnswerRejected() {
        RateLimiter rl = newLimiter();
        UUID uuid = UUID.randomUUID();
        rl.issueCaptcha(uuid);
        assertFalse(rl.verifyCaptcha(uuid, "9999"));
        assertTrue(rl.hasPendingCaptcha(uuid));
    }

    @Test
    void underAttackAfterRepeatedLockouts() {
        RateLimiter rl = newLimiter();
        UUID uuid = UUID.randomUUID();
        String ip = "5.6.7.8";
        // 3x lockout dalam window
        for (int i = 0; i < 3; i++) {
            for (int j = 0; j < 5; j++) {
                rl.recordFailure(uuid, ip);
            }
        }
        assertTrue(rl.isUnderAttack(uuid));
    }
}
