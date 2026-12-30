package net.aikeigroup.akgauth.core;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.aikeigroup.akgauth.AKGAuthPlugin;
import org.bukkit.command.CommandSender;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Sistem auto-update AKGAuth via GitHub Releases API.
 *
 * Fitur:
 * - Cek rilis terbaru di https://api.github.com/repos/<repo>/releases/latest
 * - Notifikasi ke console & admin (akgauth.admin) saat join
 * - Opsional auto-download JAR terbaru ke plugins/update/ (berlaku saat restart)
 */
public class UpdateChecker {

    public record UpdateInfo(String latestVersion, String releaseUrl, String assetName, String assetDownloadUrl) {}

    private final AKGAuthPlugin plugin;
    private final HttpClient httpClient;
    private final AtomicBoolean checking = new AtomicBoolean(false);
    private volatile UpdateInfo latestUpdate;
    private volatile boolean downloaded = false;

    public UpdateChecker(AKGAuthPlugin plugin) {
        this.plugin = plugin;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(8))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
    }

    public void start() {
        if (!plugin.getAkgauthConfig().isAutoUpdateEnabled()) return;

        // Cek awal setelah server selesai startup (5 detik)
        plugin.getServer().getScheduler().runTaskLaterAsynchronously(plugin, () -> checkNow(null, true), 100L);

        int hours = plugin.getAkgauthConfig().getAutoUpdateCheckIntervalHours();
        if (hours > 0) {
            long periodTicks = 20L * 60 * 60 * hours;
            plugin.getServer().getScheduler().runTaskTimerAsynchronously(plugin, () -> checkNow(null, true), periodTicks, periodTicks);
        }
    }

    public boolean isUpdateAvailable() {
        return latestUpdate != null;
    }

    public UpdateInfo getLatestUpdate() {
        return latestUpdate;
    }

    public boolean isDownloaded() {
        return downloaded;
    }

    /**
     * Jalankan pengecekan update secara async.
     *
     * @param initiator       pengirim command (boleh null jika otomatis)
     * @param allowAutoDl     izinkan auto-download sesuai config
     */
    public void checkAsync(CommandSender initiator, boolean forceDownload) {
        CompletableFuture.runAsync(() -> checkNow(initiator, forceDownload || plugin.getAkgauthConfig().isAutoUpdateDownload()));
    }

    private void checkNow(CommandSender initiator, boolean allowDownload) {
        if (!checking.compareAndSet(false, true)) return;
        try {
            String repo = plugin.getAkgauthConfig().getAutoUpdateGithubRepo();
            if (repo == null || !repo.contains("/")) return;

            String current = plugin.getPluginMeta().getVersion();
            String apiUrl = "https://api.github.com/repos/" + repo.trim() + "/releases/latest";

            HttpRequest req = HttpRequest.newBuilder(URI.create(apiUrl))
                    .timeout(Duration.ofSeconds(10))
                    .header("Accept", "application/vnd.github+json")
                    .header("User-Agent", "AKGAuth/" + current)
                    .GET()
                    .build();

            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() != 200 || resp.body() == null) {
                if (initiator != null) {
                    String err = "HTTP " + resp.statusCode();
                    plugin.getServer().getScheduler().runTask(plugin, () ->
                            plugin.getLang().send(initiator, "authadmin.update.failed", "error", err));
                }
                return;
            }

            UpdateInfo info = parseRelease(resp.body());
            if (info == null || compareVersions(current, info.latestVersion()) <= 0) {
                latestUpdate = null;
                if (initiator != null) {
                    plugin.getServer().getScheduler().runTask(plugin, () ->
                            plugin.getLang().send(initiator, "authadmin.update.up-to-date", "current", current));
                }
                return;
            }

            latestUpdate = info;
            plugin.getLogger().info("[AutoUpdate] Versi baru tersedia: v" + info.latestVersion()
                    + " (saat ini: v" + current + ") — " + info.releaseUrl());

            if (initiator != null) {
                plugin.getServer().getScheduler().runTask(plugin, () ->
                        plugin.getLang().send(initiator, "authadmin.update.available",
                                "latest", info.latestVersion(),
                                "current", current,
                                "url", info.releaseUrl()));
            }

            boolean shouldDownload = allowDownload && plugin.getAkgauthConfig().isAutoUpdateDownload();
            if (initiator != null && allowDownload) {
                shouldDownload = true;
            }

            if (shouldDownload && info.assetDownloadUrl() != null && !downloaded) {
                if (initiator != null) {
                    plugin.getServer().getScheduler().runTask(plugin, () ->
                            plugin.getLang().send(initiator, "authadmin.update.downloading",
                                    "latest", info.latestVersion()));
                }
                downloadToUpdateFolder(info, initiator);
            }
        } catch (Exception e) {
            plugin.getLogger().warning("[AutoUpdate] Gagal memeriksa pembaruan: " + e.getMessage());
            if (initiator != null) {
                String msg = e.getMessage() == null ? "unknown" : e.getMessage();
                plugin.getServer().getScheduler().runTask(plugin, () ->
                        plugin.getLang().send(initiator, "authadmin.update.failed", "error", msg));
            }
        } finally {
            checking.set(false);
        }
    }

    private void downloadToUpdateFolder(UpdateInfo info, CommandSender initiator) throws IOException, InterruptedException {
        File updateDir = plugin.getServer().getUpdateFolderFile();
        if (!updateDir.exists() && !updateDir.mkdirs()) {
            throw new IOException("Tidak bisa membuat folder " + updateDir.getPath());
        }

        String targetName = resolvePluginJarName(info.assetName());
        Path targetPath = updateDir.toPath().resolve(targetName);
        Path partPath = updateDir.toPath().resolve(targetName + ".part");

        HttpRequest req = HttpRequest.newBuilder(URI.create(info.assetDownloadUrl()))
                .timeout(Duration.ofSeconds(60))
                .header("User-Agent", "AKGAuth/" + plugin.getPluginMeta().getVersion())
                .GET()
                .build();

        HttpResponse<InputStream> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofInputStream());
        if (resp.statusCode() != 200) {
            throw new IOException("HTTP " + resp.statusCode() + " saat mengunduh JAR");
        }

        try (InputStream in = resp.body()) {
            Files.copy(in, partPath, StandardCopyOption.REPLACE_EXISTING);
        }
        Files.move(partPath, targetPath, StandardCopyOption.REPLACE_EXISTING);
        downloaded = true;

        plugin.getLogger().info("[AutoUpdate] Berhasil mengunduh " + targetName
                + " ke " + updateDir.getPath() + ". Restart server untuk menerapkan pembaruan.");
        if (initiator != null) {
            plugin.getServer().getScheduler().runTask(plugin, () ->
                    plugin.getLang().send(initiator, "authadmin.update.downloaded",
                            "latest", info.latestVersion()));
        }
    }

    private String resolvePluginJarName(String fallbackName) {
        try {
            File codeSource = new File(plugin.getClass().getProtectionDomain().getCodeSource().getLocation().toURI());
            if (codeSource.isFile() && codeSource.getName().endsWith(".jar")) {
                return codeSource.getName();
            }
        } catch (Exception ignored) {
        }
        return fallbackName != null && fallbackName.endsWith(".jar") ? fallbackName : "AKGAuth.jar";
    }

    static UpdateInfo parseRelease(String body) {
        JsonObject root = new Gson().fromJson(body, JsonObject.class);
        if (root == null) return null;
        if (root.has("draft") && root.get("draft").getAsBoolean()) return null;
        if (!root.has("tag_name")) return null;

        String latest = normalizeVersion(root.get("tag_name").getAsString());
        if (latest.isEmpty()) return null;

        String htmlUrl = root.has("html_url") ? root.get("html_url").getAsString() : "";
        String assetName = null;
        String assetUrl = null;

        if (root.has("assets") && root.get("assets").isJsonArray()) {
            JsonArray assets = root.getAsJsonArray("assets");
            for (JsonElement el : assets) {
                if (!el.isJsonObject()) continue;
                JsonObject asset = el.getAsJsonObject();
                String name = asset.has("name") ? asset.get("name").getAsString() : "";
                if (name.endsWith(".jar") && !name.startsWith("original-")) {
                    assetName = name;
                    assetUrl = asset.has("browser_download_url") ? asset.get("browser_download_url").getAsString() : null;
                    break;
                }
            }
        }
        return new UpdateInfo(latest, htmlUrl, assetName, assetUrl);
    }

    public static String normalizeVersion(String raw) {
        if (raw == null) return "";
        String v = raw.trim();
        if (v.startsWith("v") || v.startsWith("V")) {
            v = v.substring(1);
        }
        int dash = v.indexOf('-');
        if (dash >= 0) {
            v = v.substring(0, dash);
        }
        return v.trim();
    }

    /**
     * Bandingkan dua versi semantik (mis. "1.3.1" vs "1.4.0").
     * @return < 0 jika current < latest, 0 jika sama, > 0 jika current > latest
     */
    public static int compareVersions(String current, String latest) {
        String[] a = normalizeVersion(current).split("\\.");
        String[] b = normalizeVersion(latest).split("\\.");
        int len = Math.max(a.length, b.length);
        for (int i = 0; i < len; i++) {
            int va = i < a.length ? parsePart(a[i]) : 0;
            int vb = i < b.length ? parsePart(b[i]) : 0;
            if (va != vb) return Integer.compare(va, vb);
        }
        return 0;
    }

    private static int parsePart(String part) {
        try {
            return Integer.parseInt(part.replaceAll("[^0-9]", ""));
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}
