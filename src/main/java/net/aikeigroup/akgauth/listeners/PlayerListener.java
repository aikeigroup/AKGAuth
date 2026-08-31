package net.aikeigroup.akgauth.listeners;

import net.aikeigroup.akgauth.AKGAuthPlugin;
import net.aikeigroup.akgauth.core.AuthManager;
import net.aikeigroup.akgauth.core.Lang;
import net.aikeigroup.akgauth.database.PlayerDAO;
import net.aikeigroup.akgauth.integration.floodgate.FloodgateHook;
import net.aikeigroup.akgauth.integration.packetevents.PremiumDetection;
import net.aikeigroup.akgauth.security.RateLimiter;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerChatEvent;
import org.bukkit.inventory.ItemStack;

import java.net.InetSocketAddress;
import java.sql.SQLException;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Listener utama alur auth (pola AuthMe-style per PRD 12.10):
 * join penuh dulu, freeze total, baru Dialog/Form.
 */
public class PlayerListener implements Listener {

    private final AKGAuthPlugin plugin;

    public PlayerListener(AKGAuthPlugin plugin) {
        this.plugin = plugin;
    }

    private String ipOf(Player player) {
        InetSocketAddress addr = player.getAddress();
        return addr == null ? "unknown" : addr.getAddress().getHostAddress();
    }

    private String ipOf(AsyncPlayerPreLoginEvent event) {
        try {
            return event.getAddress() == null ? "unknown" : event.getAddress().getHostAddress();
        } catch (Throwable t) {
            return "unknown";
        }
    }

    // ---------- Pre-login: deteksi premium (trust mode) & anti-bot ----------

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPreLogin(AsyncPlayerPreLoginEvent event) {
        plugin.getAntiBot().onJoin();

        String name = event.getName();
        if (plugin.getAntiBot().isSuspiciousName(name) && plugin.getAntiBot().isAntiBotActive()) {
            event.disallow(AsyncPlayerPreLoginEvent.Result.KICK_OTHER,
                    plugin.getLang().msg("antibot.suspicious-name"));
            return;
        }

        // Deteksi premium mode trust: lakukan async, simpan hasil via cache
        if (plugin.getPremiumDetection().getEffectiveMode().equals("trust")) {
            UUID uuid = event.getUniqueId();
            CompletableFuture.runAsync(() -> {
                boolean premium = plugin.getPremiumDetection().isPremiumName(name);
                plugin.getPremiumDetection().cacheResult(uuid, premium);
            });
        }
    }

    // ---------- Join: freeze & tampilkan prompt ----------

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        UUID uuid = player.getUniqueId();
        AuthManager am = plugin.getAuthManager();

        // PRD 13.5 aturan 1: setiap join dianggap belum terautentikasi
        am.resetForJoin(uuid);

        // Sembunyikan semua pemain yang sedang freeze dari pemain baru ini
        // (dan pemain baru ini belum di-freeze, jadi tidak perlu hide diri)
        for (Player other : plugin.getServer().getOnlinePlayers()) {
            if (other.equals(player)) continue;
            if (plugin.getFreezeManager().isFrozen(other.getUniqueId())) {
                player.hidePlayer(plugin, other);
            }
        }

        // Bypass permission
        if (player.hasPermission("akgauth.bypass")) {
            am.markAuthenticated(uuid);
            return;
        }

        // Cek Floodgate (Bedrock)
        boolean isBedrock = false;
        FloodgateHook fg = plugin.getFloodgateHook();
        if (plugin.getAkgauthConfig().isBedrockEnabled() && fg != null && fg.isAvailable()) {
            isBedrock = fg.isFloodgatePlayer(uuid);
        }
        am.setBedrock(uuid, isBedrock);

        if (isBedrock && plugin.getAkgauthConfig().isBedrockAutoAuthenticate()) {
            // PRD 5.2: auto-bypass pemain Bedrock (kecuali wajib password diaktifkan)
            am.markAuthenticated(uuid);
            // auto-buat record jika belum ada
            try {
                if (am.getPlayerDAO().findByUuid(uuid).isEmpty()) {
                    long now = System.currentTimeMillis();
                    am.getPlayerDAO().insert(new PlayerDAO.PlayerRow(
                            uuid, player.getName(), null, false, 0, now, now));
                }
            } catch (SQLException ignored) {
            }
            return;
        }

