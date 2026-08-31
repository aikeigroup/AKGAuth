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
 * DAO tabel auth_login_logs.
 */
public class LogDAO {

    private final AKGAuthPlugin plugin;

    public LogDAO(AKGAuthPlugin plugin) {
        this.plugin = plugin;
    }

    public record LogRow(long id, UUID uuid, String username, String ip, long timestamp, String result, String deviceType) {
    }

    public void insert(UUID uuid, String username, String ip, long timestamp, String result, String deviceType) throws SQLException {
        String sql = "INSERT INTO " + plugin.getDatabase().table("login_logs")
                + " (uuid, username, ip, timestamp, result, device_type) VALUES (?, ?, ?, ?, ?, ?)";
        try (Connection conn = plugin.getDatabase().getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, uuid == null ? null : uuid.toString());
            ps.setString(2, username);
            ps.setString(3, ip);
            ps.setLong(4, timestamp);
            ps.setString(5, result);
            ps.setString(6, deviceType);
            ps.executeUpdate();
        }
    }

    public List<LogRow> findByUuid(UUID uuid, int limit) throws SQLException {
        List<LogRow> list = new ArrayList<>();
        String sql = "SELECT id, uuid, username, ip, timestamp, result, device_type FROM "
                + plugin.getDatabase().table("login_logs") + " WHERE uuid = ? ORDER BY timestamp DESC LIMIT ?";
        try (Connection conn = plugin.getDatabase().getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, uuid.toString());
            ps.setInt(2, limit);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    list.add(row(rs));
                }
            }
        }
        return list;
    }

    public List<LogRow> findByUsername(String username, int limit) throws SQLException {
        List<LogRow> list = new ArrayList<>();
        String sql = "SELECT id, uuid, username, ip, timestamp, result, device_type FROM "
                + plugin.getDatabase().table("login_logs") + " WHERE LOWER(username) = LOWER(?) ORDER BY timestamp DESC LIMIT ?";
        try (Connection conn = plugin.getDatabase().getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, username);
            ps.setInt(2, limit);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    list.add(row(rs));
                }
            }
        }
        return list;
    }

    public List<LogRow> recentByIp(String ip, long since) throws SQLException {
        List<LogRow> list = new ArrayList<>();
        String sql = "SELECT id, uuid, username, ip, timestamp, result, device_type FROM "
                + plugin.getDatabase().table("login_logs") + " WHERE ip = ? AND timestamp >= ? ORDER BY timestamp DESC";
        try (Connection conn = plugin.getDatabase().getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, ip);
            ps.setLong(2, since);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    list.add(row(rs));
                }
            }
        }
        return list;
    }

    private LogRow row(ResultSet rs) throws SQLException {
        String uuidStr = rs.getString("uuid");
        return new LogRow(
                rs.getLong("id"),
                uuidStr == null ? null : UUID.fromString(uuidStr),
                rs.getString("username"),
                rs.getString("ip"),
                rs.getLong("timestamp"),
                rs.getString("result"),
                rs.getString("device_type")
        );
    }
}
