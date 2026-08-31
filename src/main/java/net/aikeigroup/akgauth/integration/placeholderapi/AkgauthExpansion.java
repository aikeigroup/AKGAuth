package net.aikeigroup.akgauth.integration.placeholderapi;

import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import net.aikeigroup.akgauth.AKGAuthPlugin;
import net.aikeigroup.akgauth.core.AuthManager;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

/**
 * PlaceholderAPI expansion (opsional):
 *  - %akgauth_status%  -> AUTHENTICATED | NOT_AUTHENTICATED | REGISTERED | NOT_REGISTERED
 *  - %akgauth_type%    -> premium | cracked | bedrock | unknown
 *  - %akgauth_premium% -> true/false
 */
public class AkgauthExpansion extends PlaceholderExpansion {

    private final AKGAuthPlugin plugin;

    public AkgauthExpansion(AKGAuthPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public @NotNull String getIdentifier() {
        return "akgauth";
    }

    @Override
    public @NotNull String getAuthor() {
        return "aikeigroup";
    }

    @Override
    public @NotNull String getVersion() {
        return "1.0.0";
    }

    @Override
    public boolean persist() {
        return true;
    }

    @Override
    public String onPlaceholderRequest(Player player, @NotNull String params) {
        if (player == null) return "";
        AuthManager am = plugin.getAuthManager();
        if (params.equalsIgnoreCase("status")) {
            if (am.isAuthenticated(player.getUniqueId())) return "AUTHENTICATED";
            if (am.isRegistered(player.getUniqueId())) return "NOT_AUTHENTICATED";
            return "NOT_REGISTERED";
        }
        if (params.equalsIgnoreCase("type")) {
            if (am.isBedrock(player.getUniqueId())) return "bedrock";
            Boolean premium = am.getPremiumStatus(player.getUniqueId());
            if (premium != null && premium) return "premium";
            if (am.isRegistered(player.getUniqueId())) return "cracked";
            return "unknown";
        }
        if (params.equalsIgnoreCase("premium")) {
            Boolean premium = am.getPremiumStatus(player.getUniqueId());
            return premium != null && premium ? "true" : "false";
        }
        return null;
    }
}
