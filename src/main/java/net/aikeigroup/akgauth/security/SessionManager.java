package net.aikeigroup.akgauth.security;

import net.aikeigroup.akgauth.AKGAuthPlugin;
import net.aikeigroup.akgauth.database.SessionDAO;

import java.security.SecureRandom;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;

/**
 * Session / Remember-Me:
 * - token sesi terikat UUID + IP + device
 * - kebijakan single-session (kick-old | deny-new | allow-multi)
 * - auto-login hanya jika IP cocok dengan token
 */
public class SessionManager {

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String CHARS = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789";

    private final AKGAuthPlugin plugin;

    public SessionManager(AKGAuthPlugin plugin) {
        this.plugin = plugin;
    }

    public String generateToken() {
        StringBuilder sb = new StringBuilder(64);
        for (int i = 0; i < 64; i++) {
            sb.append(CHARS.charAt(RANDOM.nextInt(CHARS.length())));
        }
        return sb.toString();
    }

    /**
     * Buat sesi baru. Terapkan kebijakan single-session.
     * @return true jika sesi diizinkan (untuk deny-new).
     */
    public boolean createSession(UUID uuid, String ip, String deviceType) throws SQLException {
        if (!plugin.getAkgauthConfig().isSessionsEnabled()) return true;
        SessionDAO dao = plugin.getDatabase() != null
                ? new SessionDAO(plugin) : null;
        if (dao == null) return true;

        String policy = plugin.getAkgauthConfig().getSingleSessionPolicy();
        if (policy.equals("kick-old")) {
            dao.deleteAll(uuid);
        } else if (policy.equals("deny-new")) {
            List<SessionDAO.SessionRow> existing = dao.findByUuid(uuid);
            for (SessionDAO.SessionRow s : existing) {
                if (s.expiresAt() > System.currentTimeMillis()) {
                    return false; // sesi lama masih aktif, tolak yang baru
                }
            }
            dao.deleteExpired();
        }

        long now = System.currentTimeMillis();
        long ttlMs = plugin.getAkgauthConfig().getSessionTtlDays() * 24L * 60 * 60 * 1000;
        String token = generateToken();
        dao.insert(new SessionDAO.SessionRow(uuid, token, ip, deviceType, now, now + ttlMs));
        return true;
    }

    /**
     * Cek apakah token valid dan IP cocok (prasyarat auto-login).
     */
    public boolean validateToken(UUID uuid, String token, String ip) throws SQLException {
        if (!plugin.getAkgauthConfig().isSessionsEnabled()) return false;
        SessionDAO dao = new SessionDAO(plugin);
        return dao.hasValidToken(uuid, token, ip);
    }

    public List<SessionDAO.SessionRow> getSessions(UUID uuid) throws SQLException {
        return new SessionDAO(plugin).findByUuid(uuid);
    }

    public void revokeToken(UUID uuid, String token) throws SQLException {
        new SessionDAO(plugin).deleteToken(uuid, token);
    }

    public void revokeAll(UUID uuid) throws SQLException {
        new SessionDAO(plugin).deleteAll(uuid);
    }
}
