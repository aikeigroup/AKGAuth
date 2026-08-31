package net.aikeigroup.akgauth.database;

import net.aikeigroup.akgauth.AKGAuthPlugin;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * DAO tabel auth_sessions.
 */
public class SessionDAO {

    private final AKGAuthPlugin plugin;

    public SessionDAO(AKGAuthPlugin plugin) {
        this.plugin = plugin;
    }

    public record SessionRow(UUID uuid, String token, String ip, String deviceType, long createdAt, long expiresAt) {
    }

    public void insert(SessionRow row) throws SQLException {
        String sql = "INSERT INTO " + plugin.getDatabase().table("sessions")
                + " (uuid, token, ip, device_type, created_at, expires_at) VALUES (?, ?, ?, ?, ?, ?)";
        try (Connection conn = plugin.getDatabase().getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, row.uuid().toString());
            ps.setString(2, row.token());
            ps.setString(3, row.ip());
            ps.setString(4, row.deviceType());
            ps.setLong(5, row.createdAt());
            ps.setLong(6, row.expiresAt());
            ps.executeUpdate();
        }
    }

    public List<SessionRow> findByUuid(UUID uuid) throws SQLException {
        List<SessionRow> list = new ArrayList<>();
        String sql = "SELECT uuid, token, ip, device_type, created_at, expires_at FROM "
                + plugin.getDatabase().table("sessions") + " WHERE uuid = ? ORDER BY created_at DESC";
        try (Connection conn = plugin.getDatabase().getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, uuid.toString());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    list.add(new SessionRow(
                            UUID.fromString(rs.getString("uuid")),
                            rs.getString("token"),
                            rs.getString("ip"),
                            rs.getString("device_type"),
                            rs.getLong("created_at"),
                            rs.getLong("expires_at")
                    ));
                }
            }
        }
        return list;
    }

    public boolean hasValidToken(UUID uuid, String token, String ip) throws SQLException {
        String sql = "SELECT expires_at FROM " + plugin.getDatabase().table("sessions")
                + " WHERE uuid = ? AND token = ? AND ip = ?";
        try (Connection conn = plugin.getDatabase().getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, uuid.toString());
            ps.setString(2, token);
            ps.setString(3, ip);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    return rs.getLong("expires_at") > System.currentTimeMillis();
                }
            }
        }
        return false;
    }

    public void deleteToken(UUID uuid, String token) throws SQLException {
        String sql = "DELETE FROM " + plugin.getDatabase().table("sessions") + " WHERE uuid = ? AND token = ?";
        try (Connection conn = plugin.getDatabase().getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, uuid.toString());
            ps.setString(2, token);
            ps.executeUpdate();
        }
    }

    public void deleteAll(UUID uuid) throws SQLException {
        String sql = "DELETE FROM " + plugin.getDatabase().table("sessions") + " WHERE uuid = ?";
        try (Connection conn = plugin.getDatabase().getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, uuid.toString());
            ps.executeUpdate();
        }
    }

    public void deleteExpired() throws SQLException {
        String sql = "DELETE FROM " + plugin.getDatabase().table("sessions") + " WHERE expires_at < ?";
        try (Connection conn = plugin.getDatabase().getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, System.currentTimeMillis());
            ps.executeUpdate();
        }
    }
}
