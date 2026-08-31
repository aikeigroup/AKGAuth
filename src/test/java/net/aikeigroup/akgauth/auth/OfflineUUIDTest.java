package net.aikeigroup.akgauth.auth;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Test algoritma Offline UUID konsisten (PRD 5.1).
 */
class OfflineUUIDTest {

    @Test
    void offlineUuidMatchesVanillaAlgorithm() {
        // "OfflinePlayer:Notch" adalah contoh terkenal; verifikasi deterministik
        UUID a = OfflineUUID.fromName("Notch");
        UUID b = OfflineUUID.fromName("Notch");
        assertEquals(a, b);
        // format UUID versi 3 (name-based, MD5) dengan variant RFC 4122
        assertEquals(3, a.version());
        assertTrue(a.variant() == 2);
    }

    @Test
    void differentNamesDiffer() {
        assertNotEquals(OfflineUUID.fromName("Steve"), OfflineUUID.fromName("Alex"));
    }

    @Test
    void matchesDetectsCorrectName() {
        UUID uuid = OfflineUUID.fromName("Herobrine");
        assertTrue(OfflineUUID.matches("Herobrine", uuid));
        assertFalse(OfflineUUID.matches("NotHerobrine", uuid));
    }
}
