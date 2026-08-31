package net.aikeigroup.akgauth.security;

import net.aikeigroup.akgauth.AKGAuthPlugin;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Rate limiting & anti-bruteforce:
 * - batas percobaan gagal per akun+IP
 * - delay progresif (1s, 3s, 8s...)
 * - lockout sementara (akun+IP)
 * - deteksi "under attack" jika lockout berulang dalam jendela waktu
 */
public class RateLimiter {

    private final AKGAuthPlugin plugin;

    private record Attempt(int failures, long lastAttemptAt, long lockedUntil) {
        Attempt withFailure(long now) {
            return new Attempt(failures + 1, now, lockedUntil);
        }
        Attempt withLockout(long until) {
            return new Attempt(failures, lastAttemptAt, until);
        }
        Attempt reset() {
            return new Attempt(0, lastAttemptAt, 0);
        }
    }

    private final Map<String, Attempt> attempts = new ConcurrentHashMap<>();
    private final Map<UUID, long[]> lockoutHistory = new ConcurrentHashMap<>(); // uuid -> timestamps lockout
    private final Map<UUID, String> pendingCaptcha = new ConcurrentHashMap<>(); // uuid -> expected answer
    private final Map<UUID, Long> captchaIssuedAt = new ConcurrentHashMap<>();  // uuid -> waktu captcha diterbitkan
    private final Map<UUID, Long> accountLockUntil = new ConcurrentHashMap<>(); // uuid -> akun di-lock semua IP

    public RateLimiter(AKGAuthPlugin plugin) {
        this.plugin = plugin;
    }

    // --- Config hooks (bisa di-override utk unit test) ---
    protected int maxFailures() {
        return plugin.getAkgauthConfig().getRateLimitMaxFailures();
    }

    protected int delayBaseSeconds() {
        return plugin.getAkgauthConfig().getRateLimitDelayBaseSeconds();
    }

    protected int lockoutMinutes() {
        return plugin.getAkgauthConfig().getRateLimitLockoutMinutes();
    }

    protected int attackThreshold() {
        return plugin.getAkgauthConfig().getAttackThreshold();
    }

    protected int attackWindowMinutes() {
        return plugin.getAkgauthConfig().getAttackWindowMinutes();
    }

    private String key(UUID uuid, String ip) {
        return uuid + "|" + ip;
    }

    /**
     * @return 0 jika boleh lanjut; >0 = detik delay yang harus ditunggu; -1 = lockout aktif (menit di message).
     */
    public long check(UUID uuid, String ip) {
        long now = System.currentTimeMillis();
        // Lockout akun-wide (anti brute-force rotate-IP): berlaku utk SEMUA IP
        Long accountLocked = accountLockUntil.get(uuid);
        if (accountLocked != null && accountLocked > now) {
            return -1;
        }
        Attempt a = attempts.get(key(uuid, ip));
        if (a == null) return 0;
        if (a.lockedUntil() > now) {
            return -1; // lockout
        }
        // delay progresif setelah kegagalan 1..3
        int f = a.failures();
        if (f >= 1 && f <= 3) {
            long base = delayBaseSeconds() * 1000L;
            long delay = base * (long) Math.pow(3, f - 1); // 1s, 3s, 9s
            long elapsed = now - a.lastAttemptAt();
            if (elapsed < delay) {
                return (delay - elapsed) / 1000 + 1;
            }
        }
        return 0;
    }

    public void recordFailure(UUID uuid, String ip) {
        String k = key(uuid, ip);
        long now = System.currentTimeMillis();
        Attempt a = attempts.computeIfAbsent(k, x -> new Attempt(0, now, 0));
        int max = maxFailures();
        int newFailures = a.failures() + 1;
        if (newFailures >= max) {
            long lockoutMs = lockoutMinutes() * 60_000L;
            attempts.put(k, new Attempt(0, now, now + lockoutMs));
            recordLockout(uuid, now);
            // Anti brute-force rotate-IP: jika kegagalan datang dari banyak IP
            // berbeda untuk akun sama, kunci SELURUH akun (semua IP) sebentar.
            int distinctIps = (int) attempts.keySet().stream()
                    .filter(entry -> entry.startsWith(uuid + "|"))
                    .count();
            if (distinctIps >= max) {
                accountLockUntil.put(uuid, now + lockoutMs);
                // Batasi jejak: hapus entry per-IP lama untuk akun ini agar tidak
                // membengkak tanpa batas saat attacker rotate IP terus-menerus.
                int limit = max * 4;
                if (distinctIps > limit) {
                    attempts.keySet().removeIf(entry -> entry.startsWith(uuid + "|")
                            && !entry.equals(k));
                }
            }
        } else {
            attempts.put(k, new Attempt(newFailures, now, 0));
        }
    }

