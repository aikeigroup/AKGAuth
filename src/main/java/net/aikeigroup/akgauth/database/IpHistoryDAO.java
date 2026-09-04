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
 * DAO untuk tabel auth_ip_history (pelacakan histori IP & deteksi akun alt permanen).
 * Data disimpan selamanya di database untuk kebutuhan audit, investigasi admin,
 * dan penegakan batas akun per-IP yang persisten.
 */
public class IpHistoryDAO {

    private final AKGAuthPlugin plugin;

    public IpHistoryDAO(AKGAuthPlugin plugin) {
        this.plugin = plugin;
    }

    public record IpHistoryRow(long id, UUID uuid, String username, String ip,
                               long firstSeen, long lastSeen, int loginCount) {
    }

    public record AltAccount(UUID uuid, String username, String sharedIp, long lastSeen) {
    }

    /**
     * Catat atau perbarui histori IP saat login atau register berhasil.
     * Jika kombinasi UUID + IP sudah ada, update last_seen, login_count, dan username terbaru.
     * Jika belum ada, buat baris baru.
     */
    public void recordLogin(UUID uuid, String username, String ip) throws SQLException {
        if (uuid == null || ip == null || ip.isBlank() || ip.equals("unknown")) return;
        String table = plugin.getDatabase().table("ip_history");
        long now = System.currentTimeMillis();

        String selectSql = "SELECT id, login_count FROM " + table + " WHERE uuid = ? AND ip = ?";
        String updateSql = "UPDATE " + table + " SET username = ?, last_seen = ?, login_count = ? WHERE id = ?";
        String insertSql = "INSERT INTO " + table + " (uuid, username, ip, first_seen, last_seen, login_count) "
                + "VALUES (?, ?, ?, ?, ?, 1)";

        try (Connection conn = plugin.getDatabase().getConnection()) {
            long existingId = -1;
            int currentCount = 0;
            try (PreparedStatement psSelect = conn.prepareStatement(selectSql)) {
                psSelect.setString(1, uuid.toString());
                psSelect.setString(2, ip);
                try (ResultSet rs = psSelect.executeQuery()) {
                    if (rs.next()) {
                        existingId = rs.getLong(1);
                        currentCount = rs.getInt(2);
                    }
                }
            }

            if (existingId > 0) {
                try (PreparedStatement psUpdate = conn.prepareStatement(updateSql)) {
                    psUpdate.setString(1, username);
                    psUpdate.setLong(2, now);
                    psUpdate.setInt(3, currentCount + 1);
                    psUpdate.setLong(4, existingId);
                    psUpdate.executeUpdate();
                }
            } else {
                try (PreparedStatement psInsert = conn.prepareStatement(insertSql)) {
                    psInsert.setString(1, uuid.toString());
                    psInsert.setString(2, username);
                    psInsert.setString(3, ip);
                    psInsert.setLong(4, now);
                    psInsert.setLong(5, now);
                    psInsert.executeUpdate();
                }
            }
        }
    }

