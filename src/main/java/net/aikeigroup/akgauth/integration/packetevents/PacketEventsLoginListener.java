package net.aikeigroup.akgauth.integration.packetevents;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketListenerAbstract;
import com.github.retrooper.packetevents.event.PacketListenerPriority;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.protocol.player.User;
import com.github.retrooper.packetevents.util.crypto.SignatureData;
import com.github.retrooper.packetevents.wrapper.login.client.WrapperLoginClientEncryptionResponse;
import com.github.retrooper.packetevents.wrapper.login.client.WrapperLoginClientLoginStart;
import com.github.retrooper.packetevents.wrapper.login.server.WrapperLoginServerDisconnect;
import com.github.retrooper.packetevents.wrapper.login.server.WrapperLoginServerEncryptionRequest;
import com.google.gson.Gson;
import com.google.gson.JsonObject;
import io.netty.channel.Channel;
import io.netty.channel.ChannelHandler;
import net.aikeigroup.akgauth.AKGAuthPlugin;
import net.aikeigroup.akgauth.auth.OfflineUUID;
import net.aikeigroup.akgauth.database.PlayerDAO;
import net.kyori.adventure.text.Component;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.IvParameterSpec;
import java.io.IOException;
import java.lang.reflect.Method;
import java.math.BigInteger;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.sql.SQLException;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Deteksi premium kriptografis di server online-mode:false (referensi FastLoginPlus).
 *
 * Alur per-channel:
 * 1. Client mengirim LOGIN_START -> cek async apakah username berstatus premium di DB
 *    (atau Mojang API jika auto-register-premium=true).
 *    - Jika bukan premium: replay LOGIN_START secara silent agar alur offline/password berjalan normal.
 *    - Jika premium: simpan LoginSession per-Channel, kirim ENCRYPTION_REQUEST dengan verifyToken acak.
 * 2. Client premium membalas ENCRYPTION_RESPONSE -> cancel packet agar vanilla tidak memprosesnya ulang,
 *    dekripsi SecretKey & verifikasi token, aktifkan enkripsi pada Netty Connection, lalu verifikasi
 *    ke sessionserver.mojang.com/session/minecraft/hasJoined.
 * 3. Jika Mojang mengonfirmasi (HTTP 200): simpan status verified satu-kali di PremiumDetection,
 *    lalu replay LOGIN_START pada Netty event loop agar server melanjutkan join secara terenkripsi.
 */
public class PacketEventsLoginListener extends PacketListenerAbstract {

    private static final int VERIFY_TOKEN_BYTES = 4;
    private static final int MOJANG_RETRIES = 3;

    private final AKGAuthPlugin plugin;
    private final PremiumDetection detection;
    private final HttpClient httpClient;
    private final KeyPair keyPair;
    private final SecureRandom random = new SecureRandom();
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    private final ConcurrentHashMap<Channel, LoginSession> sessions = new ConcurrentHashMap<>();

    private record LoginSession(
            Channel channel,
            ClientVersion clientVersion,
            String username,
            UUID clientUuid,
            SignatureData signatureData,
            byte[] verifyToken
    ) {}

