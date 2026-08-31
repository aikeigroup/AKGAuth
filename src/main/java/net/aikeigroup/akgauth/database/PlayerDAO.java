package net.aikeigroup.akgauth.database;

import net.aikeigroup.akgauth.AKGAuthPlugin;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * DAO tabel auth_players.
 */
public class PlayerDAO {

    private final AKGAuthPlugin plugin;

    public PlayerDAO(AKGAuthPlugin plugin) {
        this.plugin = plugin;
    }

    public record PlayerRow(UUID uuid, String username, String passwordHash,
                            boolean premium, long premiumVerifiedAt, long createdAt, long lastLogin) {
    }

    public Optional<PlayerRow> findByUuid(UUID uuid) throws SQLException {
        String sql = "SELECT uuid, username, password_hash, is_premium, premium_verified_at, created_at, last_login FROM "
                + plugin.getDatabase().table("players") + " WHERE uuid = ?";
        try (Connection conn = plugin.getDatabase().getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, uuid.toString());
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    return Optional.of(row(rs));
                }
            }
        }
        return Optional.empty();
    }

    public Optional<PlayerRow> findByUsername(String username) throws SQLException {
        // Username TIDAK unik di skema (bisa duplikat historis). Untuk operasi
        // admin (reset password dll.) kita ambil record yang paling baru
        // last_login-nya, agar tidak mengenai akun lama yang salah.
        String sql = "SELECT uuid, username, password_hash, is_premium, premium_verified_at, created_at, last_login FROM "
                + plugin.getDatabase().table("players")
                + " WHERE LOWER(username) = LOWER(?) ORDER BY last_login DESC, created_at DESC LIMIT 1";
        try (Connection conn = plugin.getDatabase().getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, username);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    return Optional.of(row(rs));
                }
            }
        }
        return Optional.empty();
    }

    public Optional<PlayerRow> findByIp(UUID uuid, String ip) throws SQLException {
        return findByUuid(uuid);
    }

    private PlayerRow row(ResultSet rs) throws SQLException {
        return new PlayerRow(
                UUID.fromString(rs.getString("uuid")),
                rs.getString("username"),
                rs.getString("password_hash"),
                rs.getBoolean("is_premium"),
                rs.getLong("premium_verified_at"),
                rs.getLong("created_at"),
                rs.getLong("last_login")
        );
    }

    public void insert(PlayerRow row) throws SQLException {
        String sql = "INSERT INTO " + plugin.getDatabase().table("players")
                + " (uuid, username, password_hash, is_premium, premium_verified_at, created_at, last_login) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?)";
        try (Connection conn = plugin.getDatabase().getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, row.uuid().toString());
            ps.setString(2, row.username());
            ps.setString(3, row.passwordHash());
            ps.setBoolean(4, row.premium());
            ps.setLong(5, row.premiumVerifiedAt());
            ps.setLong(6, row.createdAt());
            ps.setLong(7, row.lastLogin());
            ps.executeUpdate();
        }
    }

    public void updatePassword(UUID uuid, String passwordHash) throws SQLException {
        String sql = "UPDATE " + plugin.getDatabase().table("players") + " SET password_hash = ? WHERE uuid = ?";
        try (Connection conn = plugin.getDatabase().getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, passwordHash);
            ps.setString(2, uuid.toString());
            ps.executeUpdate();
        }
    }

    public void updateUsername(UUID uuid, String username) throws SQLException {
        String sql = "UPDATE " + plugin.getDatabase().table("players") + " SET username = ? WHERE uuid = ?";
        try (Connection conn = plugin.getDatabase().getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, username);
            ps.setString(2, uuid.toString());
            ps.executeUpdate();
        }
    }

    public void setPremium(UUID uuid, boolean premium, long verifiedAt) throws SQLException {
        String sql = "UPDATE " + plugin.getDatabase().table("players")
                + " SET is_premium = ?, premium_verified_at = ? WHERE uuid = ?";
        try (Connection conn = plugin.getDatabase().getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setBoolean(1, premium);
            ps.setLong(2, verifiedAt);
            ps.setString(3, uuid.toString());
            ps.executeUpdate();
        }
    }

    public void touchLogin(UUID uuid, String username, long now) throws SQLException {
        String sql = "UPDATE " + plugin.getDatabase().table("players")
                + " SET last_login = ?, username = ? WHERE uuid = ?";
        try (Connection conn = plugin.getDatabase().getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, now);
            ps.setString(2, username);
            ps.setString(3, uuid.toString());
            ps.executeUpdate();
        }
    }

    public void delete(UUID uuid) throws SQLException {
        try (Connection conn = plugin.getDatabase().getConnection();
             PreparedStatement ps = conn.prepareStatement("DELETE FROM " + plugin.getDatabase().table("players") + " WHERE uuid = ?")) {
            ps.setString(1, uuid.toString());
            ps.executeUpdate();
        }
    }

    public int countByIp(String ip) throws SQLException {
        // Estimasi: jumlah akun dengan last_login dari IP tersebut (via logs)
        String sql = "SELECT COUNT(DISTINCT uuid) FROM " + plugin.getDatabase().table("login_logs")
                + " WHERE ip = ? AND result = 'SUCCESS'";
        try (Connection conn = plugin.getDatabase().getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, ip);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) return rs.getInt(1);
            }
        }
        return 0;
    }
}
