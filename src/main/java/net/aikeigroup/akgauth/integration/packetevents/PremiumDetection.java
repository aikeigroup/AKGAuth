package net.aikeigroup.akgauth.integration.packetevents;

import net.aikeigroup.akgauth.AKGAuthPlugin;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Deteksi status premium (akun Mojang asli vs offline):
 *
 * Mode "trust" (Trust-on-First-Use):
 *   Cek nama pemain ke Mojang API (api.mojang.com/users/profiles/minecraft/{name}).
 *   Jika nama terdaftar sebagai premium -> premium (tanpa jaminan kriptografis).
 *
 * Mode "packet" (verifikasi kriptografis penuh):
 *   Dilakukan oleh PacketEventsLoginListener (memalsukan ENCRYPTION_REQUEST
 *   dan verifikasi ke sessionserver.mojang.com) — lihat kelas tersebut.
 *   Kelas ini tetap menyediakan cache hasil verifikasi per UUID.
 */
public class PremiumDetection {

    private final AKGAuthPlugin plugin;
    private final HttpClient httpClient;
    // name -> (hasil, timestamp) — TTL memakai premium-detection.cache-minutes
    private final ConcurrentHashMap<String, CachedPremium> nameCache = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, Boolean> verifiedCache = new ConcurrentHashMap<>();
    private boolean packetEventsActive = false;
    private boolean packetListenerRegistered = false;
    private boolean packetModeWarned = false;
    private PacketEventsLoginListener loginListener;

    private record CachedPremium(boolean premium, long cachedAt) {
        boolean isFresh(long ttlMs) {
            return System.currentTimeMillis() - cachedAt <= ttlMs;
        }
    }

    public PremiumDetection(AKGAuthPlugin plugin) {
        this.plugin = plugin;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(plugin.getAkgauthConfig().getPremiumHttpTimeoutMs()))
                .build();
    }

    public void tryInit() {
        try {
            Class.forName("io.github.retrooper.packetevents.event.simple.PacketLoginReceiveEvent");
            Class.forName("io.github.retrooper.packetevents.util.netty.channel.ChannelHelper");
            packetEventsActive = true;
            plugin.getLogger().info("PacketEvents terdeteksi — mode deteksi premium kriptografis siap.");
        } catch (Throwable t) {
            packetEventsActive = false;
            plugin.getLogger().info("PacketEvents tidak terdeteksi — memakai mode Trust-on-First-Use untuk deteksi premium.");
        }
    }

    /**
     * Daftarkan listener packet.
     *
     * PENTING (keamanan): implementasi handshake ENCRYPTION_REQUEST saat ini BELUM
     * lengkap — membatalkan LOGIN_START tanpa melanjutkan alur login akan
     * menggantung koneksi client. Karena itu mode packet TIDAK didaftarkan sama
     * sekali; mode efektif selalu trust. Kelas PacketEventsLoginListener dibiarkan
     * ada untuk pengembangan, tapi tidak pernah diregistrasi di runtime.
     */
    public void registerPacketListener() {
        if (!packetEventsActive) {
            plugin.getLogger().info("PacketEvents terdeteksi, tapi mode packet dinonaktifkan: "
                    + "handshake premium kriptografis belum stabil dan bisa menggantung login. "
                    + "Gunakan mode trust (default).");
        }
        packetListenerRegistered = false;
    }

    public void reload() {
        nameCache.clear();
        verifiedCache.clear();
    }

    public void shutdown() {
        if (loginListener != null) loginListener.shutdown();
        nameCache.clear();
        verifiedCache.clear();
    }

    public boolean isPacketEventsActive() {
        return packetEventsActive;
    }

    public boolean isPacketListenerRegistered() {
        return packetListenerRegistered;
    }

    public String getEffectiveMode() {
        String mode = plugin.getAkgauthConfig().getPremiumMode();
        // Mode packet TIDAK PERNAH efektif (handshake belum stabil / menggantung login).
        // Mode trust (auto-detect via Mojang API saat join) TIDAK dipakai sebagai
        // dasar auto-login — bisa timeout/gagal dan berisiko. Default: offline
        // (semua pemain wajib login/register; premium hanya via /premium confirm).
        if (mode.equals("packet")) {
            if (!packetModeWarned) {
                packetModeWarned = true;
                plugin.getLogger().warning("premium-detection.mode 'packet' dinonaktifkan (handshake belum stabil). "
                        + "Memakai 'offline'.");
            }
            return "offline";
        }
        if (mode.equals("trust")) {
            // trust masih diizinkan untuk LABEL status premium, tapi TIDAK pernah
            // auto-login (lihat PlayerListener). Fail-closed: error -> bukan premium.
            return "trust";
        }
        return "offline"; // offline | apa pun yang tidak dikenal -> offline (aman)
    }

    /**
     * Cek apakah nama pemain terdaftar sebagai akun premium Mojang.
     * Hasil di-cache (cache-minutes).
     * Nama yang bukan username Java yang valid (mis. nama Bedrock ber-spasi /
     * prefix ".") langsung dianggap non-premium, tanpa HTTP request.
     */
    public boolean isPremiumName(String name) {
        if (name == null || name.isEmpty()) return false;
        // Username Java: 1-16 karakter, [A-Za-z0-9_]; Bedrock bisa ber-spasi/prefix "."
        if (!name.matches("[A-Za-z0-9_]{1,16}")) return false;
        long ttlMs = plugin.getAkgauthConfig().getPremiumCacheMinutes() * 60_000L;
        CachedPremium cached = nameCache.get(name.toLowerCase());
        if (cached != null && cached.isFresh(ttlMs)) return cached.premium();
        if (cached != null && !cached.isFresh(ttlMs)) {
            // cache basi -> hapus agar hasil baru bisa diambil
            nameCache.remove(name.toLowerCase());
        }

        try {
            String url = "https://api.mojang.com/users/profiles/minecraft/" + name;
            HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofMillis(plugin.getAkgauthConfig().getPremiumHttpTimeoutMs()))
                    .GET()
                    .build();
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            boolean premium = resp.statusCode() == 200 && resp.body() != null && resp.body().contains("id");
            nameCache.put(name.toLowerCase(), new CachedPremium(premium, System.currentTimeMillis()));
            return premium;
        } catch (IOException | InterruptedException e) {
            // Mojang API down/rate-limited -> pakai status terakhir diketahui (default tidak premium)
            plugin.getLogger().warning("Mojang API gagal diakses untuk " + name + ": " + e.getMessage());
            return false;
        }
    }

    public void cacheResult(UUID uuid, boolean premium) {
        verifiedCache.put(uuid, premium);
    }

    public Boolean getCachedResult(UUID uuid) {
        return verifiedCache.get(uuid);
    }
}
