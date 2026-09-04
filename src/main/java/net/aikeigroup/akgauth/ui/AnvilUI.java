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
 *
 * Cara kerja:
 * - Buka Anvil dengan item PAPER di slot 0 (tanpa display name — biarkan field
 *   rename aktif), sehingga pemain bisa mengetik password di field rename.
 * - Hasil rename otomatis muncul di slot 2; listener PlayerListener.onAnvilClick
 *   membaca hasil itu dan memproses login/register (tanpa command dispatcher,
 *   password tidak bocor ke log console).
 *
 * Catatan: item dengan display name SUDAH TERISI membuat field rename tidak
 * aktif (hasil tidak muncul), jadi item slot 0 sengaja tanpa display name.
 */
public class AnvilUI {

    private final AKGAuthPlugin plugin;

    public AnvilUI(AKGAuthPlugin plugin) {
        this.plugin = plugin;
    }

    /**
     * Buka Anvil GUI sederhana. Pemain mengetik password pada rename slot,
     * lalu menekan tombol hasil (slot 2).
     */
    public void open(Player player, boolean mustRegister) {
        Lang lang = plugin.getLang();
        Inventory anvil = Bukkit.createInventory(null, 3, lang.msg("freeze.title"));

        ItemStack paper = new ItemStack(org.bukkit.Material.PAPER);
        ItemMeta meta = paper.getItemMeta();
        if (meta != null) {
            // Item TANPA display name -> field rename anvil aktif.
            // Prompt dikirim sebagai pesan chat agar pemain tahu apa yang harus diketik.
            paper.setItemMeta(meta);
        }
        anvil.setItem(0, paper);
        player.openInventory(anvil);

        player.sendMessage(lang.prefixed(mustRegister
                ? "freeze.register-prompt"
                : "freeze.login-prompt"));
    }
}