        // Deteksi premium: hasil dari cache (trust) atau PacketEvents (kriptografis)
        boolean premium = false;
        Boolean cached = plugin.getPremiumDetection().getCachedResult(uuid);
        if (cached != null) {
            premium = cached;
        }
        // Jika mode trust dan cache belum siap (async pre-login masih jalan),
        // JANGAN panggil HTTP sinkron di main thread. Tampilkan prompt dulu;
        // hasil async akan diproses setelah join.
        boolean pendingTrustCheck = !cached
                && plugin.getPremiumDetection().getEffectiveMode().equals("trust");
        am.setPremiumStatus(uuid, premium);

        // PRD 5.9: beri tahu plugin lain status premium terdeteksi
        plugin.getServer().getPluginManager().callEvent(
                new net.aikeigroup.akgauth.api.events.PremiumStatusDetectedEvent(player, premium));

        // AUTO-LOGIN PREMIUM TANPA PASSWORD HANYA BOLEH pada mode packet
        // (verifikasi kriptografis ke sessionserver.mojang.com — PRD 5.1).
        // Pada mode trust, hasil deteksi hanyalah "nama terdaftar premium" —
        // TIDAK membuktikan pemilik akun, jadi pemain TETAP wajib password.
        boolean isPacketMode = plugin.getPremiumDetection().getEffectiveMode().equals("packet");
        if (premium && isPacketMode && !hasBackupPassword(player) && plugin.getAkgauthConfig().isAllowBackupPassword()) {
            autoLoginPremium(player, "premium");
            return;
        }

        // Jika cache trust belum siap: tampilkan prompt, lalu auto-login saat hasil tiba
        // HANYA jika mode packet (kriptografis). Mode trust tidak pernah auto-login.
        if (pendingTrustCheck && isPacketMode) {
            freeze(player);
            boolean mustRegister = !am.isRegistered(uuid);
            plugin.getUiManager().showAuthPrompt(player, mustRegister, isBedrock);
            plugin.getServer().getPluginManager().callEvent(
                    new net.aikeigroup.akgauth.api.events.PlayerPreAuthEvent(player));
            scheduleTimeoutKick(player);
            // proses ulang ketika hasil deteksi async selesai
            plugin.getServer().getScheduler().runTaskLaterAsynchronously(plugin, () -> {
                Boolean result = plugin.getPremiumDetection().getCachedResult(uuid);
                if (result != null && result) {
                    plugin.getServer().getScheduler().runTask(plugin, () -> {
                        Player p = plugin.getServer().getPlayer(uuid);
                        if (p == null || !p.isOnline()) return;
                        if (plugin.getAuthManager().isAuthenticated(uuid)) return;
                        if (hasBackupPassword(p)) return; // tetap wajib password
                        autoLoginPremium(p, "premium");
                    });
                }
            }, 40L);
            return;
        }

        // Grace period reconnect (IP sama) -> auto-login via sesi
        if (trySessionAutoLogin(player)) {
            return;
        }

        // Freeze + prompt
        freeze(player);

        boolean mustRegister = !am.isRegistered(uuid);
        plugin.getUiManager().showAuthPrompt(player, mustRegister, isBedrock);

        // event API
        plugin.getServer().getPluginManager().callEvent(
                new net.aikeigroup.akgauth.api.events.PlayerPreAuthEvent(player));

