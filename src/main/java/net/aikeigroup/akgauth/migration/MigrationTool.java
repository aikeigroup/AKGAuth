package net.aikeigroup.akgauth.migration;

import at.favre.lib.crypto.bcrypt.BCrypt;
import net.aikeigroup.akgauth.AKGAuthPlugin;
import net.aikeigroup.akgauth.auth.PasswordHasher;
import net.aikeigroup.akgauth.database.PlayerDAO;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.UUID;

/**
 * Tool migrasi dari plugin auth lama (PRD 5.10):
 * AuthMe, nLogin, JPremium, LibrePremium.
 * Membaca tabel lama pada koneksi database yang SAMA dengan konfigurasi AKGAuth,
 * lalu mengimpor UUID, username, dan hash password ke schema auth_*.
 * Data asli tidak diubah.
 */
public class MigrationTool {

    private final AKGAuthPlugin plugin;

    public MigrationTool(AKGAuthPlugin plugin) {
        this.plugin = plugin;
    }

    /**
     * @return jumlah akun yang berhasil diimpor.
     */
    public int migrate(String source) throws SQLException {
        return switch (source.toLowerCase()) {
            case "authme" -> migrateAuthMe();
            case "nlogin" -> migrateNLogin();
            case "jpremium" -> migrateJPremium();
            case "librepremium" -> migrateLibrePremium();
            default -> throw new IllegalArgumentException("Unknown source: " + source);
        };
    }

    private int migrateAuthMe() throws SQLException {
        String table = findTable("authme");
        if (table == null) return 0;
        // Kolom AuthMe: id, username, realname, password, email, ...
        return importRows("SELECT username, realname, password FROM " + table, "username", "realname", "password");
    }

    private int migrateNLogin() throws SQLException {
        String table = findTable("nlogin", "nlogin_users");
        if (table == null) return 0;
        // nLogin: username, uuid, password (bcrypt), email
        return importRows("SELECT username, uuid, password FROM " + table, "username", "uuid", "password");
    }

    private int migrateJPremium() throws SQLException {
        String table = findTable("jpremium_data", "jpremium");
        if (table == null) return 0;
        // JPremium: name, uuid, password (salt+hash)
        return importRows("SELECT name, uuid, password FROM " + table, "name", "uuid", "password");
    }

    private int migrateLibrePremium() throws SQLException {
        String table = findTable("librepremium", "lp_users");
        if (table == null) return 0;
        // LibrePremium: username, uuid, password_hash
        return importRows("SELECT username, uuid, password_hash FROM " + table, "username", "uuid", "password_hash");
    }

    private String findTable(String... candidates) throws SQLException {
        var tables = new net.aikeigroup.akgauth.database.MigrationDAO(plugin).findLegacyTables();
        for (String c : candidates) {
            for (var t : tables) {
                if (t.name().equalsIgnoreCase(c)) return t.name();
            }
        }
        // fallback: cari nama tabel yang mengandung kata kunci
        for (String c : candidates) {
            for (var t : tables) {
                if (t.name().toLowerCase().contains(c.toLowerCase())) return t.name();
            }
        }
        return null;
    }

    private int importRows(String query, String nameCol, String idCol, String passCol) throws SQLException {
        // Defense-in-depth: identifier dari database harus valid sebelum dipakai di SQL.
        // (Nama tabel sudah divalidasi [A-Za-z0-9_]+ oleh MigrationDAO; kolom ditentukan
        // oleh kode ini sendiri, tapi dicek lagi.)
        if (nameCol == null || !nameCol.matches("[A-Za-z0-9_]+")) return 0;
        if (idCol != null && !idCol.matches("[A-Za-z0-9_]+")) idCol = null;
        if (passCol == null || !passCol.matches("[A-Za-z0-9_]+")) return 0;
        int count = 0;
        PlayerDAO dao = plugin.getAuthManager().getPlayerDAO();
        try (Connection conn = plugin.getDatabase().getConnection();
             PreparedStatement ps = conn.prepareStatement(query);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                try {
                    String name = rs.getString(nameCol);
                    String idStr = rs.getString(idCol);
                    String passHash = rs.getString(passCol);
                    if (name == null || passHash == null) continue;

                    UUID uuid;
                    if (idStr != null && !idStr.isBlank()) {
                        try {
                            uuid = UUID.fromString(idStr);
                        } catch (IllegalArgumentException e) {
                            uuid = java.util.UUID.nameUUIDFromBytes(("OfflinePlayer:" + name).getBytes());
                        }
                    } else {
                        uuid = java.util.UUID.nameUUIDFromBytes(("OfflinePlayer:" + name).getBytes());
                    }

                    if (dao.findByUuid(uuid).isPresent()) continue; // sudah ada

                    long now = System.currentTimeMillis();
                    dao.insert(new PlayerDAO.PlayerRow(uuid, name, normalizeHash(passHash), false, 0, now, now));
                    count++;
                } catch (Exception ignored) {
                    // lewati baris bermasalah, lanjutkan
                }
            }
        }
        return count;
    }

    /**
     * Normalisasi hash lama ke format yang bisa diverifikasi PasswordHasher.
     * Hanya string yang BENAR-BENAR bcrypt (format $2a$/$2b$/$2y$ + salt 22 char)
     * yang dibungkus {bcrypt}. Hash lain (AuthMe $SHA$salt$hash, nLogin MD5, dll.)
     * disimpan sebagai {legacy} — TIDAK boleh salah dikira bcrypt, karena verifikasi
     * bcrypt akan gagal dan pemain migrasi tidak bisa login.
     */
    private String normalizeHash(String legacyHash) {
        if (legacyHash == null) return null;
        String h = legacyHash.trim();
        if (isBcrypt(h)) {
            return "{bcrypt}" + h;
        }
        return "{legacy}" + h;
    }

    private boolean isBcrypt(String hash) {
        // Format bcrypt: $2a$|$2b$|$2y$ + cost(2 digit) + $ + 22 salt + 31 hash
        if (!(hash.startsWith("$2a$") || hash.startsWith("$2b$") || hash.startsWith("$2y$"))) return false;
        String[] parts = hash.split("\\$");
        if (parts.length < 4) return false;
        String saltPart = parts[3];
        // salt = 22 karakter base64; hash penuh harus >= 59 karakter total
        return saltPart.length() == 22 && hash.length() >= 59;
    }
}
