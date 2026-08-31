package net.aikeigroup.akgauth;

import net.aikeigroup.akgauth.commands.AdminCommands;
import net.aikeigroup.akgauth.commands.AuthCommands;
import net.aikeigroup.akgauth.core.AuthManager;
import net.aikeigroup.akgauth.core.Config;
import net.aikeigroup.akgauth.core.ConfigUpdater;
import net.aikeigroup.akgauth.core.Lang;
import net.aikeigroup.akgauth.database.Database;
import net.aikeigroup.akgauth.integration.luckperms.LuckPermsHook;
import net.aikeigroup.akgauth.integration.packetevents.PremiumDetection;
import net.aikeigroup.akgauth.security.AntiBot;
import net.aikeigroup.akgauth.security.RateLimiter;
import net.aikeigroup.akgauth.security.SessionManager;
import net.aikeigroup.akgauth.security.TwoFactorAuth;
import net.aikeigroup.akgauth.ui.DialogUI;
import net.aikeigroup.akgauth.ui.FormUI;
import net.aikeigroup.akgauth.ui.UIManager;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;

/**
 * Main plugin class.
 */
public final class AKGAuthPlugin extends JavaPlugin {

    private Config config;
    private Lang lang;
    private Database database;
    private AuthManager authManager;
    private SessionManager sessionManager;
    private RateLimiter rateLimiter;
    private AntiBot antiBot;
    private TwoFactorAuth twoFactorAuth;
    private net.aikeigroup.akgauth.security.WebhookNotifier webhookNotifier;
    private net.aikeigroup.akgauth.security.FreezeManager freezeManager;
    private LuckPermsHook luckPermsHook;
    private PremiumDetection premiumDetection;
    private net.aikeigroup.akgauth.integration.floodgate.FloodgateHook floodgateHook;
    private UIManager uiManager;
    private DialogUI dialogUI;
    private FormUI formUI;
    private net.aikeigroup.akgauth.ui.AnvilUI anvilUI;
    private AuthCommands authCommands;
    private net.aikeigroup.akgauth.dashboard.DashboardServer dashboard;
    private net.aikeigroup.akgauth.listeners.PlayerListener playerListener;

    @Override
    public void onEnable() {
        try {
            long start = System.currentTimeMillis();
            getLogger().info("Memuat AKGAuth v" + getPluginMeta().getVersion() + "...");

            // 1. Config
            saveDefaultConfig();
            new ConfigUpdater(this).run(); // auto-insert field baru + WARN utk nilai penting yg beda
            config = new Config(this);

            // 2. Language
            lang = new Lang(this);
            lang.reload();

            // 3. Database (terpisah total dari LuckPerms)
            database = new Database(this);
            database.init();

            // 4. Security modules
            sessionManager = new SessionManager(this);
            rateLimiter = new RateLimiter(this);
            antiBot = new AntiBot(this);
            twoFactorAuth = new TwoFactorAuth(this);
            webhookNotifier = new net.aikeigroup.akgauth.security.WebhookNotifier(this);
            freezeManager = new net.aikeigroup.akgauth.security.FreezeManager(this);

            // 5. Core auth
            authManager = new AuthManager(this);

            // 6. Integrations (soft-dependency, graceful)
            luckPermsHook = new LuckPermsHook(this);
            luckPermsHook.tryInit();

            floodgateHook = new net.aikeigroup.akgauth.integration.floodgate.FloodgateHook(this);

            premiumDetection = new PremiumDetection(this);
            premiumDetection.tryInit();
            premiumDetection.registerPacketListener();

            // 7. UI
            uiManager = new UIManager(this);
            dialogUI = new DialogUI(this);
            formUI = new FormUI(this);
            anvilUI = new net.aikeigroup.akgauth.ui.AnvilUI(this);

            // 8. Commands
            authCommands = new AuthCommands(this);
            authCommands.register();
            new AdminCommands(this).register();

            // 8b. Public API via ServicesManager (PRD 5.9)
            getServer().getServicesManager().register(
                    net.aikeigroup.akgauth.api.AuthAPI.class,
                    new net.aikeigroup.akgauth.api.AuthAPI(this),
                    this,
                    org.bukkit.plugin.ServicePriority.Normal);

            // 8c. PlaceholderAPI expansion (soft)
            try {
                if (getServer().getPluginManager().getPlugin("PlaceholderAPI") != null) {
                    new net.aikeigroup.akgauth.integration.placeholderapi.AkgauthExpansion(this).register();
                    getLogger().info("PlaceholderAPI expansion terdaftar (%akgauth_*%).");
                }
            } catch (Throwable t) {
                getLogger().info("PlaceholderAPI tidak tersedia — expansion dilewati (soft).");
            }

            // 8d. Dashboard REST opsional (default nonaktif — PRD 5.7)
            dashboard = new net.aikeigroup.akgauth.dashboard.DashboardServer(this);
            dashboard.tryStart();

            // 9. Listeners
            playerListener = new net.aikeigroup.akgauth.listeners.PlayerListener(this);
            getServer().getPluginManager().registerEvents(playerListener, this);

            // 10. Periodic cleanup
            startCleanupTask();

            getLogger().info("AKGAuth siap dalam " + (System.currentTimeMillis() - start) + " ms. " +
                    "Premium mode: " + config.getPremiumMode() + ", DB: " + config.getDatabaseType() +
                    ", LuckPerms: " + (luckPermsHook.isActive() ? "aktif" : "tidak terdeteksi (graceful)") +
                    ", Floodgate: " + (config.isBedrockEnabled() ? "aktif" : "nonaktif"));
        } catch (Exception e) {
            getLogger().severe("Gagal menginisialisasi AKGAuth: " + e.getMessage());
            e.printStackTrace();
            getServer().getPluginManager().disablePlugin(this);
        }
    }

