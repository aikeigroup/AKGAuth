package net.aikeigroup.akgauth.database;

import net.aikeigroup.akgauth.AKGAuthPlugin;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

/**
 * Deteksi otomatis tabel plugin auth lama (untuk migrasi).
 */
public class MigrationDAO {

    private final AKGAuthPlugin plugin;

    public MigrationDAO(AKGAuthPlugin plugin) {
        this.plugin = plugin;
    }

    public record LegacyColumn(String name, String type) {
    }

    public record LegacyTable(String name, List<LegacyColumn> columns) {
    }

    /**
     * Cari tabel yang mengandung kolom mirip username/password di semua schema/database.
     * Untuk SQLite: scan sqlite_master. Untuk SQL: cari di schema publik/information_schema.
     */
    public List<LegacyTable> findLegacyTables() throws SQLException {
        List<LegacyTable> result = new ArrayList<>();
        String type = plugin.getAkgauthConfig().getDatabaseType();
        List<String> tableNames = new ArrayList<>();

        try (Connection conn = plugin.getDatabase().getConnection()) {
            if (type.equals("sqlite")) {
                try (PreparedStatement ps = conn.prepareStatement(
                        "SELECT name FROM sqlite_master WHERE type='table'");
                     ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) tableNames.add(rs.getString(1));
                }
            } else if (type.contains("postgres")) {
                try (PreparedStatement ps = conn.prepareStatement(
                        "SELECT table_name FROM information_schema.tables WHERE table_schema = 'public'");
                     ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) tableNames.add(rs.getString(1));
                }
            } else {
                try (PreparedStatement ps = conn.prepareStatement(
                        "SELECT table_name FROM information_schema.tables WHERE table_schema = DATABASE()");
                     ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) tableNames.add(rs.getString(1));
                }
            }

            for (String t : tableNames) {
                // KEAMANAN: hanya proses identifier tabel yang valid (huruf/angka/underscore).
                // Nama tabel dari database TIDAK boleh disisipkan mentah ke SQL.
                if (t == null || !t.matches("[A-Za-z0-9_]+")) continue;
                if (t.toLowerCase().contains("auth") || t.toLowerCase().contains("login")) {
                    List<LegacyColumn> cols = getColumns(conn, t);
                    boolean hasUser = cols.stream().anyMatch(c ->
                            c.name().toLowerCase().contains("user") || c.name().toLowerCase().contains("name"));
                    boolean hasPass = cols.stream().anyMatch(c ->
                            c.name().toLowerCase().contains("pass"));
                    if (hasUser && hasPass) {
                        result.add(new LegacyTable(t, cols));
                    }
                }
            }
        }
        return result;
    }

    private List<LegacyColumn> getColumns(Connection conn, String table) throws SQLException {
        List<LegacyColumn> cols = new ArrayList<>();
        String type = plugin.getAkgauthConfig().getDatabaseType();
        if (type.equals("sqlite")) {
            // PRAGMA tidak mendukung parameter; nama tabel sudah divalidasi [A-Za-z0-9_]
            try (PreparedStatement ps = conn.prepareStatement("PRAGMA table_info(" + table + ")");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) cols.add(new LegacyColumn(rs.getString("name"), rs.getString("type")));
            }
        } else {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT column_name, data_type FROM information_schema.columns WHERE table_name = ?");
                 ResultSet rs = ps.executeQuery()) {
                ps.setString(1, table);
                while (rs.next()) cols.add(new LegacyColumn(rs.getString(1), rs.getString(2)));
            }
        }
        return cols;
    }
}
