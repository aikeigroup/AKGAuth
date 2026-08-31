package net.aikeigroup.akgauth.api;

import net.aikeigroup.akgauth.AKGAuthPlugin;
import org.bukkit.Bukkit;

import java.util.UUID;

/**
 * Public API untuk plugin lain (didaftarkan via Bukkit ServicesManager).
 *
 * Cara pakai:
 * <pre>
 * RegisteredServiceProvider&lt;AuthAPI&gt; rsp =
 *     Bukkit.getServicesManager().getRegistration(AuthAPI.class);
 * if (rsp != null) {
 *     AuthAPI api = rsp.getProvider();
 *     if (api.isAuthenticated(player.getUniqueId())) { ... }
 * }
 * </pre>
 */
public class AuthAPI {

    private final AKGAuthPlugin plugin;

    public AuthAPI(AKGAuthPlugin plugin) {
        this.plugin = plugin;
    }

    public static AuthAPI get() {
        var rsp = Bukkit.getServicesManager().getRegistration(AuthAPI.class);
        return rsp == null ? null : rsp.getProvider();
    }

    public boolean isAuthenticated(UUID uuid) {
        return plugin.getAuthManager().isAuthenticated(uuid);
    }

    public boolean isRegistered(UUID uuid) {
        return plugin.getAuthManager().isRegistered(uuid);
    }

    public boolean isPremium(UUID uuid) {
        Boolean p = plugin.getAuthManager().getPremiumStatus(uuid);
        return p != null && p;
    }

    public boolean isBedrock(UUID uuid) {
        return plugin.getAuthManager().isBedrock(uuid);
    }

    public AuthStatus getStatus(UUID uuid) {
        if (isAuthenticated(uuid)) return AuthStatus.AUTHENTICATED;
        if (isRegistered(uuid)) return AuthStatus.NOT_AUTHENTICATED;
        return AuthStatus.NOT_REGISTERED;
    }

    public enum AuthStatus {
        AUTHENTICATED, NOT_AUTHENTICATED, NOT_REGISTERED
    }
}
