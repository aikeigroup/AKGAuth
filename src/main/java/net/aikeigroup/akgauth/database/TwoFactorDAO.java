package net.aikeigroup.akgauth.database;

import net.aikeigroup.akgauth.AKGAuthPlugin;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Optional;
import java.util.UUID;

/**
 * DAO tabel auth_2fa.
 */
public class TwoFactorDAO {

    private final AKGAuthPlugin plugin;

    public TwoFactorDAO(AKGAuthPlugin plugin) {
        this.plugin = plugin;
    }

    public record TwoFactorRow(UUID uuid, String secret, boolean enabled) {
    }

    public Optional<TwoFactorRow> findByUuid(UUID uuid) throws SQLException {
        String sql = "SELECT uuid, totp_secret, enabled FROM " + plugin.getDatabase().table("2fa") + " WHERE uuid = ?";
        try (Connection conn = plugin.getDatabase().getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, uuid.toString());
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    return Optional.of(new TwoFactorRow(
                            UUID.fromString(rs.getString("uuid")),
                            rs.getString("totp_secret"),
                            rs.getBoolean("enabled")
                    ));
                }
            }
        }
        return Optional.empty();
    }

    public void upsert(UUID uuid, String secret, boolean enabled) throws SQLException {
        // Hapus dulu lalu insert (sederhana, aman lintas DB)
        delete(uuid);
        String sql = "INSERT INTO " + plugin.getDatabase().table("2fa") + " (uuid, totp_secret, enabled) VALUES (?, ?, ?)";
        try (Connection conn = plugin.getDatabase().getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, uuid.toString());
            ps.setString(2, secret);
            ps.setBoolean(3, enabled);
            ps.executeUpdate();
        }
    }

    public void delete(UUID uuid) throws SQLException {
        String sql = "DELETE FROM " + plugin.getDatabase().table("2fa") + " WHERE uuid = ?";
        try (Connection conn = plugin.getDatabase().getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, uuid.toString());
            ps.executeUpdate();
        }
    }
}
