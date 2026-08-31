package net.aikeigroup.akgauth.security;

import net.aikeigroup.akgauth.AKGAuthPlugin;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Mengelola efek freeze visual & isolasi pemain sebelum autentikasi:
 *  - Force blindness (PRD: pemain belum login tidak boleh melihat dunia/item)
 *  - Hide pemain dari pemain lain (dan disembunyikan dari mereka) — berbasis UUID,
 *    sehingga aman untuk nama Bedrock ber-prefix "." (Geyser)
 *  - Restore penuh saat auth selesai / quit
 */
public class FreezeManager {

    private final AKGAuthPlugin plugin;
    private final Set<UUID> frozen = ConcurrentHashMap.newKeySet();

    public FreezeManager(AKGAuthPlugin plugin) {
        this.plugin = plugin;
    }

    /**
     * Terapkan blindness + hide. Panggil dari main thread.
     */
    public void freeze(Player player) {
        if (player == null || !player.isOnline()) return;
        UUID uuid = player.getUniqueId();
        frozen.add(uuid);

        // Force blindness: tidak melihat dunia saat login
        player.addPotionEffect(new PotionEffect(PotionEffectType.BLINDNESS,
                Integer.MAX_VALUE, 1, false, false));

        // Hide diri dari semua pemain lain + sembunyikan pemain lain dari dirinya
        for (Player other : plugin.getServer().getOnlinePlayers()) {
            if (other.equals(player)) continue;
            other.hidePlayer(plugin, player);
            player.hidePlayer(plugin, other);
        }
    }

    /**
     * Restore penglihatan & visibility. Panggil dari main thread saat auth selesai / quit.
     */
    public void unfreeze(Player player) {
        if (player == null) return;
        UUID uuid = player.getUniqueId();
        if (!frozen.remove(uuid)) return; // tidak dalam status frozen — hindari efek samping

        if (player.isOnline()) {
            player.removePotionEffect(PotionEffectType.BLINDNESS);
            for (Player other : plugin.getServer().getOnlinePlayers()) {
                if (other.equals(player)) continue;
                other.showPlayer(plugin, player);
                player.showPlayer(plugin, other);
            }
        }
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
    }
}
