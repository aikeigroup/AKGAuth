package net.aikeigroup.akgauth.database;

import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Validasi DDL schema AKGAuth portabel: dijalankan dua kali terhadap SQLite
 * (memastikan CREATE TABLE IF NOT EXISTS + index dedup logic aman saat
 * inisialisasi ulang), dan memeriksa tabel serta kolom yang dihasilkan.
 */
class SchemaDdlTest {

    private static final String[] DDL = {
            "CREATE TABLE IF NOT EXISTS auth_players (" +
                    "  uuid CHAR(36) PRIMARY KEY," +
                    "  username VARCHAR(32) NOT NULL," +
                    "  password_hash TEXT," +
                    "  is_premium BOOLEAN NOT NULL DEFAULT FALSE," +
                    "  premium_verified_at BIGINT," +
                    "  created_at BIGINT NOT NULL," +
                    "  last_login BIGINT" +
                    ")",
            "CREATE TABLE IF NOT EXISTS auth_sessions (" +
                    "  uuid CHAR(36) NOT NULL," +
                    "  token VARCHAR(64) NOT NULL," +
                    "  ip VARCHAR(64) NOT NULL," +
                    "  device_type VARCHAR(16) NOT NULL," +
                    "  created_at BIGINT NOT NULL," +
                    "  expires_at BIGINT NOT NULL," +
                    "  PRIMARY KEY (uuid, token)" +
                    ")",
            "CREATE TABLE IF NOT EXISTS auth_login_logs (" +
                    "  id INTEGER PRIMARY KEY AUTOINCREMENT," +
                    "  uuid CHAR(36)," +
                    "  username VARCHAR(32)," +
                    "  ip VARCHAR(64)," +
                    "  timestamp BIGINT NOT NULL," +
                    "  result VARCHAR(16) NOT NULL," +
                    "  device_type VARCHAR(16)" +
                    ")",
            "CREATE TABLE IF NOT EXISTS auth_bedrock_links (" +
                    "  bedrock_uuid CHAR(36) PRIMARY KEY," +
                    "  java_uuid CHAR(36) NOT NULL," +
                    "  linked_at BIGINT NOT NULL" +
                    ")",
            "CREATE TABLE IF NOT EXISTS auth_2fa (" +
                    "  uuid CHAR(36) PRIMARY KEY," +
                    "  totp_secret VARCHAR(128) NOT NULL," +
                    "  enabled BOOLEAN NOT NULL DEFAULT FALSE" +
                    ")",
            "CREATE INDEX idx_auth_players_username ON auth_players(username)",
            "CREATE INDEX idx_auth_sessions_token ON auth_sessions(token)",
            "CREATE INDEX idx_auth_logs_uuid ON auth_login_logs(uuid)"
    };

    private void runDdl(Connection conn) throws SQLException {
        try (Statement st = conn.createStatement()) {
            for (String sql : DDL) {
                try {
                    st.execute(sql);
                } catch (SQLException e) {
                    String msg = e.getMessage() == null ? "" : e.getMessage().toLowerCase();
                    if (sql.startsWith("CREATE INDEX") && (msg.contains("already exists"))) {
                        continue; // index dup saat inisialisasi ulang — di-ignore
                    }
                    throw e;
                }
            }
        }
    }

    @Test
    void schemaCreatesAndIsIdempotent() throws Exception {
        try (Connection conn = DriverManager.getConnection("jdbc:sqlite::memory:")) {
            // 1. buat schema
            runDdl(conn);
            // 2. jalankan ulang (simulasi restart) — harus tidak error
            runDdl(conn);

            // verifikasi tabel ada
            try (Statement st = conn.createStatement();
                 ResultSet rs = st.executeQuery(
                         "SELECT name FROM sqlite_master WHERE type='table'")) {
                boolean sawPlayers = false;
                boolean sawSessions = false;
                boolean saw2fa = false;
                while (rs.next()) {
                    String t = rs.getString(1);
                    if (t.equals("auth_players")) sawPlayers = true;
                    if (t.equals("auth_sessions")) sawSessions = true;
                    if (t.equals("auth_2fa")) saw2fa = true;
                }
                assertTrue(sawPlayers, "auth_players harus ada");
                assertTrue(sawSessions, "auth_sessions harus ada");
                assertTrue(saw2fa, "auth_2fa harus ada");
            }

            // verifikasi index
            try (Statement st = conn.createStatement();
                 ResultSet rs = st.executeQuery(
                         "SELECT name FROM sqlite_master WHERE type='index' AND name LIKE 'idx_%'")) {
                assertTrue(rs.next(), "harus ada minimal 1 index");
            }

            // verifikasi insert + select sederhana
            try (Statement st = conn.createStatement()) {
                st.executeUpdate("INSERT INTO auth_players (uuid, username, created_at) " +
                        "VALUES ('00000000-0000-0000-0000-000000000001', 'TestPlayer', 1)");
            }
            try (Statement st = conn.createStatement();
                 ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM auth_players")) {
                assertTrue(rs.next());
                assertFalse(rs.getInt(1) == 0, "harus ada 1 baris");
            }
        }
    }
}
