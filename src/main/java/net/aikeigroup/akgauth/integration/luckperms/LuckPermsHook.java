package net.aikeigroup.akgauth.integration.luckperms;

import net.aikeigroup.akgauth.AKGAuthPlugin;
import net.luckperms.api.LuckPerms;
import net.luckperms.api.model.user.User;
import net.luckperms.api.node.Node;
import org.bukkit.Bukkit;
import org.bukkit.plugin.RegisteredServiceProvider;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Integrasi LuckPerms — READ-ONLY lewat API resmi (soft-dependency).
 * Prinsip zero-conflict (PRD 5.5):
 *  - Tidak pernah query tabel luckperms_*.
 *  - Semua interaksi lewat ServicesManager + API.
 *  - loadUser() dipanggil async (PRD 12.11) sebelum setPrimaryGroup / getPrimaryGroup.
 */
public class LuckPermsHook {

    private final AKGAuthPlugin plugin;
    private LuckPerms luckPerms;
    private boolean active = false;

    public LuckPermsHook(AKGAuthPlugin plugin) {
        this.plugin = plugin;
    }

    public void tryInit() {
        try {
            RegisteredServiceProvider<LuckPerms> provider =
                    Bukkit.getServicesManager().getRegistration(LuckPerms.class);
            if (provider != null) {
                luckPerms = provider.getProvider();
                active = true;
                plugin.getLogger().info("LuckPerms terdeteksi (integrasi grup read-only aktif).");
            } else {
                plugin.getLogger().info("LuckPerms tidak terdeteksi — fitur grup otomatis dinonaktifkan (graceful).");
            }
        } catch (Throwable t) {
            active = false;
            plugin.getLogger().info("LuckPerms tidak tersedia — graceful degradation.");
        }
    }

    public boolean isActive() {
        return active;
    }

    /**
     * Beri grup utama ke pemain setelah register/verifikasi premium (async loadUser).
     */
    public CompletableFuture<Boolean> setPrimaryGroup(UUID uuid, String group) {
        if (!active) return CompletableFuture.completedFuture(false);
        return luckPerms.getUserManager().loadUser(uuid).thenApply(user -> {
            if (user == null) return false;
            try {
                user.setPrimaryGroup(group);
                luckPerms.getUserManager().saveUser(user).join();
                return true;
            } catch (Throwable t) {
                plugin.getLogger().warning("Gagal set grup " + group + " untuk " + uuid + ": " + t.getMessage());
                return false;
            }
        }).exceptionally(t -> false);
    }

    public CompletableFuture<String> getPrimaryGroup(UUID uuid) {
        if (!active) return CompletableFuture.completedFuture(null);
        return luckPerms.getUserManager().loadUser(uuid).thenApply(user ->
                user == null ? null : user.getPrimaryGroup());
    }

    /**
     * Tambah permission/node ke pemain (async, read-only via API).
     */
    public CompletableFuture<Boolean> addPermission(UUID uuid, String permission) {
        if (!active) return CompletableFuture.completedFuture(false);
        return luckPerms.getUserManager().loadUser(uuid).thenApply(user -> {
            if (user == null) return false;
            try {
                user.data().add(Node.builder(permission).build());
                luckPerms.getUserManager().saveUser(user).join();
                return true;
            } catch (Throwable t) {
                return false;
            }
        }).exceptionally(t -> false);
    }

    public void shutdown() {
        luckPerms = null;
        active = false;
    }
}
