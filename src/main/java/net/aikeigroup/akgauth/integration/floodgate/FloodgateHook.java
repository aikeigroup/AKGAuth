package net.aikeigroup.akgauth.integration.floodgate;

import net.aikeigroup.akgauth.AKGAuthPlugin;

import java.lang.reflect.Method;
import java.util.UUID;

/**
 * Deteksi pemain Floodgate/Geyser (Bedrock) via API Floodgate.
 * Diakses lewat reflection agar tetap soft-dependency (graceful jika Floodgate tidak ada).
 */
public class FloodgateHook {

    private final AKGAuthPlugin plugin;
    private Object floodgateApi; // FloodgateApi
    private Method isFloodgatePlayerMethod;
    private Method getPlayerLinkMethod;

    private boolean available = false;

    public FloodgateHook(AKGAuthPlugin plugin) {
        this.plugin = plugin;
        tryInit();
    }

    private void tryInit() {
        try {
            Class<?> apiClass = Class.forName("org.geysermc.floodgate.api.FloodgateApi");
            Method getInstance = apiClass.getMethod("getInstance");
            floodgateApi = getInstance.invoke(null);
            isFloodgatePlayerMethod = apiClass.getMethod("isFloodgatePlayer", UUID.class);
            try {
                getPlayerLinkMethod = apiClass.getMethod("getPlayerLink", UUID.class);
            } catch (NoSuchMethodException ignored) {
                getPlayerLinkMethod = null;
            }
            available = true;
            plugin.getLogger().info("Floodgate API terdeteksi (Bedrock detection aktif).");
        } catch (Throwable t) {
            available = false;
            if (plugin.getAkgauthConfig().isBedrockEnabled()) {
                plugin.getLogger().info("Floodgate tidak terdeteksi — mode Bedrock nonaktif (soft-dependency).");
            }
        }
    }

    public boolean isAvailable() {
        return available;
    }

    public boolean isFloodgatePlayer(UUID uuid) {
        if (!available || uuid == null) return false;
        try {
            return (boolean) isFloodgatePlayerMethod.invoke(floodgateApi, uuid);
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * Ambil java UUID hasil linking Floodgate (jika pemain Bedrock pernah menautkan akun Java).
     * @return null jika tidak ada link / Floodgate tidak tersedia.
     */
    public UUID getLinkedJavaUuid(UUID bedrockUuid) {
        if (!available || getPlayerLinkMethod == null) return null;
        try {
            Object playerLink = getPlayerLinkMethod.invoke(floodgateApi, bedrockUuid);
            if (playerLink == null) return null;
            Method getJavaUuid = playerLink.getClass().getMethod("getJavaUniqueId");
            Object id = getJavaUuid.invoke(playerLink);
            return id == null ? null : UUID.fromString(id.toString());
        } catch (Throwable t) {
            return null;
        }
    }

    public void shutdown() {
        floodgateApi = null;
    }
}