    public PacketEventsLoginListener(AKGAuthPlugin plugin, PremiumDetection detection) {
        super(PacketListenerPriority.LOWEST);
        this.plugin = plugin;
        this.detection = detection;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(plugin.getAkgauthConfig().getPremiumHttpTimeoutMs()))
                .build();
        this.keyPair = generateKeyPair();
    }

    private static KeyPair generateKeyPair() {
        try {
            KeyPairGenerator gen = KeyPairGenerator.getInstance("RSA");
            gen.initialize(1024);
            return gen.generateKeyPair();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("RSA tidak tersedia di JVM", e);
        }
    }

    @Override
    public void onPacketReceive(PacketReceiveEvent event) {
        if (event.isCancelled()) return;
        if (!"packet".equals(detection.getEffectiveMode())) return;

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
            if (user == null || username == null) return;
            if (!(user.getChannel() instanceof Channel channel) || !channel.isActive()) return;

            // Lewati username non-Java (mis. Bedrock dengan spasi atau prefix ".")
            if (!username.matches("[A-Za-z0-9_]{1,16}")) return;

            // Jangan ganggu jika channel ini sudah memiliki sesi aktif
            if (sessions.containsKey(channel)) return;

            UUID clientUuid = start.getPlayerUUID().orElse(null);
            SignatureData signatureData = start.getSignatureData().orElse(null);
            ClientVersion clientVersion = user.getClientVersion();

            // Tahan LOGIN_START sementara pengecekan DB/Mojang berjalan async
            event.setCancelled(true);

            CompletableFuture.runAsync(() -> {
                if (!channel.isActive() || !plugin.isEnabled()) return;

                boolean shouldVerify = shouldAttemptPremium(username, clientUuid);
                if (!shouldVerify) {
                    replayLoginStart(channel, clientVersion, username, signatureData, clientUuid);
                    return;
                }

                byte[] token = new byte[VERIFY_TOKEN_BYTES];
                random.nextBytes(token);

                LoginSession session = new LoginSession(
                        channel, clientVersion, username, clientUuid, signatureData, token);
                if (sessions.putIfAbsent(channel, session) != null) {
                    channel.close();
                    return;
                }
                channel.closeFuture().addListener(f -> sessions.remove(channel));

                plugin.getLogger().info("[PremiumPacket] Memulai verifikasi kriptografis untuk " + username);
                WrapperLoginServerEncryptionRequest encReq = new WrapperLoginServerEncryptionRequest(
                        "", keyPair.getPublic(), token, true);
                PacketEvents.getAPI().getProtocolManager().sendPacketSilently(channel, encReq);
            }, executor).exceptionally(t -> {
                plugin.getLogger().warning("Gagal memproses LOGIN_START untuk " + username + ": " + t.getMessage());
                replayLoginStart(channel, clientVersion, username, signatureData, clientUuid);
                return null;
            });
        } catch (Throwable t) {
            plugin.getLogger().warning("Error pada handleLoginStart: " + t.getMessage());
        }
    }

    private boolean shouldAttemptPremium(String username, UUID clientUuid) {
        // Lewati jika player Floodgate/Bedrock
        if (clientUuid != null && plugin.getAkgauthConfig().isBedrockEnabled()) {
            var fg = plugin.getFloodgateHook();
            if (fg != null && fg.isAvailable() && fg.isFloodgatePlayer(clientUuid)) {
                return false;
            }
        }
        try {
            Optional<PlayerDAO.PlayerRow> row = plugin.getAuthManager().getPlayerDAO().findByUsername(username);
            if (row.isPresent()) {
                return row.get().premium();
            }
        } catch (SQLException e) {
            plugin.getLogger().warning("Gagal query DB saat pre-login packet untuk " + username + ": " + e.getMessage());
            return false;
        }
        return plugin.getAkgauthConfig().isAutoRegisterPremium() && detection.isPremiumName(username);
    }

    private void handleEncryptionResponse(PacketReceiveEvent event) {
        User user = event.getUser();
        if (user == null || !(user.getChannel() instanceof Channel channel)) return;

        LoginSession session = sessions.remove(channel);
        if (session == null) return;

        // Batalkan ENCRYPTION_RESPONSE asli agar vanilla tidak mencoba memprosesnya lagi
        event.setCancelled(true);

        try {
            WrapperLoginClientEncryptionResponse resp = new WrapperLoginClientEncryptionResponse(event);
            SecretKey secret = resp.getSecretKey(keyPair.getPrivate());
            if (secret == null) {
                disconnect(channel, "Kunci enkripsi tidak valid.");
                return;
            }

            Optional<byte[]> encToken = resp.getEncryptedVerifyToken();
            if (encToken.isPresent()) {
                Cipher rsa = Cipher.getInstance(keyPair.getPrivate().getAlgorithm());
                rsa.init(Cipher.DECRYPT_MODE, keyPair.getPrivate());
                byte[] decryptedToken = rsa.doFinal(encToken.get());
                if (!MessageDigest.isEqual(session.verifyToken(), decryptedToken)) {
                    disconnect(channel, "Verify token tidak cocok.");
                    return;
                }
            }

            // Aktifkan enkripsi di Netty/Connection sebelum verifikasi hasJoined
            // (sama seperti FastLoginPlus VerifyResponseTask.installEncryption).
            // Hindari syncUninterruptibly() jika sudah berada di thread event loop (mencegah deadlock/exception).
            boolean encrypted;
            if (channel.eventLoop().inEventLoop()) {
                encrypted = channel.isActive() && enableConnectionEncryption(channel, secret);
            } else {
                encrypted = Boolean.TRUE.equals(channel.eventLoop().submit(() ->
                        channel.isActive() && enableConnectionEncryption(channel, secret))
                        .syncUninterruptibly().getNow());
            }
            if (!encrypted) {
                disconnect(channel, "Gagal mengaktifkan enkripsi koneksi.");
                return;
            }

            String legacyHash = getServerIdHashString("", secret, keyPair.getPublic());
            String viaRedirect = resolveViaVersionRedirect(channel, legacyHash);
            if (viaRedirect == null) {
                // Fail-closed: ViaVersion 26.4->26.3 redirect hilang/tidak valid
                disconnect(channel, "Verifikasi ViaVersion 26.4 gagal. Silakan coba masuk kembali.");
                return;
            }
            boolean isVia26_4 = !viaRedirect.equals(legacyHash);
            String serverHash = viaRedirect;

            plugin.getLogger().info("[PremiumPacket] ENCRYPTION_RESPONSE diterima untuk " + session.username()
                    + " (secretLen=" + secret.getEncoded().length
                    + ", hasToken=" + encToken.isPresent()
                    + ", serverVer=" + PacketEvents.getAPI().getServerManager().getVersion()
                    + ", via26_4=" + isVia26_4 + ")");

            if (isVia26_4) {
                // ViaVersion menukar handler decrypt/encrypt segera setelah callback ini selesai.
                // Tunggu satu tick eventLoop sebelum memanggil verifikasi Mojang & replay LOGIN_START.
                channel.eventLoop().execute(() -> {
                    if (!channel.isActive() || !plugin.isEnabled()) return;
                    CompletableFuture.runAsync(() -> verifyWithMojang(session, serverHash), executor)
                            .exceptionally(t -> {
                                disconnect(channel, "Verifikasi sesi Mojang gagal.");
                                return null;
                            });
                });
            } else {
                CompletableFuture.runAsync(() -> verifyWithMojang(session, serverHash), executor)
                        .exceptionally(t -> {
                            disconnect(channel, "Verifikasi sesi Mojang gagal.");
                            return null;
                        });
            }
        } catch (Throwable t) {
            plugin.getLogger().warning("Gagal memproses ENCRYPTION_RESPONSE untuk "
                    + session.username() + ": " + t.getMessage());
            disconnect(channel, "Autentikasi enkripsi gagal.");
        }
    }

    private void verifyWithMojang(LoginSession session, String serverHash) {
        Channel channel = session.channel();
        String encodedName = URLEncoder.encode(session.username(), StandardCharsets.UTF_8);
        String url = "https://sessionserver.mojang.com/session/minecraft/hasJoined?username="
                + encodedName + "&serverId=" + serverHash;

        for (int attempt = 1; attempt <= MOJANG_RETRIES; attempt++) {
            if (!channel.isActive() || !plugin.isEnabled()) return;
            try {
                HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                        .timeout(Duration.ofMillis(plugin.getAkgauthConfig().getPremiumHttpTimeoutMs()))
                        .GET()
                        .build();
                HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());

                if (resp.statusCode() == 200 && resp.body() != null && !resp.body().isBlank()) {
                    JsonObject json = new Gson().fromJson(resp.body(), JsonObject.class);
                    String realName = (json != null && json.has("name"))
                            ? json.get("name").getAsString() : session.username();
                    if (!session.username().equalsIgnoreCase(realName)) {
                        disconnect(channel, "Username sesi Mojang tidak cocok.");
                        return;
                    }
                    UUID offlineUuid = OfflineUUID.fromName(realName);
                    detection.cacheResult(offlineUuid, true);
                    // Jika koneksi terputus sebelum PlayerJoinEvent, langsung batalkan token satu-kali
                    channel.closeFuture().addListener(f -> detection.invalidateVerified(offlineUuid));
                    plugin.getLogger().info("[PremiumPacket] Verifikasi Mojang sukses untuk " + realName);
                    replayLoginStart(channel, session.clientVersion(), realName,
                            session.signatureData(), offlineUuid);
                    return;
                }

                // HTTP 204 = sesi ditolak oleh Mojang (bukan akun premium / sesi palsu)
                plugin.getLogger().warning("[PremiumPacket] Mojang menolak sesi " + session.username()
                        + " (HTTP " + resp.statusCode()
                        + ", serverVer=" + PacketEvents.getAPI().getServerManager().getVersion()
                        + ", clientVer=" + session.clientVersion()
                        + ", serverHash=" + serverHash
                        + ", url=" + url + ").");
                disconnect(channel, "Sesi Mojang tidak valid. Pastikan kamu login dengan akun Minecraft resmi.");
                return;
            } catch (IOException e) {
                if (attempt == MOJANG_RETRIES) {
                    disconnect(channel, "Server autentikasi Mojang tidak dapat dihubungi.");
                    return;
                }
                try {
                    Thread.sleep(300L * attempt);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    return;
                }
            } catch (Exception e) {
                disconnect(channel, "Gagal memverifikasi sesi Mojang.");
                return;
            }
        }
    }

    private void replayLoginStart(Channel channel, ClientVersion version, String username,
                                  SignatureData signatureData, UUID uuid) {
        if (!channel.isActive()) return;
        channel.eventLoop().execute(() -> {
            if (!channel.isActive()) return;
            WrapperLoginClientLoginStart replay = new WrapperLoginClientLoginStart(
                    version, username, signatureData, uuid);
            PacketEvents.getAPI().getProtocolManager().receivePacketSilently(channel, replay);
        });
    }

    private void disconnect(Channel channel, String reason) {
        if (!channel.isActive()) return;
        channel.eventLoop().execute(() -> {
            if (!channel.isActive()) return;
            try {
                WrapperLoginServerDisconnect pkt = new WrapperLoginServerDisconnect(Component.text(reason));
                PacketEvents.getAPI().getProtocolManager().sendPacketSilently(channel, pkt);
            } catch (Throwable ignored) {
            } finally {
                channel.close();
            }
        });
    }

    private boolean enableConnectionEncryption(Channel channel, SecretKey secretKey) {
        try {
            ChannelHandler connection = channel.pipeline().get("packet_handler");
            if (connection == null) return false;

            Cipher decrypt = Cipher.getInstance("AES/CFB8/NoPadding");
            decrypt.init(Cipher.DECRYPT_MODE, secretKey, new IvParameterSpec(secretKey.getEncoded()));
            Cipher encrypt = Cipher.getInstance("AES/CFB8/NoPadding");
            encrypt.init(Cipher.ENCRYPT_MODE, secretKey, new IvParameterSpec(secretKey.getEncoded()));

            Class<?> connClass = connection.getClass();
            Method cipherMethod = findMethod(connClass, Cipher.class, Cipher.class);
            if (cipherMethod != null) {
                cipherMethod.setAccessible(true);
                cipherMethod.invoke(connection, decrypt, encrypt);
                return true;
            }
            Method keyMethod = findMethod(connClass, SecretKey.class);
            if (keyMethod != null) {
                keyMethod.setAccessible(true);
                keyMethod.invoke(connection, secretKey);
                return true;
            }
            plugin.getLogger().warning("Tidak menemukan metode enkripsi pada Connection: " + connClass.getName());
            return false;
        } catch (Throwable t) {
            plugin.getLogger().warning("Gagal memasang enkripsi Netty: " + t.getMessage());
            return false;
        }
    }

    private static Method findMethod(Class<?> type, Class<?>... params) {
        for (Class<?> cur = type; cur != null; cur = cur.getSuperclass()) {
            for (Method m : cur.getDeclaredMethods()) {
                if (java.util.Arrays.equals(m.getParameterTypes(), params)) {
                    return m;
                }
            }
        }
        return null;
    }

    /**
     * Dukungan ViaVersion (Protocol26_3To26_4) — referensi FastLoginPlus ViaLogin.java:
     * Saat client 26.4 terhubung ke server Paper 26.3 melalui ViaVersion, Via menerjemahkan
     * key exchange 26.4 ke ENCRYPTION_RESPONSE RSA sintetis dan menyimpan mapping satu-kali
     * (syntheticHash -> realMojangDigest) di BukkitSessionAuthenticationProvider.redirects.
     */
    private String resolveViaVersionRedirect(Channel channel, String legacyHash) {
        try {
            ChannelHandler decoder = channel.pipeline().get("via-decoder");
            if (decoder == null) return legacyHash;

            ClassLoader loader = decoder.getClass().getClassLoader();
            Class<?> translator;
            try {
                translator = loader.loadClass(
                        "com.viaversion.viaversion.protocols.v26_3to26_4.Protocol26_3To26_4");
            } catch (ClassNotFoundException olderVia) {
                return legacyHash;
            }

            Object user = decoder.getClass().getMethod("connection").invoke(decoder);
            Object info = user.getClass().getMethod("getProtocolInfo").invoke(user);
            Object pipeline = info.getClass().getMethod("getPipeline").invoke(info);
            if (!Boolean.TRUE.equals(pipeline.getClass().getMethod("contains", Class.class)
                    .invoke(pipeline, translator))) {
                return legacyHash;
            }

            Object manager = loader.loadClass("com.viaversion.viaversion.api.Via")
                    .getMethod("getManager").invoke(null);
            Object providers = manager.getClass().getMethod("getProviders").invoke(manager);
            Class<?> providerType = loader.loadClass(
                    "com.viaversion.viaversion.protocols.v26_3to26_4.provider.SessionAuthenticationProvider");
            Object provider = providers.getClass().getMethod("get", Class.class).invoke(providers, providerType);
            if (provider == null) return legacyHash;

            java.lang.reflect.Field field = loader.loadClass(
                    "com.viaversion.viaversion.bukkit.providers.BukkitSessionAuthenticationProvider")
                    .getDeclaredField("redirects");
            field.setAccessible(true);
            java.util.Map<?, ?> redirects = (java.util.Map<?, ?>) field.get(provider);
            Object realDigest = redirects.remove(legacyHash);
            if (realDigest instanceof String s && s.matches("[0-9A-V]{40}")) {
                plugin.getLogger().info("[PremiumPacket] ViaVersion 26.4->26.3 redirect diterapkan untuk verifikasi Mojang.");
                return s;
            }
            plugin.getLogger().warning("[PremiumPacket] ViaVersion 26.4->26.3 redirect tidak ditemukan untuk hash "
                    + legacyHash + " (raw=" + realDigest + ").");
            return null;
        } catch (Throwable t) {
            plugin.getLogger().warning("[PremiumPacket] Gagal membaca redirect ViaVersion: " + t.getMessage());
            return null;
        }
    }

    /**
     * Hitung serverId hash format two's-complement SHA-1 hex sesuai protokol Mojang.
     */
    public static String getServerIdHashString(String serverId, SecretKey sharedSecret, PublicKey publicKey) {
        try {
            MessageDigest sha1 = MessageDigest.getInstance("SHA-1");
            sha1.update(serverId.getBytes(StandardCharsets.ISO_8859_1));
            sha1.update(sharedSecret.getEncoded());
            sha1.update(publicKey.getEncoded());
            return new BigInteger(sha1.digest()).toString(16);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-1 tidak tersedia", e);
        }
    }

    public void shutdown() {
        sessions.clear();
        executor.shutdownNow();
        try {
            PacketEvents.getAPI().getEventManager().unregisterListener(this);
        } catch (Throwable ignored) {
        }
    }
}
