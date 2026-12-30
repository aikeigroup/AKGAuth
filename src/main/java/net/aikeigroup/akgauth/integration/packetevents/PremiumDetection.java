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

    private static final long VERIFIED_CACHE_TTL_MS = 15_000L;

    private final AKGAuthPlugin plugin;
    private final HttpClient httpClient;
    // name -> (hasil, timestamp) — TTL memakai premium-detection.cache-minutes
    private final ConcurrentHashMap<String, CachedPremium> nameCache = new ConcurrentHashMap<>();
    // uuid -> (hasil verifikasi kriptografis, timestamp) — TTL singkat 15 detik & satu-kali pakai
    private final ConcurrentHashMap<UUID, CachedPremium> verifiedCache = new ConcurrentHashMap<>();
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
            com.github.retrooper.packetevents.PacketEventsAPI<?> api =
                    com.github.retrooper.packetevents.PacketEvents.getAPI();
            packetEventsActive = api != null && api.isInitialized();
            if (packetEventsActive) {
                plugin.getLogger().info("PacketEvents siap — mode deteksi premium kriptografis tersedia.");
            } else {
                plugin.getLogger().info("PacketEvents belum terinisialisasi — memakai mode non-packet.");
            }
        } catch (Throwable t) {
            packetEventsActive = false;
            plugin.getLogger().info("PacketEvents tidak terdeteksi (" + t.getMessage() + ") — memakai mode non-packet untuk deteksi premium.");
        }
    }

    /**
     * Daftarkan listener packet jika mode config adalah "packet" dan PacketEvents aktif.
     */
    public void registerPacketListener() {
        if (packetListenerRegistered) return;
        if (!getEffectiveMode().equals("packet")) {
            packetListenerRegistered = false;
            return;
        }
        try {
            loginListener = new PacketEventsLoginListener(plugin, this);
            com.github.retrooper.packetevents.PacketEvents.getAPI().getEventManager().registerListener(loginListener);
            packetListenerRegistered = true;
            plugin.getLogger().info("Mode premium 'packet' aktif — verifikasi kriptografis Mojang berjalan.");
        } catch (Throwable t) {
            packetListenerRegistered = false;
            plugin.getLogger().warning("Gagal mendaftarkan PacketEventsLoginListener: " + t.getMessage());
        }
    }

    public void reload() {
        nameCache.clear();
        verifiedCache.clear();
        if (getEffectiveMode().equals("packet") && !packetListenerRegistered) {
            registerPacketListener();
        } else if (!getEffectiveMode().equals("packet") && packetListenerRegistered && loginListener != null) {
            loginListener.shutdown();
            loginListener = null;
            packetListenerRegistered = false;
        }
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
        if (mode.equals("packet")) {
            if (packetEventsActive) {
                return "packet";
            }
            if (!packetModeWarned) {
                packetModeWarned = true;
                plugin.getLogger().warning("premium-detection.mode 'packet' memerlukan PacketEvents aktif. "
                        + "Fallback ke 'offline'.");
            }
            return "offline";
        }
        if (mode.equals("trust")) {
            return "trust";
        }
        return "offline";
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
        if (uuid != null) {
            verifiedCache.put(uuid, new CachedPremium(premium, System.currentTimeMillis()));
        }
    }

    public void invalidateVerified(UUID uuid) {
        if (uuid != null) {
            verifiedCache.remove(uuid);
        }
    }

    public Boolean getCachedResult(UUID uuid) {
        if (uuid == null) return null;
        CachedPremium cached = verifiedCache.get(uuid);
        if (cached == null) return null;
        if (!cached.isFresh(VERIFIED_CACHE_TTL_MS)) {
            verifiedCache.remove(uuid);
            return null;
        }
        return cached.premium();
    }

    /**
     * Konsumsi status verifikasi kriptografis satu-kali untuk UUID ini.
     * Menghapus entri agar tidak pernah diwariskan ke koneksi berikutnya,
     * dan menolak entri yang sudah kedaluwarsa (> 15 detik).
     */
    public boolean consumeVerifiedPremium(UUID uuid) {
        if (uuid == null) return false;
        CachedPremium cached = verifiedCache.remove(uuid);
        return cached != null && cached.premium() && cached.isFresh(VERIFIED_CACHE_TTL_MS);
    }
}
