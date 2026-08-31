package net.aikeigroup.akgauth.integration.packetevents;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketListenerAbstract;
import com.github.retrooper.packetevents.event.PacketListenerPriority;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.player.User;
import com.github.retrooper.packetevents.wrapper.login.client.WrapperLoginClientEncryptionResponse;
import com.github.retrooper.packetevents.wrapper.login.client.WrapperLoginClientLoginStart;
import com.github.retrooper.packetevents.wrapper.login.server.WrapperLoginServerEncryptionRequest;
import net.aikeigroup.akgauth.AKGAuthPlugin;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Deteksi premium kriptografis di server online-mode:false (PRD 5.1 & 12.9).
 *
 * Alur:
 * 1. Client mengirim LOGIN_START -> kita balas ENCRYPTION_REQUEST palsu (seperti server online-mode).
 * 2. Client premium merespons ENCRYPTION_RESPONSE (shared secret terenkripsi + verify token).
 * 3. Kita dekripsi, hitung server-hash, verifikasi ke sessionserver.mojang.com.
 * 4. Hasil di-cache di PremiumDetection; join berikutnya memakai hasil ini untuk auto-login.
 *
 * Semua interaksi di-guard try/catch; jika gagal, plugin tetap berjalan (fallback trust mode).
 */
public class PacketEventsLoginListener extends PacketListenerAbstract {

    private final AKGAuthPlugin plugin;
    private final PremiumDetection detection;
    private final HttpClient httpClient;

    private PublicKey publicKey;
    private PrivateKey privateKey;
    private byte[] serverId;

    private final ConcurrentHashMap<UUID, Boolean> pending = new ConcurrentHashMap<>();

    public PacketEventsLoginListener(AKGAuthPlugin plugin, PremiumDetection detection) {
        super(PacketListenerPriority.LOWEST);
        this.plugin = plugin;
        this.detection = detection;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(plugin.getAkgauthConfig().getPremiumHttpTimeoutMs()))
                .build();
        try {
            Class<?> mcClass = Class.forName("net.minecraft.server.MinecraftServer");
            Object server = mcClass.getMethod("getServer").invoke(null);
            Object keyPair = mcClass.getMethod("getServerKeyPair").invoke(server);
            java.lang.reflect.Field pubField = keyPair.getClass().getDeclaredField("public");
            pubField.setAccessible(true);
            this.publicKey = (PublicKey) pubField.get(keyPair);
            java.lang.reflect.Field privField = keyPair.getClass().getDeclaredField("private");
            privField.setAccessible(true);
            this.privateKey = (PrivateKey) privField.get(keyPair);
        } catch (Throwable t) {
            plugin.getLogger().warning("Tidak bisa mengakses kunci server Paper: " + t.getMessage());
        }
    }

    @Override
    public void onPacketReceive(PacketReceiveEvent event) {
        if (!plugin.getAkgauthConfig().getPremiumMode().equals("packet")) return;
        if (event.getPacketType() == PacketType.Login.Client.LOGIN_START) {
            handleLoginStart(event);
        } else if (event.getPacketType() == PacketType.Login.Client.ENCRYPTION_RESPONSE) {
            handleEncryptionResponse(event);
        }
    }

    private void handleLoginStart(PacketReceiveEvent event) {
        try {
            WrapperLoginClientLoginStart start = new WrapperLoginClientLoginStart(event);
            String username = start.getUsername();
            User user = event.getUser();
            if (user == null) return;

            // Kirim ENCRYPTION_REQUEST palsu
            WrapperLoginServerEncryptionRequest req = new WrapperLoginServerEncryptionRequest(
                    serverId == null ? "" : new String(serverId),
                    publicKey,
                    new byte[4]);
            user.sendPacket(req);
            event.setCancelled(true);

            // Simpan username utk korelasi saat ENCRYPTION_RESPONSE datang
            pending.put(user.getUUID(), Boolean.TRUE);
        } catch (Throwable t) {
            plugin.getLogger().warning("Gagal memproses LOGIN_START (PacketEvents): " + t.getMessage());
        }
    }

    private void handleEncryptionResponse(PacketReceiveEvent event) {
        try {
            WrapperLoginClientEncryptionResponse resp = new WrapperLoginClientEncryptionResponse(event);
            User user = event.getUser();
            if (user == null) return;

            byte[] sharedSecret = resp.getEncryptedSharedSecret();
            if (sharedSecret == null || publicKey == null) {
                detection.cacheResult(user.getUUID(), false);
                return;
            }
            // getSecretKey(privateKey) dekripsi shared secret
            javax.crypto.SecretKey secret = resp.getSecretKey(privateKey);
            if (secret == null) {
                detection.cacheResult(user.getUUID(), false);
                return;
            }

            byte[] serverHash = hash(serverId, publicKey, secret.getEncoded());
            String hashHex = hex(serverHash);

            CompletableFuture.runAsync(() -> verifyWithMojang(user, hashHex))
                    .exceptionally(t -> {
                        detection.cacheResult(user.getUUID(), false);
                        return null;
                    });
        } catch (Throwable t) {
            plugin.getLogger().warning("Gagal memproses ENCRYPTION_RESPONSE (PacketEvents): " + t.getMessage());
            User u = event.getUser();
            if (u != null) detection.cacheResult(u.getUUID(), false);
        }
    }

    private void verifyWithMojang(User user, String serverHash) {
        try {
            String url = "https://sessionserver.mojang.com/session/minecraft/hasJoined?username="
                    + user.getName() + "&serverId=" + serverHash;
            HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofMillis(plugin.getAkgauthConfig().getPremiumHttpTimeoutMs()))
                    .GET().build();
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            boolean premium = resp.statusCode() == 200 && resp.body() != null && resp.body().contains("id");
            detection.cacheResult(user.getUUID(), premium);
        } catch (Exception e) {
            detection.cacheResult(user.getUUID(), false);
        }
    }

    private byte[] hash(byte[] serverId, PublicKey key, byte[] secret) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-1");
            md.update(serverId == null ? new byte[0] : serverId);
            md.update(secret);
            md.update(key.getEncoded());
            return md.digest();
        } catch (Exception e) {
            return new byte[0];
        }
    }

    private String hex(byte[] bytes) {
        StringBuilder sb = new StringBuilder();
        for (byte b : bytes) {
            sb.append(String.format("%02x", b));
        }
        return sb.toString();
    }

    public void shutdown() {
        try {
            PacketEvents.getAPI().getEventManager().unregisterListener(this);
        } catch (Throwable ignored) {
        }
        pending.clear();
    }
}
