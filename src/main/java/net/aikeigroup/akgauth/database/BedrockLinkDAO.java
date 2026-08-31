package net.aikeigroup.akgauth.database;

import net.aikeigroup.akgauth.AKGAuthPlugin;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Optional;
import java.util.UUID;

/**
 * DAO tabel auth_bedrock_links (account linking Bedrock <-> Java).
 */
public class BedrockLinkDAO {

    private final AKGAuthPlugin plugin;

    public BedrockLinkDAO(AKGAuthPlugin plugin) {
        this.plugin = plugin;
    }

    public record LinkRow(UUID bedrockUuid, UUID javaUuid, long linkedAt) {
    }

    public void insert(UUID bedrockUuid, UUID javaUuid, long linkedAt) throws SQLException {
        String sql = "INSERT INTO " + plugin.getDatabase().table("bedrock_links")
                + " (bedrock_uuid, java_uuid, linked_at) VALUES (?, ?, ?)";
        try (Connection conn = plugin.getDatabase().getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, bedrockUuid.toString());
            ps.setString(2, javaUuid.toString());
            ps.setLong(3, linkedAt);
            ps.executeUpdate();
        }
    }

    public Optional<LinkRow> findByBedrock(UUID bedrockUuid) throws SQLException {
        String sql = "SELECT bedrock_uuid, java_uuid, linked_at FROM "
                + plugin.getDatabase().table("bedrock_links") + " WHERE bedrock_uuid = ?";
        try (Connection conn = plugin.getDatabase().getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, bedrockUuid.toString());
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    return Optional.of(new LinkRow(
                            UUID.fromString(rs.getString("bedrock_uuid")),
                            UUID.fromString(rs.getString("java_uuid")),
                            rs.getLong("linked_at")
                    ));
                }
            }
        }
        return Optional.empty();
    }

    public void deleteByBedrock(UUID bedrockUuid) throws SQLException {
        String sql = "DELETE FROM " + plugin.getDatabase().table("bedrock_links") + " WHERE bedrock_uuid = ?";
        try (Connection conn = plugin.getDatabase().getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, bedrockUuid.toString());
            ps.executeUpdate();
        }
    }
}
