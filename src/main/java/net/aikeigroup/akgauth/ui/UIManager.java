package net.aikeigroup.akgauth.ui;

import net.aikeigroup.akgauth.AKGAuthPlugin;
import net.aikeigroup.akgauth.core.Lang;
import org.bukkit.entity.Player;

import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Mengatur UI login/register:
 *  - Java Edition: Paper Dialog API (native) -> fallback Anvil GUI -> fallback chat
 *  - Bedrock: Form API (Cumulus via Geyser/Floodgate)
 *
 * Melacak pemain yang sedang dalam sesi UI auth (mis. Anvil) agar listener
 * tahu inventory anvil mana yang merupakan UI auth vs anvil dunia.
 */
public class UIManager {

    private final AKGAuthPlugin plugin;
    private final Set<UUID> authUiActive = ConcurrentHashMap.newKeySet();

    public UIManager(AKGAuthPlugin plugin) {
        this.plugin = plugin;
    }

    public void showAuthPrompt(Player player, boolean mustRegister, boolean isBedrock) {
        authUiActive.add(player.getUniqueId());

        if (isBedrock) {
            plugin.getFormUI().showLoginForm(player, mustRegister);
        } else {
            String ui = plugin.getAkgauthConfig().getJavaUI();
            if (ui.equals("anvil")) {
                plugin.getAnvilUI().open(player, mustRegister);
            } else if (ui.equals("dialog") && plugin.getDialogUI().isAvailable()) {
                plugin.getDialogUI().showLoginDialog(player, mustRegister);
            } else {
                // fallback chat
                if (mustRegister) {
                    player.sendMessage(plugin.getLang().prefixed("freeze.register-prompt"));
                } else {
                    player.sendMessage(plugin.getLang().prefixed("freeze.login-prompt"));
                }
            }
        }
    }

    public void close(Player player) {
        authUiActive.remove(player.getUniqueId());
        plugin.getDialogUI().close(player);
        player.closeInventory();
    }

    /**
     * true jika pemain sedang dalam sesi UI auth (Anvil UI yang dibuka plugin).
     */
    public boolean isAuthUiActive(UUID uuid) {
        return authUiActive.contains(uuid);
    }

    public void cleanup() {
        // Hapus hanya UUID pemain yang sudah tidak online — jangan ganggu
        // pemain yang sedang dalam sesi auth (dialog/form terbuka).
        authUiActive.removeIf(uuid -> {
            org.bukkit.entity.Player p = plugin.getServer().getPlayer(uuid);
            return p == null || !p.isOnline();
        });
    }
}
