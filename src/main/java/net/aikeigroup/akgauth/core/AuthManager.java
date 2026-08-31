package net.aikeigroup.akgauth.core;

import net.aikeigroup.akgauth.AKGAuthPlugin;
import net.aikeigroup.akgauth.auth.PasswordHasher;
import net.aikeigroup.akgauth.database.BedrockLinkDAO;
import net.aikeigroup.akgauth.database.LogDAO;
import net.aikeigroup.akgauth.database.PlayerDAO;
import net.aikeigroup.akgauth.database.SessionDAO;
import net.aikeigroup.akgauth.integration.luckperms.LuckPermsHook;
import net.aikeigroup.akgauth.security.SessionManager;
import net.aikeigroup.akgauth.security.TwoFactorAuth;
import org.bukkit.entity.Player;

import java.sql.SQLException;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Inti logika autentikasi:
 *  - status autentikasi per pemain (in-memory, di-reset setiap PlayerJoinEvent — PRD 13.5)
 *  - register / login / premium auto-login
 *  - integrasi LuckPerms pasca-autentikasi (async loadUser)
 *  - pencatatan audit log
 */
public class AuthManager {

    public enum AuthResult {
        SUCCESS, WRONG_PASSWORD, NOT_REGISTERED, LOCKED, DELAYED, TWOFA_REQUIRED, WRONG_2FA, ERROR
    }

    private final AKGAuthPlugin plugin;
    private final PasswordHasher hasher;
    private final PlayerDAO playerDAO;
    private final LogDAO logDAO;
    private final BedrockLinkDAO bedrockLinkDAO;
    private final Map<UUID, Boolean> authenticated = new ConcurrentHashMap<>();
    private final Map<UUID, Boolean> bedrockPlayers = new ConcurrentHashMap<>();
    private final Map<UUID, Boolean> premiumStatus = new ConcurrentHashMap<>();

    public AuthManager(AKGAuthPlugin plugin) {
        this.plugin = plugin;
        this.hasher = new PasswordHasher(plugin);
        this.playerDAO = new PlayerDAO(plugin);
        this.logDAO = new LogDAO(plugin);
        this.bedrockLinkDAO = new BedrockLinkDAO(plugin);
    }

    public PasswordHasher getHasher() {
        return hasher;
    }

    // ---------- Status ----------

    public boolean isAuthenticated(UUID uuid) {
        return authenticated.getOrDefault(uuid, false);
    }

    public boolean isRegistered(UUID uuid) {
        try {
            return playerDAO.findByUuid(uuid).map(p -> p.passwordHash() != null).orElse(false);
        } catch (SQLException e) {
            return false;
        }
    }

    public boolean isBedrock(UUID uuid) {
        return bedrockPlayers.getOrDefault(uuid, false);
    }

    public void setBedrock(UUID uuid, boolean bedrock) {
        bedrockPlayers.put(uuid, bedrock);
    }

    public Boolean getPremiumStatus(UUID uuid) {
        return premiumStatus.get(uuid);
    }

    public void setPremiumStatus(UUID uuid, boolean premium) {
        premiumStatus.put(uuid, premium);
    }

    /**
     * Wajib dipanggil di PlayerJoinEvent: setiap join baru dianggap BELUM terautentikasi
     * (PRD 13.5 aturan 1 — status tidak boleh diwariskan lintas koneksi).
     */
    public void resetForJoin(UUID uuid) {
        authenticated.remove(uuid);
        bedrockPlayers.remove(uuid);
        premiumStatus.remove(uuid);
    }

    public void markAuthenticated(UUID uuid) {
        authenticated.put(uuid, true);
    }

    public void invalidate(UUID uuid) {
        authenticated.remove(uuid);
    }

    // ---------- Register ----------

    /**
     * @return true jika sukses.
     */
    public boolean register(UUID uuid, String username, String password, boolean premium, String ip, String device) {
        try {
            if (playerDAO.findByUuid(uuid).isPresent()) return false;

            long now = System.currentTimeMillis();
            playerDAO.insert(new PlayerDAO.PlayerRow(
                    uuid, username, hasher.hash(password), premium,
                    premium ? now : 0, now, now));
            logDAO.insert(uuid, username, ip, now, "SUCCESS", device);
            authenticated.put(uuid, true);
            premiumStatus.put(uuid, premium);

            // event API
            plugin.getServer().getPluginManager().callEvent(
                    new net.aikeigroup.akgauth.api.events.PlayerRegisterEvent(plugin.getServer().getPlayer(uuid), premium));

            // Graceful LuckPerms: grup default (read-only via API, async loadUser)
            LuckPermsHook lp = plugin.getLuckPermsHook();
            if (lp != null && lp.isActive()) {
                String group = plugin.getAkgauthConfig().getLuckPermsDefaultGroup();
                if (!group.isEmpty()) {
                    lp.setPrimaryGroup(uuid, group);
                }
            }
            return true;
        } catch (SQLException e) {
            plugin.getLogger().severe("Gagal register " + username + ": " + e.getMessage());
            return false;
        }
    }

    // ---------- Login ----------

