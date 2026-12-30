package net.aikeigroup.akgauth.integration.packetevents;

import org.junit.jupiter.api.Test;

import javax.crypto.spec.SecretKeySpec;
import java.security.KeyPair;
import java.security.KeyPairGenerator;

import static org.junit.jupiter.api.Assertions.*;

class PacketEventsLoginListenerTest {

    @Test
    void serverIdHashProducesValidSignedHex() throws Exception {
        KeyPairGenerator gen = KeyPairGenerator.getInstance("RSA");
        gen.initialize(1024);
        KeyPair pair = gen.generateKeyPair();
        byte[] secretBytes = new byte[16];
        for (int i = 0; i < secretBytes.length; i++) secretBytes[i] = (byte) (i + 1);
        SecretKeySpec secret = new SecretKeySpec(secretBytes, "AES");

        String hash = PacketEventsLoginListener.getServerIdHashString("", secret, pair.getPublic());
        assertNotNull(hash);
        assertFalse(hash.isEmpty());
        assertTrue(hash.matches("-?[0-9a-f]+"), "Hash harus berupa hex bertanda: " + hash);
    }
}
