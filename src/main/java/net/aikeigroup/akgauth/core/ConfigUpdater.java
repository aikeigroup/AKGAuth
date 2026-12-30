package net.aikeigroup.akgauth.core;

import net.aikeigroup.akgauth.AKGAuthPlugin;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Auto-update config.yml:
 *  - Field baru yang belum ada di config user DI-INSERT otomatis dari default
 *    bawaan (config.yml di dalam jar), lalu config disimpan.
 *  - Jika field yang SUDAH ADA nilainya berbeda dengan default terbaru,
 *    TIDAK ditimpa — hanya dicatat sebagai peringatan di console (WARN),
 *    karena admin mungkin sengaja mengubahnya.
 *
 * Dipanggil setiap startup (setelah saveDefaultConfig) dan saat /authadmin reload.
 */
public class ConfigUpdater {

    private final AKGAuthPlugin plugin;

    // Field yang "penting" — jika berubah dari default, muncul WARN spesifik.
    // Field lain yang berubah hanya dihitung sebagai "modified" umum.
    private static final List<String> IMPORTANT_PATHS = List.of(
            "database.type",
            "database.table-prefix",
            "premium-detection.mode",
            "security.password-hash",
            "security.auth-timeout-seconds",
            "sessions.single-session-policy",
            "bedrock.auto-authenticate",
            "2fa.enabled",
            "security.anti-bot.max-accounts-per-ip",
            "security.rate-limit.max-failures",
            "security.rate-limit.lockout-minutes"
    );

    public ConfigUpdater(AKGAuthPlugin plugin) {
        this.plugin = plugin;
    }

    /**
     * Jalankan update. @return true jika ada field baru yang di-insert.
     */
    public boolean run() {
        YamlConfiguration defaults = loadDefaults();
        if (defaults == null) return false;

        org.bukkit.configuration.file.FileConfiguration user = plugin.getConfig();
        List<String> inserted = new ArrayList<>();
        List<String> modified = new ArrayList<>();
        List<String> modifiedImportant = new ArrayList<>();

        for (String key : defaults.getKeys(true)) {
            // Lewati node section (bukan leaf)
            if (defaults.isConfigurationSection(key)) continue;

            Object defaultValue = defaults.get(key);
            // Gunakan contains(key, true) agar hanya mengecek nilai yang benar-benar
            // ada di file config.yml user (mengabaikan defaults bawaan dari JAR).
            if (!user.contains(key, true)) {
                // Field baru -> insert default
                user.set(key, defaultValue);
                inserted.add(key);
            } else {
                Object userValue = user.get(key);
                if (userValue != null && !userValue.equals(defaultValue)) {
                    modified.add(key);
                    if (IMPORTANT_PATHS.contains(key)) {
                        modifiedImportant.add(key);
                    }
                }
            }
        }

        if (!inserted.isEmpty()) {
            user.options().copyDefaults(true);
            plugin.saveConfig();
            plugin.getLogger().info("[AKGAuth] Config diperbarui otomatis: " + inserted.size()
                    + " field baru ditambahkan (" + String.join(", ", inserted) + ").");
        }

        if (!modifiedImportant.isEmpty()) {
            for (String key : modifiedImportant) {
                plugin.getLogger().warning("[AKGAuth] Nilai config '" + key + "' berbeda dari default terbaru ("
                        + describe(user.get(key)) + "). Nilai kamu TIDAK ditimpa — periksa apakah ini disengaja.");
            }
        } else if (!modified.isEmpty()) {
            plugin.getLogger().info("[AKGAuth] " + modified.size()
                    + " nilai config disesuaikan admin (tidak ditimpa): " + String.join(", ", modified));
        }

        return !inserted.isEmpty();
    }

    private YamlConfiguration loadDefaults() {
        try (InputStream in = plugin.getResource("config.yml")) {
            if (in == null) return null;
            return YamlConfiguration.loadConfiguration(new InputStreamReader(in, StandardCharsets.UTF_8));
        } catch (Exception e) {
            plugin.getLogger().warning("[AKGAuth] Gagal membaca config default bawaan: " + e.getMessage());
            return null;
        }
    }

    private String describe(Object v) {
        if (v == null) return "null";
        String s = v.toString();
        return s.length() > 60 ? s.substring(0, 57) + "..." : s;
    }
}