    public AuthResult login(UUID uuid, String username, String password, String twoFactorCode, String ip, String device) {
        try {
            java.util.Optional<PlayerDAO.PlayerRow> opt = playerDAO.findByUuid(uuid);
            if (opt.isEmpty() || opt.get().passwordHash() == null) {
                logDAO.insert(uuid, username, ip, System.currentTimeMillis(), "FAIL", device);
                return AuthResult.NOT_REGISTERED;
            }
            PlayerDAO.PlayerRow row = opt.get();

            // rate-limit
            long delay = plugin.getRateLimiter().check(uuid, ip);
            if (delay < 0) {
                return AuthResult.LOCKED;
            }
            if (delay > 0) {
                return AuthResult.DELAYED;
            }

            if (!hasher.verify(password, row.passwordHash())) {
                plugin.getRateLimiter().recordFailure(uuid, ip);
                logDAO.insert(uuid, username, ip, System.currentTimeMillis(), "FAIL", device);
                return AuthResult.WRONG_PASSWORD;
            }

            // 2FA
            TwoFactorAuth tfa = plugin.getTwoFactorAuth();
            if (tfa.isEnabledFor(uuid)) {
                if (twoFactorCode == null || !tfa.verifyCode(uuid, twoFactorCode)) {
                    logDAO.insert(uuid, username, ip, System.currentTimeMillis(), "FAIL_2FA", device);
                    return AuthResult.WRONG_2FA;
                }
            }

            // sukses
            long now = System.currentTimeMillis();
            playerDAO.touchLogin(uuid, username, now);
            plugin.getRateLimiter().recordSuccess(uuid, ip);

            SessionManager sm = plugin.getSessionManager();
            boolean sessionOk = sm.createSession(uuid, ip, device);
            if (!sessionOk) {
                return AuthResult.ERROR; // deny-new policy
            }

            logDAO.insert(uuid, username, ip, now, "SUCCESS", device);
            authenticated.put(uuid, true);
            premiumStatus.put(uuid, row.premium());

            Player player = plugin.getServer().getPlayer(uuid);
            plugin.getServer().getPluginManager().callEvent(
                    new net.aikeigroup.akgauth.api.events.PlayerAuthenticatedEvent(player, row.premium()));

            // LuckPerms premium group (async — PRD 12.11)
            if (row.premium()) {
                String premiumGroup = plugin.getAkgauthConfig().getLuckPermsPremiumGroup();
                LuckPermsHook lp = plugin.getLuckPermsHook();
                if (lp != null && lp.isActive() && !premiumGroup.isEmpty()) {
                    lp.setPrimaryGroup(uuid, premiumGroup);
                }
            }
            return AuthResult.SUCCESS;
        } catch (SQLException e) {
            plugin.getLogger().severe("Gagal login " + username + ": " + e.getMessage());
            return AuthResult.ERROR;
        }
    }

    // ---------- Premium auto-login ----------

    /**
     * Auto-login untuk pemain premium yang terverifikasi (kriptografis atau trust).
     */
    public boolean autoLoginPremium(UUID uuid, String username, String ip, String device) {
        try {
            long now = System.currentTimeMillis();
            java.util.Optional<PlayerDAO.PlayerRow> opt = playerDAO.findByUuid(uuid);
            if (opt.isEmpty()) {
                playerDAO.insert(new PlayerDAO.PlayerRow(uuid, username, null, true, now, now, now));
            } else {
                playerDAO.touchLogin(uuid, username, now);
                playerDAO.setPremium(uuid, true, now);
            }
            plugin.getSessionManager().createSession(uuid, ip, device);
            logDAO.insert(uuid, username, ip, now, "SUCCESS", device);
            authenticated.put(uuid, true);
            premiumStatus.put(uuid, true);

            Player player = plugin.getServer().getPlayer(uuid);
            plugin.getServer().getPluginManager().callEvent(
                    new net.aikeigroup.akgauth.api.events.PlayerAuthenticatedEvent(player, true));
            return true;
        } catch (SQLException e) {
            plugin.getLogger().severe("Gagal auto-login premium " + username + ": " + e.getMessage());
            return false;
        }
    }

    // ---------- Bedrock ----------

    public boolean isBedrockLinked(UUID bedrockUuid) {
        try {
            return bedrockLinkDAO.findByBedrock(bedrockUuid).isPresent();
        } catch (SQLException e) {
            return false;
        }
    }

    public UUID getLinkedJavaUuid(UUID bedrockUuid) {
        try {
            return bedrockLinkDAO.findByBedrock(bedrockUuid).map(BedrockLinkDAO.LinkRow::javaUuid).orElse(null);
        } catch (SQLException e) {
            return null;
        }
    }

    public boolean linkBedrock(UUID bedrockUuid, UUID javaUuid) {
        try {
            bedrockLinkDAO.insert(bedrockUuid, javaUuid, System.currentTimeMillis());
            // juga tautkan di level Floodgate agar terlihat plugin lain
            var fg = plugin.getFloodgateHook();
            if (fg != null && fg.isAvailable()) {
                fg.linkPlayer(bedrockUuid, javaUuid);
            }
            plugin.getServer().getPluginManager().callEvent(
                    new net.aikeigroup.akgauth.api.events.BedrockLinkEvent(
                            plugin.getServer().getPlayer(javaUuid), plugin.getServer().getPlayer(bedrockUuid)));
            return true;
        } catch (SQLException e) {
            plugin.getLogger().severe("Gagal link Bedrock: " + e.getMessage());
            return false;
        }
    }

    // ---------- Sesi ----------

    /**
     * Validasi "remember me" — wajib IP cocok (PRD 13.4 & 13.5).
     */
    public boolean validateSession(UUID uuid, String ip) {
        try {
            // cek apakah ada sesi valid untuk IP ini
            for (SessionDAO.SessionRow s : plugin.getSessionManager().getSessions(uuid)) {
                if (s.ip().equals(ip) && s.expiresAt() > System.currentTimeMillis()) {
                    return true;
                }
            }
            return false;
        } catch (SQLException e) {
            return false;
        }
    }

    // ---------- Log ----------

    public LogDAO getLogDAO() {
        return logDAO;
    }

    public PlayerDAO getPlayerDAO() {
        return playerDAO;
    }
}
