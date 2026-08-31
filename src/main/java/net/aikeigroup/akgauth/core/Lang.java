package net.aikeigroup.akgauth.core;

import net.aikeigroup.akgauth.AKGAuthPlugin;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.command.CommandSender;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Lokalisasi (multi-bahasa) berbasis folder lang/.
 * Semua pesan memakai MiniMessage dan placeholder %var%.
 */
public class Lang {

    private final AKGAuthPlugin plugin;
    private final MiniMessage mm = MiniMessage.miniMessage();
    private final Map<String, String> messages = new ConcurrentHashMap<>();
    private String currentLang;

    public Lang(AKGAuthPlugin plugin) {
        this.plugin = plugin;
    }

    public void reload() {
        messages.clear();
        currentLang = plugin.getAkgauthConfig().getLanguage();

        File langFolder = plugin.getLangFolder();
        if (!langFolder.exists()) {
            langFolder.mkdirs();
        }

        // Pastikan file default ada (id, en)
        copyDefault("id.yml");
        copyDefault("en.yml");

        File file = new File(langFolder, currentLang + ".yml");
        if (!file.exists()) {
            plugin.getLogger().warning("Bahasa '" + currentLang + "' tidak ditemukan, fallback ke id.");
            file = new File(langFolder, "id.yml");
        }

        org.bukkit.configuration.file.YamlConfiguration yaml =
                org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(file);
        for (String key : yaml.getKeys(true)) {
            Object v = yaml.get(key);
            if (v instanceof String s) {
                messages.put(key, s);
            }
        }

        // Override dari config.yml (section messages) — admin bisa ubah teks
        // (termasuk title/subtitle freeze) langsung dari config tanpa sentuh lang/.
        org.bukkit.configuration.ConfigurationSection override =
                plugin.getConfig().getConfigurationSection("messages");
        if (override != null) {
            for (String key : override.getKeys(true)) {
                Object v = override.get(key);
                if (v instanceof String s) {
                    messages.put(key, s);
                }
            }
        }
    }

    private void copyDefault(String name) {
        File target = new File(plugin.getLangFolder(), name);
        if (target.exists()) return;
        try (InputStream in = plugin.getResource("lang/" + name)) {
            if (in == null) return;
            try (OutputStream out = Files.newOutputStream(target.toPath())) {
                in.transferTo(out);
            }
        } catch (IOException e) {
            plugin.getLogger().warning("Gagal menyalin lang/" + name + ": " + e.getMessage());
        }
    }

    /**
     * Ambil pesan mentah (belum di-render) dengan placeholder diganti.
     * Nilai placeholder (khususnya yang user-controlled: nama pemain, IP) di-escape
     * agar tidak bisa menyisipkan tag MiniMessage (injeksi format).
     */
    public String raw(String path, String... placeholders) {
        String msg = messages.getOrDefault(path, "<red>Missing message: " + path);
        for (int i = 0; i + 1 < placeholders.length; i += 2) {
            String value = placeholders[i + 1];
            // Escape tag MiniMessage: <...> -> literal
            value = value.replace("<", "\\<").replace(">", "\\>");
            msg = msg.replace("%" + placeholders[i] + "%", value);
        }
        return msg;
    }

    /**
     * Render pesan ke Component (MiniMessage).
     */
    public Component msg(String path, String... placeholders) {
        return mm.deserialize(raw(path, placeholders));
    }

    /**
     * Render pesan + prefix plugin.
     */
    public Component prefixed(String path, String... placeholders) {
        String prefix = raw("prefix");
        return mm.deserialize(prefix + raw(path, placeholders));
    }

    public void send(CommandSender sender, String path, String... placeholders) {
        sender.sendMessage(prefixed(path, placeholders));
    }

    public void sendRaw(CommandSender sender, String path, String... placeholders) {
        sender.sendMessage(msg(path, placeholders));
    }

    public MiniMessage getMiniMessage() {
        return mm;
    }

    public String getCurrentLang() {
        return currentLang;
    }
}
