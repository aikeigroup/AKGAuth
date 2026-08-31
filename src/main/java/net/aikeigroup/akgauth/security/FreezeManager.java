package net.aikeigroup.akgauth.security;

import net.aikeigroup.akgauth.AKGAuthPlugin;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Mengelola efek freeze visual & isolasi pemain sebelum autentikasi:
 *  - Force blindness (PRD: pemain belum login tidak boleh melihat dunia/item)
 *  - Hide pemain dari pemain lain (dan disembunyikan dari mereka) — berbasis UUID,
 *    sehingga aman untuk nama Bedrock ber-prefix "." (Geyser)
 *  - Title + subtitle statis berulang (setiap 3 detik) sampai auth selesai —
 *    "Silakan login/register" supaya jelas
 *  - Restore penuh saat auth selesai / quit
 */
public class FreezeManager {

    private final AKGAuthPlugin plugin;
    private final Set<UUID> frozen = ConcurrentHashMap.newKeySet();
    private final Map<UUID, Boolean> mustRegister = new ConcurrentHashMap<>();
    private final Set<UUID> titleTaskRunning = ConcurrentHashMap.newKeySet();

    public FreezeManager(AKGAuthPlugin plugin) {
        this.plugin = plugin;
    }

    /**
     * Terapkan blindness + hide + title/subtitle. Panggil dari main thread.
     * @param mustRegister true jika pemain belum punya akun (tampilkan pesan register)
     */
    public void freeze(Player player, boolean mustRegister) {
        if (player == null || !player.isOnline()) return;
        UUID uuid = player.getUniqueId();
        frozen.add(uuid);
        this.mustRegister.put(uuid, mustRegister);

        // Force blindness: tidak melihat dunia saat login
        player.addPotionEffect(new PotionEffect(PotionEffectType.BLINDNESS,
                Integer.MAX_VALUE, 1, false, false));

        // Hide diri dari semua pemain lain + sembunyikan pemain lain dari dirinya
        for (Player other : plugin.getServer().getOnlinePlayers()) {
            if (other.equals(player)) continue;
            other.hidePlayer(plugin, player);
            player.hidePlayer(plugin, other);
        }

        // Title/subtitle statis, diulang setiap 3 detik sampai unfreeze
        startTitleTask(player);
    }

    /**
     * Restore penglihatan, visibility, dan hentikan title. Panggil dari main thread.
     */
    public void unfreeze(Player player) {
        if (player == null) return;
        UUID uuid = player.getUniqueId();
        if (!frozen.remove(uuid)) return; // tidak dalam status frozen — hindari efek samping
        mustRegister.remove(uuid);
        titleTaskRunning.remove(uuid);

        if (player.isOnline()) {
            player.removePotionEffect(PotionEffectType.BLINDNESS);
            // Bersihkan title yang masih tampil
            net.kyori.adventure.audience.Audience.audience(player).resetTitle();
            for (Player other : plugin.getServer().getOnlinePlayers()) {
                if (other.equals(player)) continue;
                other.showPlayer(plugin, player);
                player.showPlayer(plugin, other);
            }
        }
    }

    /**
     * Kirim title+subtitle sekarang (dipakai juga saat pertama freeze).
     */
    public void sendPrompt(Player player) {
        if (player == null || !player.isOnline()) return;
        UUID uuid = player.getUniqueId();
        boolean reg = mustRegister.getOrDefault(uuid, false);
        net.kyori.adventure.text.Component title = plugin.getLang().msg("freeze.title");
        net.kyori.adventure.text.Component subtitle = plugin.getLang().msg(
                reg ? "freeze.register-prompt" : "freeze.login-prompt");
        net.kyori.adventure.title.Title t = net.kyori.adventure.title.Title.title(
                title, subtitle,
                net.kyori.adventure.title.Title.Times.times(
                        java.time.Duration.ofMillis(250),
                        java.time.Duration.ofSeconds(3),
                        java.time.Duration.ofMillis(250)));
        net.kyori.adventure.audience.Audience.audience(player).showTitle(t);
    }

    private void startTitleTask(Player player) {
        UUID uuid = player.getUniqueId();
        if (!titleTaskRunning.add(uuid)) return; // sudah jalan

        sendPrompt(player);

        plugin.getServer().getScheduler().runTaskTimer(plugin, task -> {
            // Hentikan jika sudah tidak frozen / offline
            if (!frozen.contains(uuid)) {
                task.cancel();
                titleTaskRunning.remove(uuid);
                return;
            }
            Player p = plugin.getServer().getPlayer(uuid);
            if (p == null || !p.isOnline()) {
                task.cancel();
                titleTaskRunning.remove(uuid);
                return;
            }
            sendPrompt(p);
        }, 60L, 60L); // setiap 3 detik (60 tick)
    }

    public boolean isFrozen(UUID uuid) {
        return frozen.contains(uuid);
    }

    /**
     * Bersihkan semua state freeze (mis. plugin reload / shutdown).
     */
    public void clearAll() {
        for (UUID uuid : frozen) {
            Player p = plugin.getServer().getPlayer(uuid);
            if (p != null) unfreeze(p);
        }
        frozen.clear();
        mustRegister.clear();
        titleTaskRunning.clear();
    }
}