    public void recordSuccess(UUID uuid, String ip) {
        attempts.remove(key(uuid, ip));
        accountLockUntil.remove(uuid);
    }

    private void recordLockout(UUID uuid, long now) {
        lockoutHistory.computeIfAbsent(uuid, x -> new long[0]);
        long[] arr = lockoutHistory.computeIfPresent(uuid, (k, v) -> {
            long[] n = new long[v.length + 1];
            System.arraycopy(v, 0, n, 0, v.length);
            n[v.length] = now;
            return n;
        });
        // pertahankan hanya window menit terakhir
        long windowMs = attackWindowMinutes() * 60_000L;
        int keep = 0;
        for (long t : arr) {
            if (now - t <= windowMs) keep++;
        }
        long[] trimmed = new long[keep];
        int idx = 0;
        for (long t : arr) {
            if (now - t <= windowMs) trimmed[idx++] = t;
        }
        lockoutHistory.put(uuid, trimmed);
    }

    /**
     * true jika akun "under attack" (lockout >= threshold dalam window).
     */
    public boolean isUnderAttack(UUID uuid) {
        long[] arr = lockoutHistory.getOrDefault(uuid, new long[0]);
        return arr.length >= attackThreshold();
    }

    public long getLockedMinutesRemaining(UUID uuid, String ip) {
        Attempt a = attempts.get(key(uuid, ip));
        if (a == null) return 0;
        long remain = a.lockedUntil() - System.currentTimeMillis();
        return remain > 0 ? Math.max(1, remain / 60_000 + 1) : 0;
    }

    // ---------- Tantangan pasca-lockout (PRD 13.2) ----------

    /**
     * Hasilkan tantangan angka acak (mis. "7241") yang harus diketik pemain
     * sebelum boleh mencoba login lagi setelah lockout.
     */
    public String issueCaptcha(UUID uuid) {
        String code = String.valueOf(1000 + (int) (Math.random() * 9000));
        pendingCaptcha.put(uuid, code);
        captchaIssuedAt.put(uuid, System.currentTimeMillis());
        return code;
    }

    /**
     * Verifikasi jawaban tantangan; jika benar, hapus lockout untuk semua IP akun ini
     * (termasuk lock akun-wide) dan buang captcha.
     */
    public boolean verifyCaptcha(UUID uuid, String answer) {
        String expected = pendingCaptcha.get(uuid);
        if (expected == null) return false;
        if (expected.equals(answer.trim())) {
            pendingCaptcha.remove(uuid);
            captchaIssuedAt.remove(uuid);
            // reset semua lockout akun ini (per-IP + akun-wide)
            attempts.entrySet().removeIf(e -> e.getKey().startsWith(uuid + "|"));
            accountLockUntil.remove(uuid);
            return true;
        }
        return false;
    }

    public boolean hasPendingCaptcha(UUID uuid) {
        return pendingCaptcha.containsKey(uuid);
    }

    public String getPendingCaptcha(UUID uuid) {
        return pendingCaptcha.get(uuid);
    }

    // cleanup rutin
    public void cleanup() {
        long now = System.currentTimeMillis();
        attempts.entrySet().removeIf(e -> {
            Attempt a = e.getValue();
            return now - a.lastAttemptAt() > 60 * 60_000L && a.lockedUntil() < now;
        });
        // bersihkan lock akun-wide yang sudah kedaluwarsa
        accountLockUntil.entrySet().removeIf(e -> e.getValue() < now);
        // bersihkan captcha yang sudah kedaluwarsa (lebih dari 30 menit)
        pendingCaptcha.entrySet().removeIf(e -> {
            Long issued = captchaIssuedAt.get(e.getKey());
            return issued == null || now - issued > 30 * 60_000L;
        });
    }

    public String nowIso() {
        return Instant.now().toString();
    }
}
