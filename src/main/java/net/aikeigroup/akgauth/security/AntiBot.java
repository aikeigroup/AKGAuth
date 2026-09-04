package net.aikeigroup.akgauth.security;

import net.aikeigroup.akgauth.AKGAuthPlugin;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Anti-bot / anti join-spam:
 * - deteksi lonjakan join baru dalam jendela detik -> AntiBot mode sementara
 * - batas akun baru per IP
 * - nama mencurigakan (pola acak) ditolak lebih awal
 */
public class AntiBot {

    private final AKGAuthPlugin plugin;
    private final Deque<Long> joinTimes = new ArrayDeque<>();
    private volatile boolean antiBotMode = false;
    private long antiBotUntil = 0;
    private final Map<String, Integer> registrationsPerIp = new ConcurrentHashMap<>();
    private final Map<String, Long> ipLastSeen = new ConcurrentHashMap<>();

    public AntiBot(AKGAuthPlugin plugin) {
        this.plugin = plugin;
    }

    public void onJoin() {
        if (!plugin.getAkgauthConfig().isAntiBotEnabled()) return;
        long now = System.currentTimeMillis();
        synchronized (joinTimes) {
            joinTimes.addLast(now);
            while (!joinTimes.isEmpty() && now - joinTimes.peekFirst() > 60_000L) {
                joinTimes.removeFirst();
            }
            long windowMs = plugin.getAkgauthConfig().getAntiBotWindowSeconds() * 1000L;
            int count = 0;
            for (long t : joinTimes) {
                if (now - t <= windowMs) count++;
            }
            int max = plugin.getAkgauthConfig().getAntiBotMaxJoins();
            if (count >= max) {
                antiBotMode = true;
                antiBotUntil = now + plugin.getAkgauthConfig().getAntiBotCooldownSeconds() * 1000L;
            }
        }
    }

    public boolean isAntiBotActive() {
        if (!plugin.getAkgauthConfig().isAntiBotEnabled()) return false;
        if (antiBotMode && System.currentTimeMillis() > antiBotUntil) {
            antiBotMode = false;
        }
        return antiBotMode;
    }

    public boolean isSuspiciousName(String name) {
        // Nama Bedrock ber-prefix "." (contoh ".Steve") TIDAK dianggap mencurigakan (PRD 5.2)
        if (name.startsWith(".")) return false;
        // Nama dengan banyak angka acak / kombinasi aneh
        if (name.length() >= 16) return true;
        int digits = 0;
        for (char c : name.toCharArray()) {
            if (Character.isDigit(c)) digits++;
        }
        if (digits >= 6) return true;
        // pola karakter tidak wajar: banyak huruf besar di tengah
        int upper = 0;
        for (char c : name.toCharArray()) {
            if (Character.isUpperCase(c)) upper++;
        }
        return upper > 4 && upper > name.length() / 2;
    }

    /**
     * Catat registrasi baru per IP; return false jika melebihi batas (dan IP tidak di-whitelist).
     * Berlaku SELALU (bukan hanya saat anti-bot mode) — PRD 13.3: limit akun per IP
     * adalah mitigasi pembuatan akun massal dari satu IP.
     */
    public boolean tryRegisterAccount(String ip) {
        if (ip == null || ip.equals("unknown")) return true; // jangan blokir tanpa IP valid
        if (plugin.getAkgauthConfig().getIpWhitelist().contains(ip)) return true;
        int max = plugin.getAkgauthConfig().getMaxAccountsPerIp();
        if (max <= 0) return true; // 0/negatif = tanpa batas

        // Cek database histori IP (persisten lintas restart server)
        if (plugin.getAuthManager() != null && plugin.getAuthManager().getIpHistoryDAO() != null) {
            try {
                int dbCount = plugin.getAuthManager().getIpHistoryDAO().countAccountsByIp(ip);
                if (dbCount >= max) {
                    return false;
                }
            } catch (Throwable ignored) {
                // fallback ke in-memory jika DB belum siap
            }
        }

        // compute atomik: cegah race antar-thread (mis. dua register
        // dari IP sama via proxy/Geyser) yang bisa melebihi batas.
        Integer[] count = {null};
        registrationsPerIp.compute(ip, (k, v) -> {
            int cur = (v == null ? 0 : v);
            if (cur >= max) {
                count[0] = cur; // sudah penuh -> tolak
                return v;       // jangan tambah
            }
            count[0] = cur + 1;
            ipLastSeen.put(ip, System.currentTimeMillis());
            return cur + 1;
        });
        return count[0] != null && count[0] <= max;
    }

    public void cleanup() {
        long now = System.currentTimeMillis();
        ipLastSeen.entrySet().removeIf(e -> now - e.getValue() > 24 * 60 * 60_000L);
        // Bersihkan counter registrasi per IP yang sudah lama tidak aktif,
        // supaya IP tidak terkunci permanen setelah mencapai max-accounts-per-ip.
        registrationsPerIp.keySet().removeIf(ip -> {
            Long last = ipLastSeen.get(ip);
            return last == null || now - last > 24 * 60 * 60_000L;
        });
    }

    public boolean isWhitelisted(String ip) {
        return plugin.getAkgauthConfig().getIpWhitelist().contains(ip);
    }

    @SuppressWarnings("unused")
    private UUID ignored;
}
