package net.aikeigroup.akgauth.ui;

import net.aikeigroup.akgauth.AKGAuthPlugin;
import net.aikeigroup.akgauth.core.Lang;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

/**
 * Fallback UI Anvil (PRD 5.3): untuk klien/versi yang tidak mendukung Dialog API.
 * Membuka Anvil GUI dengan rename item sebagai input password, lalu pemain
 * submit lewat /login <password> (tombol rename di-ketik, kami petakan ke
 * perintah auth via listener chat). Karena Anvil rename tidak men-trigger
 * event khusus di Paper API, UI ini memakai mekanisme sederhana:
 * - Buka Anvil dengan item "AKGAuth Login".
 * - Pemain rename item dengan password-nya.
 * - Setelah menutup Anvil, plugin membaca item rename via InventoryClick
 *   (di-handle di listeners/PlayerListener).
 */
public class AnvilUI {

    private final AKGAuthPlugin plugin;

    public AnvilUI(AKGAuthPlugin plugin) {
        this.plugin = plugin;
    }

    /**
     * Buka Anvil GUI sederhana. Pemain mengetik password pada rename slot,
     * lalu menekan tombol hasil. Plugin membaca rename item lewat event
     * InventoryClick/InventoryClose.
     */
    public void open(Player player, boolean mustRegister) {
        Lang lang = plugin.getLang();
        Inventory anvil = Bukkit.createInventory(null, 3, lang.msg("freeze.title"));

        ItemStack paper = new ItemStack(org.bukkit.Material.PAPER);
        ItemMeta meta = paper.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(mustRegister
                    ? strip(lang.raw("freeze.register-prompt"))
                    : strip(lang.raw("freeze.login-prompt")));
            paper.setItemMeta(meta);
        }
        // slot 0 = item yang di-rename; hasil rename otomatis jadi nama item
        anvil.setItem(0, paper);
        player.openInventory(anvil);
    }

    private String strip(String mini) {
        return mini.replaceAll("<[^>]+>", "");
    }
}
