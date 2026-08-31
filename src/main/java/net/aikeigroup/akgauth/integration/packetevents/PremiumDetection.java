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
    private final ConcurrentHashMap<String, Boolean> nameCache = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, Boolean> verifiedCache = new ConcurrentHashMap<>();
    private boolean packetEventsActive = false;
    private boolean packetListenerRegistered = false;
    private PacketEventsLoginListener loginListener;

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
     * Daftarkan listener packet (hanya saat mode packet & PacketEvents tersedia).
     */
    public void registerPacketListener() {
        if (!packetEventsActive || !plugin.getAkgauthConfig().getPremiumMode().equals("packet")) return;
        try {
            Class.forName("io.github.retrooper.packetevents.event.PacketListenerAbstract");
            loginListener = new PacketEventsLoginListener(plugin, this);
            com.github.retrooper.packetevents.PacketEvents.getAPI().getEventManager().registerListener(loginListener);
            packetListenerRegistered = true;
            plugin.getLogger().warning("PacketEvents listener login aktif (ENCRYPTION_REQUEST handshake). "
                    + "CATATAN: mode packet masih eksperimental — uji di server test dulu.");
        } catch (Throwable t) {
            packetListenerRegistered = false;
            plugin.getLogger().warning("Gagal mendaftarkan PacketEvents listener — fallback ke mode trust: " + t.getMessage());
        }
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
        // Mode packet HANYA efektif jika PacketEvents terpasang DAN listener
        // berhasil didaftarkan. Jika tidak, fallback ke trust (aman).
        if (mode.equals("packet") && !packetListenerRegistered) {
            if (packetEventsActive) {
                plugin.getLogger().warning("Mode packet diminta tapi listener belum terdaftar — fallback ke trust.");
            }
            return "trust";
        }
        return mode;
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
        Boolean cached = nameCache.get(name.toLowerCase());
        if (cached != null) return cached;

        try {
            String url = "https://api.mojang.com/users/profiles/minecraft/" + name;
            HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofMillis(plugin.getAkgauthConfig().getPremiumHttpTimeoutMs()))
                    .GET()
                    .build();
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            boolean premium = resp.statusCode() == 200 && resp.body() != null && resp.body().contains("id");
            nameCache.put(name.toLowerCase(), premium);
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