    /**
     * Mengambil daftar histori IP untuk suatu UUID (diurutkan dari yang paling baru dipakai).
     */
    public List<IpHistoryRow> findByUuid(UUID uuid) throws SQLException {
        List<IpHistoryRow> list = new ArrayList<>();
        String sql = "SELECT id, uuid, username, ip, first_seen, last_seen, login_count FROM "
                + plugin.getDatabase().table("ip_history")
                + " WHERE uuid = ? ORDER BY last_seen DESC";
        try (Connection conn = plugin.getDatabase().getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, uuid.toString());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    list.add(row(rs));
                }
            }
        }
        return list;
    }

    /**
     * Mengambil daftar histori IP untuk username tertentu.
     */
    public List<IpHistoryRow> findByUsername(String username) throws SQLException {
        List<IpHistoryRow> list = new ArrayList<>();
        String sql = "SELECT id, uuid, username, ip, first_seen, last_seen, login_count FROM "
                + plugin.getDatabase().table("ip_history")
                + " WHERE LOWER(username) = LOWER(?) ORDER BY last_seen DESC";
        try (Connection conn = plugin.getDatabase().getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, username);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    list.add(row(rs));
                }
            }
        }
        return list;
    }

    /**
     * Mencari seluruh akun alt yang terhubung dengan target UUID (berbagi IP yang sama).
     */
    public List<AltAccount> findAltsByUuid(UUID targetUuid) throws SQLException {
        List<AltAccount> alts = new ArrayList<>();
        String table = plugin.getDatabase().table("ip_history");

        // Subquery: ambil semua akun berbeda yang pernah login dari IP yang sama
        String sql = "SELECT DISTINCT h2.uuid, h2.username, h2.ip, MAX(h2.last_seen) as max_seen "
                + "FROM " + table + " h1 "
                + "JOIN " + table + " h2 ON h1.ip = h2.ip "
                + "WHERE h1.uuid = ? AND h2.uuid != ? "
                + "GROUP BY h2.uuid, h2.username, h2.ip "
                + "ORDER BY max_seen DESC";

        try (Connection conn = plugin.getDatabase().getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, targetUuid.toString());
            ps.setString(2, targetUuid.toString());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    alts.add(new AltAccount(
                            UUID.fromString(rs.getString(1)),
                            rs.getString(2),
                            rs.getString(3),
                            rs.getLong(4)
                    ));
                }
            }
        }
        return alts;
    }

    /**
     * Mencari seluruh akun yang pernah login dari IP tertentu.
     */
    public List<AltAccount> findAltsByIp(String ip) throws SQLException {
        List<AltAccount> alts = new ArrayList<>();
        String table = plugin.getDatabase().table("ip_history");

        String sql = "SELECT uuid, username, ip, MAX(last_seen) as max_seen "
                + "FROM " + table + " "
                + "WHERE ip = ? "
                + "GROUP BY uuid, username, ip "
                + "ORDER BY max_seen DESC";

        try (Connection conn = plugin.getDatabase().getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, ip);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    alts.add(new AltAccount(
                            UUID.fromString(rs.getString(1)),
                            rs.getString(2),
                            rs.getString(3),
                            rs.getLong(4)
                    ));
                }
            }
        }
        return alts;
    }

    /**
     * Menghitung total akun unik (distinct UUID) yang tercatat dari IP tertentu.
     */
    public int countAccountsByIp(String ip) throws SQLException {
        if (ip == null || ip.isBlank() || ip.equals("unknown")) return 0;
        String sql = "SELECT COUNT(DISTINCT uuid) FROM " + plugin.getDatabase().table("ip_history")
                + " WHERE ip = ?";
        try (Connection conn = plugin.getDatabase().getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, ip);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    return rs.getInt(1);
                }
            }
        }
        return 0;
    }

    /**
     * Migrasi data awal dari login_logs ke ip_history (hanya jika ip_history masih kosong).
     */
    public void backfillFromLogsIfEmpty() {
        try (Connection conn = plugin.getDatabase().getConnection()) {
            String checkSql = "SELECT COUNT(*) FROM " + plugin.getDatabase().table("ip_history");
            try (PreparedStatement psCheck = conn.prepareStatement(checkSql);
                 ResultSet rsCheck = psCheck.executeQuery()) {
                if (rsCheck.next() && rsCheck.getInt(1) > 0) {
                    return; // sudah ada data
                }
            }

            // Baca dari login_logs yang berhasil
            String logTable = plugin.getDatabase().table("login_logs");
            String histTable = plugin.getDatabase().table("ip_history");
            String selectSql = "SELECT uuid, username, ip, MIN(timestamp) as first_seen, "
                    + "MAX(timestamp) as last_seen, COUNT(*) as cnt "
                    + "FROM " + logTable + " "
                    + "WHERE result = 'SUCCESS' AND uuid IS NOT NULL AND ip IS NOT NULL AND ip != 'unknown' "
                    + "GROUP BY uuid, username, ip";

            try (PreparedStatement psSelect = conn.prepareStatement(selectSql);
                 ResultSet rs = psSelect.executeQuery()) {
                String insertSql = "INSERT INTO " + histTable
                        + " (uuid, username, ip, first_seen, last_seen, login_count) VALUES (?, ?, ?, ?, ?, ?)";
                try (PreparedStatement psInsert = conn.prepareStatement(insertSql)) {
                    int count = 0;
                    while (rs.next()) {
                        psInsert.setString(1, rs.getString("uuid"));
                        psInsert.setString(2, rs.getString("username"));
                        psInsert.setString(3, rs.getString("ip"));
                        psInsert.setLong(4, rs.getLong("first_seen"));
                        psInsert.setLong(5, rs.getLong("last_seen"));
                        psInsert.setInt(6, rs.getInt("cnt"));
                        psInsert.addBatch();
                        count++;
                        if (count % 500 == 0) {
                            psInsert.executeBatch();
                        }
                    }
                    if (count % 500 != 0) {
                        psInsert.executeBatch();
                    }
                    if (count > 0) {
                        plugin.getLogger().info("Berhasil mengimpor " + count + " catatan riwayat IP dari login_logs ke ip_history.");
                    }
                }
            }
        } catch (SQLException e) {
            plugin.getLogger().warning("Gagal backfill ip_history dari login_logs: " + e.getMessage());
        }
    }

    private IpHistoryRow row(ResultSet rs) throws SQLException {
        return new IpHistoryRow(
                rs.getLong("id"),
                UUID.fromString(rs.getString("uuid")),
                rs.getString("username"),
                rs.getString("ip"),
                rs.getLong("first_seen"),
                rs.getLong("last_seen"),
                rs.getInt("login_count")
        );
    }
}
