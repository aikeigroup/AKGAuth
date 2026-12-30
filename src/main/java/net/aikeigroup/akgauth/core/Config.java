package net.aikeigroup.akgauth.core;

import net.aikeigroup.akgauth.AKGAuthPlugin;
import org.bukkit.configuration.file.FileConfiguration;

import java.util.List;

/**
 * Wrapper baca config.yml dengan nilai default.
 */
public class Config {

    private final AKGAuthPlugin plugin;
    private final FileConfiguration c;

    public Config(AKGAuthPlugin plugin) {
        this.plugin = plugin;
        this.c = plugin.getConfig();
    }

    public String getLanguage() {
        return c.getString("language", "id");
    }

    // --- Database ---
    public String getDatabaseType() {
        return c.getString("database.type", "sqlite").toLowerCase();
    }

    public String getDbHost() {
        return c.getString("database.host", "localhost");
    }

    public int getDbPort() {
        return c.getInt("database.port", 3306);
    }

    public String getDbName() {
        return c.getString("database.name", "akgauth");
    }

    public String getDbUser() {
        return c.getString("database.username", "root");
    }

    public String getDbPassword() {
        return c.getString("database.password", "");
    }

    public String getTablePrefix() {
        return c.getString("database.table-prefix", "auth_");
    }

    public int getPoolMaxSize() {
        return c.getInt("database.pool.maximum-pool-size", 8);
    }

    public int getPoolMinIdle() {
        return c.getInt("database.pool.minimum-idle", 1);
    }

    public int getPoolConnectionTimeoutMs() {
        return c.getInt("database.pool.connection-timeout-ms", 5000);
    }

    public int getPoolMaxLifetimeMs() {
        return c.getInt("database.pool.max-lifetime-ms", 1800000);
    }

    // --- Security ---
    public int getPasswordMinLength() {
        return c.getInt("security.password-min-length", 6);
    }

    public int getPasswordMaxLength() {
        return c.getInt("security.password-max-length", 64);
    }

    public String getPasswordHash() {
        return c.getString("security.password-hash", "argon2id").toLowerCase();
    }

    public int getBcryptStrength() {
        return c.getInt("security.bcrypt-strength", 10);
    }

    public int getAuthTimeoutSeconds() {
        return c.getInt("security.auth-timeout-seconds", 90);
    }

    public int getReconnectGraceSeconds() {
        return c.getInt("security.reconnect-grace-seconds", 60);
    }

    public int getRateLimitMaxFailures() {
        return c.getInt("security.rate-limit.max-failures", 5);
    }

    public int getRateLimitDelayBaseSeconds() {
        return c.getInt("security.rate-limit.delay-base-seconds", 1);
    }

    public int getRateLimitLockoutMinutes() {
        return c.getInt("security.rate-limit.lockout-minutes", 10);
    }

    public int getAttackThreshold() {
        return c.getInt("security.rate-limit.attack-threshold", 3);
    }

    public int getAttackWindowMinutes() {
        return c.getInt("security.rate-limit.attack-window-minutes", 60);
    }

    // --- AntiBot ---
    public boolean isAntiBotEnabled() {
        return c.getBoolean("security.anti-bot.enabled", true);
    }

    public int getAntiBotMaxJoins() {
        return c.getInt("security.anti-bot.max-joins", 20);
    }

    public int getAntiBotWindowSeconds() {
        return c.getInt("security.anti-bot.window-seconds", 10);
    }

    public int getAntiBotCooldownSeconds() {
        return c.getInt("security.anti-bot.cooldown-seconds", 120);
    }

    public int getMaxAccountsPerIp() {
        return c.getInt("security.anti-bot.max-accounts-per-ip", 3);
    }

    @SuppressWarnings("unchecked")
    public List<String> getIpWhitelist() {
        return (List<String>) c.getList("security.anti-bot.ip-whitelist", List.of());
    }

    // --- Premium detection ---
    public String getPremiumMode() {
        return c.getString("premium-detection.mode", "offline").toLowerCase();
    }

    public int getPremiumCacheMinutes() {
        return c.getInt("premium-detection.cache-minutes", 1440);
    }

    public int getPremiumHttpTimeoutMs() {
        return c.getInt("premium-detection.http-timeout-ms", 4000);
    }

    public boolean isAutoRegisterPremium() {
        return c.getBoolean("premium-detection.auto-register-premium", false);
    }

    // --- Sessions ---
    public boolean isSessionsEnabled() {
        return c.getBoolean("sessions.enabled", true);
    }

    public int getSessionTtlDays() {
        return c.getInt("sessions.token-ttl-days", 7);
    }

    public String getSingleSessionPolicy() {
        return c.getString("sessions.single-session-policy", "kick-old").toLowerCase();
    }

    // --- 2FA ---
    public boolean is2faEnabled() {
        return c.getBoolean("2fa.enabled", true);
    }

    public String get2faIssuer() {
        return c.getString("2fa.issuer", "AKGAuth");
    }

    // --- Bedrock ---
    public boolean isBedrockEnabled() {
        return c.getBoolean("bedrock.enabled", true);
    }

    public boolean isBedrockAutoAuthenticate() {
        return c.getBoolean("bedrock.auto-authenticate", true);
    }

    public boolean isAccountLinkingAllowed() {
        return c.getBoolean("bedrock.allow-account-linking", true);
    }

    // --- Premium options ---
    public boolean isPremiumEnabled() {
        return c.getBoolean("premium.enabled", true);
    }

    public boolean isAllowBackupPassword() {
        return c.getBoolean("premium.allow-backup-password", true);
    }

    // --- LuckPerms integration (read-only) ---
    public String getLuckPermsDefaultGroup() {
        return c.getString("luckperms.default-group", "");
    }

    public String getLuckPermsPremiumGroup() {
        return c.getString("luckperms.premium-group", "");
    }

    // --- Commands ---
    public boolean isAllowSelfUnregister() {
        return c.getBoolean("commands.allow-self-unregister", true);
    }

    public boolean isRequireConfirm() {
        return c.getBoolean("commands.require-confirm", true);
    }

    // --- Dialogs ---
    public String getJavaUI() {
        return c.getString("dialogs.java-ui", "dialog").toLowerCase();
    }

    public int getDialogTimeoutSeconds() {
        return c.getInt("dialogs.dialog-timeout-seconds", 60);
    }

    // --- Webhook ---
    public boolean isWebhookEnabled() {
        return c.getBoolean("webhook.enabled", false);
    }

    public String getWebhookUrl() {
        return c.getString("webhook.url", "");
    }

    // --- Auto-Update ---
    public boolean isAutoUpdateEnabled() {
        return c.getBoolean("auto-update.enabled", true);
    }

    public boolean isAutoUpdateDownload() {
        return c.getBoolean("auto-update.auto-download", false);
    }

    public boolean isAutoUpdateNotifyAdmins() {
        return c.getBoolean("auto-update.notify-admins", true);
    }

    public int getAutoUpdateCheckIntervalHours() {
        return c.getInt("auto-update.check-interval-hours", 12);
    }

    public String getAutoUpdateGithubRepo() {
        return c.getString("auto-update.github-repo", "aikeigroup/AKGAuth");
    }

    // --- Generic helpers (untuk ekstensi dari plugin lain / nilai tambahan) ---
    public String getString(String path, String def) {
        return c.getString(path, def);
    }

    public int getInt(String path, int def) {
        return c.getInt(path, def);
    }

    public boolean getBoolean(String path, boolean def) {
        return c.getBoolean(path, def);
    }
}
