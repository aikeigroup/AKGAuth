package net.aikeigroup.akgauth.auth;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

/**
 * Offline UUID konsisten (PRD 5.1): UUID dihitung dengan algoritma standar
 * Minecraft (Java Edition, offline mode) — sama dengan bukti OfflinePlayer#getUUID
 * di server vanilla, sehingga kompatibel dengan plugin lain yang menyimpan data
 * berbasis UUID (LuckPerms, ekonomi, dll).
 *
 * Rumus: UUID.nameUUIDFromBytes(("OfflinePlayer:" + name).getBytes(UTF_8))
 */
public final class OfflineUUID {

    private OfflineUUID() {
    }

    public static UUID fromName(String name) {
        return UUID.nameUUIDFromBytes(("OfflinePlayer:" + name).getBytes(StandardCharsets.UTF_8));
    }

    /**
     * Periksa apakah UUID cocok dengan pola offline UUID dari sebuah nama.
     */
    public static boolean matches(String name, UUID uuid) {
        return fromName(name).equals(uuid);
    }
}
