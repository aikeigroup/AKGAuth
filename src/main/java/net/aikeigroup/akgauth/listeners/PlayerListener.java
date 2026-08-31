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

    // ---------- Pre-login: anti-bot (TANPA auto-detect premium) ----------

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPreLogin(AsyncPlayerPreLoginEvent event) {
        plugin.getAntiBot().onJoin();

        String name = event.getName();
        if (plugin.getAntiBot().isSuspiciousName(name) && plugin.getAntiBot().isAntiBotActive()) {
            event.disallow(AsyncPlayerPreLoginEvent.Result.KICK_OTHER,
                    plugin.getLang().msg("antibot.suspicious-name"));
            return;
        }

        // Tidak ada HTTP Mojang otomatis di pre-login (mode offline default).
        // Premium hanya via /premium confirm manual — fail-closed & anti timeout.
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

        // Bypass permission — default NONAKTIF; hanya jika diberikan eksplisit
        if (player.hasPermission("akgauth.bypass")) {
            am.markAuthenticated(uuid);
            plugin.getLogger().info("[AKGAuth] " + player.getName() + " di-bypass (akgauth.bypass) — tidak wajib login.");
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
            plugin.getLogger().info("[AKGAuth] " + player.getName() + " = pemain Bedrock (Floodgate) — auto-auth, tidak wajib login.");
            return;
        }

        // Status premium: baca dari database (hasil /premium confirm yang tersimpan),
        // atau dari cache deteksi trust. TIDAK PERNAH dipakai untuk auto-login.
        // Fail-closed: jika tidak ada data / error, anggap bukan premium.
        boolean premium = false;
        Boolean cached = plugin.getPremiumDetection().getCachedResult(uuid);
        if (cached != null) {
            premium = cached;
        } else {
            // fallback: status tersimpan di DB (dari /premium confirm sebelumnya)
            try {
                java.util.Optional<PlayerDAO.PlayerRow> row = am.getPlayerDAO().findByUuid(uuid);
                if (row.isPresent()) premium = row.get().premium();
            } catch (SQLException ignored) {
                // error DB -> fail-closed: bukan premium
            }
        }
        am.setPremiumStatus(uuid, premium);

        // PRD 5.9: beri tahu plugin lain status premium (label saja)
        plugin.getServer().getPluginManager().callEvent(
                new net.aikeigroup.akgauth.api.events.PremiumStatusDetectedEvent(player, premium));

        // KEAMANAN: TIDAK ADA auto-login premium di sini. Semua pemain (premium
        // maupun tidak) wajib melewati login/register — premium hanya label.
        // (Auto-login premium hanya mungkin di masa depan via verifikasi
        // kriptografis packet yang saat ini dinonaktifkan.)

        // Grace period reconnect (IP sama) -> auto-login via sesi
        if (trySessionAutoLogin(player)) {
            return;
        }

        // Freeze + prompt
        boolean mustRegister = !am.isRegistered(uuid);
        freeze(player, mustRegister);

        plugin.getUiManager().showAuthPrompt(player, mustRegister, isBedrock);

        plugin.getLogger().info("[AKGAuth] " + player.getName() + " di-freeze & diminta "
                + (mustRegister ? "register" : "login") + " (premium=" + premium + ", bedrock=" + isBedrock + ").");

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
     * (dan sembunyikan pemain lain dari dirinya) + title/subtitle statis.
     * Berbasis UUID — aman untuk nama Bedrock ber-prefix "." (Geyser).
     */
    public void freeze(Player player, boolean mustRegister) {
        if (player.hasPermission("akgauth.bypass.freeze")) return;
        plugin.getAuthManager().invalidate(player.getUniqueId());
        plugin.getFreezeManager().freeze(player, mustRegister);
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
        Player player = event.getPlayer();
        String cmd = event.getMessage().toLowerCase();
        // Ambil nama perintah pertama (sebelum spasi). Exact match — cegah
        // /loginfake atau /login:sub lolos.
        String first = cmd.startsWith("/") ? cmd.substring(1) : cmd;
        int space = first.indexOf(' ');
        if (space >= 0) first = first.substring(0, space);
        while (first.startsWith("/")) first = first.substring(1);

        // INTERCEPT SEMUA command auth (freeze atau tidak): cancel event lalu
        // proses langsung via handler — command TIDAK pernah masuk command
        // dispatcher, jadi TIDAK tampil di log console (log-commands spigot),
        // termasuk password-nya.
        if (isAuthCommand(first)) {
            String[] args = parseArgs(event.getMessage(), first);
            event.setCancelled(true);
            plugin.getAuthCommands().handleCommand(player, first, args);
            return;
        }

        // Saat freeze, blokir semua command lain
        if (isFrozen(player)) {
            event.setCancelled(true);
            player.sendMessage(plugin.getLang().prefixed("freeze.action-blocked"));
        }
    }

    private boolean isAuthCommand(String name) {
        return name.equals("login") || name.equals("register")
                || name.equals("2fa") || name.equals("changepassword")
                || name.equals("unregister") || name.equals("authlink")
                || name.equals("sessions") || name.equals("premium");
    }

    private String[] parseArgs(String message, String first) {
        // Potong "/<command> " lalu split sisanya
        String rest = message.substring(first.length() + 1).trim();
        if (rest.isEmpty()) return new String[0];
        return rest.split("\\s+");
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

        // Proses langsung (tanpa command dispatcher) — password tidak di-log.
        if (!plugin.getAuthManager().isRegistered(player.getUniqueId())) {
            plugin.getAuthCommands().handleCommand(player, "register", new String[]{input, input});
        } else {
            plugin.getAuthCommands().handleCommand(player, "login", new String[]{input});
        }
    }
}
