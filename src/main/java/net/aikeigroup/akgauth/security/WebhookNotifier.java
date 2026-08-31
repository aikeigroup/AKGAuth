package net.aikeigroup.akgauth.security;

import com.google.gson.JsonObject;
import net.aikeigroup.akgauth.AKGAuthPlugin;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.UUID;

/**
 * Notifikasi ke webhook Discord (opsional) — PRD 13.2:
 * dipakai saat akun ditandai "under attack".
 */
public class WebhookNotifier {

    private final AKGAuthPlugin plugin;
    private final HttpClient http;

    public WebhookNotifier(AKGAuthPlugin plugin) {
        this.plugin = plugin;
        this.http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(3))
                .build();
    }

    public boolean isEnabled() {
        return plugin.getAkgauthConfig().isWebhookEnabled()
                && plugin.getAkgauthConfig().getWebhookUrl() != null
                && !plugin.getAkgauthConfig().getWebhookUrl().isEmpty();
    }

    public void notifyUnderAttack(UUID uuid, String username, String ip) {
        if (!isEnabled()) return;
        String url = plugin.getAkgauthConfig().getWebhookUrl();
        String name = username == null ? uuid.toString() : username;
        plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                JsonObject payload = new JsonObject();
                payload.addProperty("content",
                        "**AKGAuth Anti-Attack**\nAkun `" + name + "` (" + uuid + ")\n"
                                + "terdeteksi under attack (banyak lockout). IP terakhir: `" + ip + "`");
                HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                        .timeout(Duration.ofSeconds(5))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(payload.toString()))
                        .build();
                http.send(req, HttpResponse.BodyHandlers.discarding());
            } catch (Exception ignored) {
                // webhook gagal tidak boleh mengganggu server
            }
        });
    }
}