    private void startCleanupTask() {
        // Bersihkan rate-limit basi, sesi kedaluwarsa, state anti-bot setiap 10 menit
        getServer().getScheduler().runTaskTimerAsynchronously(this, () -> {
            try {
                rateLimiter.cleanup();
                antiBot.cleanup();
                new net.aikeigroup.akgauth.database.SessionDAO(this).deleteExpired();
                uiManager.cleanup();
            } catch (Throwable ignored) {
            }
        }, 20L * 60 * 10, 20L * 60 * 10);
    }

    @Override
    public void onDisable() {
        if (freezeManager != null) freezeManager.clearAll();
        if (database != null) database.shutdown();
        if (premiumDetection != null) premiumDetection.shutdown();
        if (dashboard != null) dashboard.stop();
    }

    public void reloadAll() {
        reloadConfig();
        new ConfigUpdater(this).run(); // auto-insert field baru + WARN utk nilai penting yg beda
        config = new Config(this);
        lang.reload();
        premiumDetection.reload();
        authCommands.reload();
    }

    // --- Getters ---

    public Config getAkgauthConfig() {
        return config;
    }

    public Lang getLang() {
        return lang;
    }

    public Database getDatabase() {
        return database;
    }

    public AuthManager getAuthManager() {
        return authManager;
    }

    public SessionManager getSessionManager() {
        return sessionManager;
    }

    public RateLimiter getRateLimiter() {
        return rateLimiter;
    }

    public AntiBot getAntiBot() {
        return antiBot;
    }

    public TwoFactorAuth getTwoFactorAuth() {
        return twoFactorAuth;
    }

    public net.aikeigroup.akgauth.security.WebhookNotifier getWebhookNotifier() {
        return webhookNotifier;
    }

    public net.aikeigroup.akgauth.security.FreezeManager getFreezeManager() {
        return freezeManager;
    }

    public net.aikeigroup.akgauth.listeners.PlayerListener getListener() {
        return playerListener;
    }

    public AuthCommands getAuthCommands() {
        return authCommands;
    }

    public LuckPermsHook getLuckPermsHook() {
        return luckPermsHook;
    }

    public PremiumDetection getPremiumDetection() {
        return premiumDetection;
    }

    public net.aikeigroup.akgauth.integration.floodgate.FloodgateHook getFloodgateHook() {
        return floodgateHook;
    }

    public UIManager getUiManager() {
        return uiManager;
    }

    public DialogUI getDialogUI() {
        return dialogUI;
    }

    public FormUI getFormUI() {
        return formUI;
    }

    public net.aikeigroup.akgauth.ui.AnvilUI getAnvilUI() {
        return anvilUI;
    }

    public File getLangFolder() {
        return new File(getDataFolder(), "lang");
    }
}
