package net.aikeigroup.akgauth.ui;

import net.aikeigroup.akgauth.AKGAuthPlugin;
import net.aikeigroup.akgauth.core.Lang;
import org.bukkit.entity.Player;

import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Mengatur UI login/register:
 *  - Java Edition: Paper Dialog API (native) -> fallback Anvil GUI -> fallback chat
 *  - Bedrock: Form API (Cumulus via Geyser/Floodgate)
 */
public class UIManager {

    private final AKGAuthPlugin plugin;
    private final ConcurrentHashMap<UUID, Long> lastPrompt = new ConcurrentHashMap<>();

    public UIManager(AKGAuthPlugin plugin) {
        this.plugin = plugin;
    }

    public void showAuthPrompt(Player player, boolean mustRegister, boolean isBedrock) {
        Lang lang = plugin.getLang();
        lastPrompt.put(player.getUniqueId(), System.currentTimeMillis());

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
                    player.sendMessage(lang.prefixed("freeze.register-prompt"));
                } else {
                    player.sendMessage(lang.prefixed("freeze.login-prompt"));
                }
            }
        }
    }

    public void close(Player player) {
        lastPrompt.remove(player.getUniqueId());
        plugin.getDialogUI().close(player);
        player.closeInventory();
    }

    public boolean wasPromptedRecently(UUID uuid) {
        Long t = lastPrompt.get(uuid);
        return t != null && System.currentTimeMillis() - t < 5000;
    }

    public void cleanup() {
        lastPrompt.clear();
    }
}