        // timeout kick
        scheduleTimeoutKick(player);
    }

    private boolean hasBackupPassword(Player player) {
        try {
            Optional<PlayerDAO.PlayerRow> row =
                    plugin.getAuthManager().getPlayerDAO().findByUuid(player.getUniqueId());
            return row.isPresent() && row.get().passwordHash() != null;
        } catch (SQLException e) {
            return false;
        }
    }

    private void autoLoginPremium(Player player, String via) {
        plugin.getAuthManager().autoLoginPremium(player.getUniqueId(), player.getName(),
                ipOf(player), "java");
        unfreeze(player);
        player.sendMessage(plugin.getLang().prefixed("login.premium-auto", "player", player.getName()));
    }

    private boolean trySessionAutoLogin(Player player) {
        if (!plugin.getAkgauthConfig().isSessionsEnabled()) return false;
        UUID uuid = player.getUniqueId();
        String ip = ipOf(player);
        // PRD 13.4/13.5: auto-login hanya jika IP cocok dengan sesi tersimpan,
        // dan TIDAK jika ada sesi aktif lain dari IP berbeda (anomali -> verifikasi penuh).
        if (plugin.getAuthManager().isAnomalousLogin(uuid, ip)) {
            plugin.getLang().send(player, "sessions.anomaly");
            return false;
        }
        boolean ok = plugin.getAuthManager().validateSession(uuid, ip);
        if (ok) {
            plugin.getAuthManager().markAuthenticated(uuid);
            unfreeze(player);
            return true;
        }
        return false;
    }

    // ---------- Freeze ----------

    /**
     * Freeze total: invalidasi status auth + blindness + hide dari pemain lain
     * (dan sembunyikan pemain lain dari dirinya). Berbasis UUID — aman untuk
     * nama Bedrock ber-prefix "." (Geyser).
     */
    public void freeze(Player player) {
        if (player.hasPermission("akgauth.bypass.freeze")) return;
        plugin.getAuthManager().invalidate(player.getUniqueId());
        plugin.getFreezeManager().freeze(player);
    }

    /**
     * Un-freeze: pulihkan penglihatan & visibility. Dipanggil setelah auth sukses.
     */
    public void unfreeze(Player player) {
        plugin.getFreezeManager().unfreeze(player);
    }

    public boolean isFrozen(Player player) {
        if (player.hasPermission("akgauth.bypass")) return false;
        return !plugin.getAuthManager().isAuthenticated(player.getUniqueId());
    }

    private void scheduleTimeoutKick(Player player) {
        int seconds = plugin.getAkgauthConfig().getAuthTimeoutSeconds();
        if (seconds <= 0) return;
        UUID uuid = player.getUniqueId();
        plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
            Player p = plugin.getServer().getPlayer(uuid);
            if (p != null && p.isOnline() && isFrozen(p)) {
                p.kick(plugin.getLang().msg("freeze.timeout-kick"));
            }
        }, seconds * 20L);
    }

    // ---------- Blokir aktivitas saat freeze ----------

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent event) {
        Player p = event.getPlayer();
        if (!isFrozen(p)) return;
        // Blokir perubahan posisi apa pun (termasuk lompat / Y) — freeze total.
        if (event.getFrom().getX() != event.getTo().getX()
                || event.getFrom().getY() != event.getTo().getY()
                || event.getFrom().getZ() != event.getTo().getZ()) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onInteract(PlayerInteractEvent event) {
        if (isFrozen(event.getPlayer())) {
            event.setCancelled(true);
        }
    }

    // Interaksi lain yang harus diblokir saat freeze (PRD 5.4 "freeze total"):
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onConsume(org.bukkit.event.player.PlayerItemConsumeEvent event) {
        if (isFrozen(event.getPlayer())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onBucket(org.bukkit.event.player.PlayerBucketEmptyEvent event) {
        if (isFrozen(event.getPlayer())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onBucketFill(org.bukkit.event.player.PlayerBucketFillEvent event) {
        if (isFrozen(event.getPlayer())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onBed(org.bukkit.event.player.PlayerBedEnterEvent event) {
        if (isFrozen(event.getPlayer())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onVehicle(org.bukkit.event.vehicle.VehicleDamageEvent event) {
        if (event.getAttacker() instanceof Player p && isFrozen(p)) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onShear(org.bukkit.event.player.PlayerShearEntityEvent event) {
        if (isFrozen(event.getPlayer())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onFish(org.bukkit.event.player.PlayerFishEvent event) {
        if (isFrozen(event.getPlayer())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent event) {
        if (event.getEntity() instanceof Player p && isFrozen(p)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onChat(PlayerChatEvent event) {
        if (isFrozen(event.getPlayer())) {
            event.setCancelled(true);
            // izinkan perintah auth via chat? tidak; arahkan ke command
            event.getPlayer().sendMessage(plugin.getLang().prefixed("freeze.chat-blocked"));
        }
    }

    // Paper memakai AsyncChatEvent sejak 1.19 — ini event chat yang sebenarnya
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onAsyncChat(io.papermc.paper.event.player.AsyncChatEvent event) {
        if (isFrozen(event.getPlayer())) {
            event.setCancelled(true);
            event.getPlayer().sendMessage(plugin.getLang().prefixed("freeze.chat-blocked"));
        }
    }

    // ---------- Freeze: blokir aktivitas tambahan (PRD 5.4 "freeze total") ----------

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onInteractEntity(org.bukkit.event.player.PlayerInteractEntityEvent event) {
        if (isFrozen(event.getPlayer())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onDamageOther(org.bukkit.event.entity.EntityDamageByEntityEvent event) {
        if (event.getDamager() instanceof Player p && isFrozen(p)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onPickupItem(org.bukkit.event.player.PlayerAttemptPickupItemEvent event) {
        if (isFrozen(event.getPlayer())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onDrop(PlayerDropItemEvent event) {
        if (isFrozen(event.getPlayer())) {
            event.setCancelled(true);
            event.getPlayer().sendMessage(plugin.getLang().prefixed("freeze.action-blocked"));
        }
    }

    // Blokir drop via inventory (shift-click / drag keluar) saat freeze —
    // pemain belum login tidak boleh memindahkan/membuang item.
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onInventoryClickDrop(org.bukkit.event.inventory.InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player p)) return;
        if (!isFrozen(p)) return;
        org.bukkit.event.inventory.InventoryAction action = event.getAction();
        if (action == org.bukkit.event.inventory.InventoryAction.DROP_ONE_SLOT
                || action == org.bukkit.event.inventory.InventoryAction.DROP_ALL_SLOT
                || action == org.bukkit.event.inventory.InventoryAction.DROP_ALL_CURSOR
                || action == org.bukkit.event.inventory.InventoryAction.DROP_ONE_CURSOR
                || action == org.bukkit.event.inventory.InventoryAction.MOVE_TO_OTHER_INVENTORY) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onInventoryOpen(org.bukkit.event.inventory.InventoryOpenEvent event) {
        if (!(event.getPlayer() instanceof Player p)) return;
        if (!isFrozen(p)) return;
        // Saat freeze, blokir SEMUA inventory. Satu-satunya pengecualian: AnvilUI
        // yang dibuka plugin (ditelusuri via UIManager.isAuthUiActive) —
        // anvil biasa di dunia tetap diblokir.
        if (plugin.getUiManager().isAuthUiActive(p.getUniqueId())
                && event.getInventory().getType() == org.bukkit.event.inventory.InventoryType.ANVIL
                && plugin.getAkgauthConfig().getJavaUI().equals("anvil")) {
            return;
        }
        event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onCommand(PlayerCommandPreprocessEvent event) {
        if (!isFrozen(event.getPlayer())) return;
        String cmd = event.getMessage().toLowerCase();
        // Ambil nama perintah pertama (sebelum spasi). Exact match — cegah
        // /loginfake atau /login:sub lolos whitelist.
        String first = cmd.startsWith("/") ? cmd.substring(1) : cmd;
        int space = first.indexOf(' ');
        if (space >= 0) first = first.substring(0, space);
        // Hapus trailing slash ganda / variasi
        while (first.startsWith("/")) first = first.substring(1);
        if (first.equals("login") || first.equals("register")
                || first.equals("2fa") || first.equals("changepassword")
                || first.equals("authlink") || first.equals("sessions")) {
            return; // diizinkan saat freeze
        }
        event.setCancelled(true);
        event.getPlayer().sendMessage(plugin.getLang().prefixed("freeze.action-blocked"));
    }

    // ---------- Quit: bersihkan status (PRD 13.5 aturan 2) ----------

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        plugin.getAuthManager().invalidate(event.getPlayer().getUniqueId());
        plugin.getFreezeManager().unfreeze(event.getPlayer());
        if (event.getPlayer().isOnline()) { // hanya tutup UI jika masih ada koneksi
            plugin.getUiManager().close(event.getPlayer());
        }
    }

    // ---------- Anvil UI fallback ----------

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onAnvilClick(org.bukkit.event.inventory.InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) return;
        // Hanya proses jika pemain sedang di-freeze (UI auth aktif) DAN UI anvil
        // memang sedang dipakai. Pemain yang sudah login memakai anvil biasa
        // di dunia TIDAK boleh terpicu /login.
        if (!isFrozen(player)) return;
        if (!plugin.getAkgauthConfig().getJavaUI().equals("anvil")) return;
        if (event.getInventory().getType() != org.bukkit.event.inventory.InventoryType.ANVIL) return;
        // slot 2 = hasil rename
        if (event.getRawSlot() != 2) return;
        ItemStack result = event.getCurrentItem();
        if (result == null || !result.hasItemMeta()) return;
        String input = result.getItemMeta().getDisplayName();
        if (input == null || input.isEmpty()) return;

        event.setCancelled(true);
        player.closeInventory();

        // Jalankan sebagai perintah auth: /login <input> atau /register <input> <input>
        if (!plugin.getAuthManager().isRegistered(player.getUniqueId())) {
            player.performCommand("register " + input + " " + input);
        } else {
            player.performCommand("login " + input);
        }
    }
}
