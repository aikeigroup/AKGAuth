package net.aikeigroup.akgauth.dashboard;

import com.google.gson.JsonObject;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import net.aikeigroup.akgauth.AKGAuthPlugin;
import net.aikeigroup.akgauth.core.AuthManager;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

/**
 * Dashboard REST internal (PRD 5.7) — NONAKTIF secara default demi keamanan.
 * Endpoint:
 *   GET /health  -> status plugin (tanpa data sensitif)
 *   GET /status?uuid=... -> status auth seorang pemain (JSON)
 *
 * Hanya bind ke localhost. Aktifkan via config `dashboard.enabled: true`
 * dan set token akses (dikirim via header X-Auth-Token).
 */
public class DashboardServer {

    private final AKGAuthPlugin plugin;
    private HttpServer server;
    private boolean running = false;

    public DashboardServer(AKGAuthPlugin plugin) {
        this.plugin = plugin;
    }

    public void tryStart() {
        boolean enabled = plugin.getAkgauthConfig().getBoolean("dashboard.enabled", false);
        if (!enabled) {
            plugin.getLogger().info("Dashboard REST nonaktif (default aman).");
            return;
        }
        int port = plugin.getAkgauthConfig().getInt("dashboard.port", 8234);
        String token = plugin.getAkgauthConfig().getString("dashboard.token", "");
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 0);
            server.createContext("/health", exchange -> {
                if (!token.isEmpty() && !token.equals(exchange.getRequestHeaders().getFirst("X-Auth-Token"))) {
                    respond(exchange, 401, "{\"error\":\"unauthorized\"}");
                    return;
                }
                respond(exchange, 200, "{\"status\":\"ok\"}");
            });
            server.createContext("/status", exchange -> {
                if (!token.isEmpty() && !token.equals(exchange.getRequestHeaders().getFirst("X-Auth-Token"))) {
                    respond(exchange, 401, "{\"error\":\"unauthorized\"}");
                    return;
                }
                String query = exchange.getRequestURI().getQuery();
                String uuidStr = query == null ? null : parseParam(query, "uuid");
                if (uuidStr == null) {
                    respond(exchange, 400, "{\"error\":\"missing uuid\"}");
                    return;
                }
                final UUID id;
                try {
                    id = UUID.fromString(uuidStr);
                } catch (IllegalArgumentException e) {
                    respond(exchange, 400, "{\"error\":\"invalid uuid\"}");
                    return;
                }
                // isRegistered() melakukan query SQL — jangan blokir thread HTTP,
                // jalankan async lalu kirim response setelah selesai.
                plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> {
                    try {
                        AuthManager am = plugin.getAuthManager();
                        JsonObject json = new JsonObject();
                        json.addProperty("uuid", uuidStr);
                        json.addProperty("authenticated", am.isAuthenticated(id));
                        json.addProperty("registered", am.isRegistered(id));
                        json.addProperty("bedrock", am.isBedrock(id));
                        Boolean premium = am.getPremiumStatus(id);
                        json.addProperty("premium", premium != null && premium);
                        respond(exchange, 200, json.toString());
                    } catch (Throwable t) {
                        try {
                            respond(exchange, 500, "{\"error\":\"internal\"}");
                        } catch (IOException ignored) {
                        }
                    }
                });
            });
            // Executor terbatas: cegah unbounded thread saat banyak request
            server.setExecutor(java.util.concurrent.Executors.newFixedThreadPool(2));
            server.start();
            running = true;
            plugin.getLogger().info("Dashboard REST aktif di http://127.0.0.1:" + port + " (localhost only)");
        } catch (IOException e) {
            plugin.getLogger().warning("Gagal memulai dashboard REST: " + e.getMessage());
        }
    }

    private String parseParam(String query, String key) {
        for (String pair : query.split("&")) {
            String[] kv = pair.split("=", 2);
            if (kv.length == 2 && kv[0].equals(key)) return kv[1];
        }
        return null;
    }

    private void respond(HttpExchange exchange, int code, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(code, bytes.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(bytes);
        }
    }

    public boolean isRunning() {
        return running;
    }

    public void stop() {
        if (server != null) {
            server.stop(0);
            server = null;
            running = false;
        }
    }
}
