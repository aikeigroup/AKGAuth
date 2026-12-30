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

    // ---------- Pre-login: anti-bot + preload status (TANPA auto-detect premium) ----------

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPreLogin(AsyncPlayerPreLoginEvent event) {
        plugin.getAntiBot().onJoin();

        String name = event.getName();
        if (plugin.getAntiBot().isSuspiciousName(name) && plugin.getAntiBot().isAntiBotActive()) {
            event.disallow(AsyncPlayerPreLoginEvent.Result.KICK_OTHER,
                    plugin.getLang().msg("antibot.suspicious-name"));
            return;
        }

        // Preload status "sudah terdaftar?" di thread ASYNC (aman untuk SQL) —
        // hasilnya dipakai saat join untuk menentukan title/prompt yang benar
        // (register vs login) sejak freeze pertama, tanpa query di main thread.
        try {
            java.util.Optional<net.aikeigroup.akgauth.database.PlayerDAO.PlayerRow> row =
                    plugin.getAuthManager().getPlayerDAO().findByUuid(event.getUniqueId());
            plugin.getAuthManager().setRegisteredCached(event.getUniqueId(),
                    row.isPresent() && row.get().passwordHash() != null);
        } catch (SQLException ignored) {
            // fail-closed: dianggap belum terdaftar (title register)
        }

        // Tidak ada HTTP Mojang otomatis di pre-login (mode offline default).
        // Premium hanya via /premium confirm manual — fail-closed & anti timeout.
    }

    // ---------- Join: freeze & tampilkan prompt ----------

    @EventHandler(priority = EventPriority.LOWEST)
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        UUID uuid = player.getUniqueId();
        AuthManager am = plugin.getAuthManager();

        // PRD 13.5 aturan 1: setiap join dianggap belum terautentikasi
        am.resetForJoin(uuid);

        // PRD 13.4 single-session (kick-old): jika sudah ada koneksi ONLINE lain
        // untuk UUID yang sama (server vanilla biasanya sudah meng-kick yang lama,
        // tapi ini jaring pengaman), kick koneksi lama dengan pesan jelas.
        if (plugin.getAkgauthConfig().getSingleSessionPolicy().equals("kick-old")) {
            for (Player online : plugin.getServer().getOnlinePlayers()) {
                if (!online.equals(player) && online.getUniqueId().equals(uuid)) {
                    online.kick(plugin.getLang().msg("sessions.kick-old"));
                    plugin.getLogger().info("Single-session: koneksi lama " + online.getName()
                            + " di-kick karena login baru untuk UUID " + uuid);
                }
            }
        }

        // Sembunyikan semua pemain yang sedang freeze dari pemain baru ini
        // (dan pemain baru ini belum di-freeze, jadi tidak perlu hide diri)
        for (Player other : plugin.getServer().getOnlinePlayers()) {
            if (other.equals(player)) continue;
            if (plugin.getFreezeManager().isFrozen(other.getUniqueId())) {
                player.hidePlayer(plugin, other);
            }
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
            String ip = ipOf(player);
            // Auto-buat record jika belum ada + catat IP history permanen — ASYNC.
            plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> {
                try {
                    long now = System.currentTimeMillis();
                    if (am.getPlayerDAO().findByUuid(uuid).isEmpty()) {
                        am.getPlayerDAO().insert(new PlayerDAO.PlayerRow(
                                uuid, player.getName(), null, false, 0, now, now));
                    }
                    am.getLogDAO().insert(uuid, player.getName(), ip, now, "SUCCESS", "bedrock");
                    am.getIpHistoryDAO().recordLogin(uuid, player.getName(), ip);
                } catch (SQLException ignored) {
                }
            });
            plugin.getLogger().info(player.getName() + " = pemain Bedrock (Floodgate) — auto-auth, tidak wajib login.");
            notifyAdminUpdate(player);
            return;
        }

        // Mode packet: auto-login jika lolos verifikasi kriptografis Mojang pada koneksi ini
        if (!isBedrock
                && "packet".equals(plugin.getPremiumDetection().getEffectiveMode())
                && plugin.getPremiumDetection().consumeVerifiedPremium(uuid)) {
            am.markAuthenticated(uuid);
            am.setPremiumStatus(uuid, true);
            am.setRegisteredCached(uuid, true);
            String ip = ipOf(player);

            plugin.getLang().send(player, "login.premium-auto", "player", player.getName());
            plugin.getServer().getPluginManager().callEvent(
                    new net.aikeigroup.akgauth.api.events.PlayerAuthenticatedEvent(player, true));

            var lp = plugin.getLuckPermsHook();
            if (lp != null && lp.isActive()) {
                String premiumGroup = plugin.getAkgauthConfig().getLuckPermsPremiumGroup();
                if (!premiumGroup.isEmpty()) {
                    lp.setPrimaryGroup(uuid, premiumGroup);
                }
            }

            plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> {
                try {
                    long now = System.currentTimeMillis();
                    var existing = am.getPlayerDAO().findByUuid(uuid);
                    if (existing.isEmpty()) {
                        am.getPlayerDAO().insert(new PlayerDAO.PlayerRow(
                                uuid, player.getName(), null, true, now, now, now));
                    } else {
                        if (!existing.get().premium()) {
                            am.getPlayerDAO().setPremium(uuid, true, now);
                        }
                        am.getPlayerDAO().touchLogin(uuid, player.getName(), now);
                    }
                    am.getLogDAO().insert(uuid, player.getName(), ip, now, "SUCCESS", "premium-auto");
                    am.getIpHistoryDAO().recordLogin(uuid, player.getName(), ip);
                } catch (SQLException ignored) {
                }
            });
            plugin.getLogger().info(player.getName() + " = akun premium terverifikasi (packet) — auto-login.");
            notifyAdminUpdate(player);
            return;
        }

        notifyAdminUpdate(player);

        // KEAMANAN (fail-closed): pemain LANGSUNG di-freeze DAN dialog/UI
        // auth LANGSUNG ditampilkan di sini (instan, tidak menunggu async) —
        // supaya tidak ada jeda tanpa prompt. Status "terdaftar?" sudah
        // di-preload di AsyncPlayerPreLoginEvent, jadi title register-vs-login
        // sudah benar sejak freeze pertama.
        boolean mustRegister = !am.isRegistered(uuid);
        freeze(player, mustRegister);
        plugin.getUiManager().showAuthPrompt(player, mustRegister, isBedrock);

        plugin.getLogger().info(player.getName() + " di-freeze & diminta "
                + (mustRegister ? "register" : "login") + " (bedrock=" + isBedrock + ").");

        plugin.getServer().getPluginManager().callEvent(
                new net.aikeigroup.akgauth.api.events.PlayerPreAuthEvent(player));

        scheduleTimeoutKick(player);
    }

    private void notifyAdminUpdate(Player player) {
        var uc = plugin.getUpdateChecker();
        if (uc == null || !plugin.getAkgauthConfig().isAutoUpdateNotifyAdmins()) return;
        if (!player.hasPermission("akgauth.admin") || !uc.isUpdateAvailable()) return;

        var info = uc.getLatestUpdate();
        if (info == null) return;
        if (uc.isDownloaded()) {
            plugin.getLang().send(player, "authadmin.update.downloaded", "latest", info.latestVersion());
        } else {
            plugin.getLang().send(player, "authadmin.update.available",
                    "latest", info.latestVersion(),
                    "current", plugin.getPluginMeta().getVersion(),
                    "url", info.releaseUrl());
        }
    }

    // ---------- Freeze ----------

    /**
     * Freeze total: invalidasi status auth + blindness + hide dari pemain lain
     * (dan sembunyikan pemain lain dari dirinya) + title/subtitle statis.
     * Berbasis UUID — aman untuk nama Bedrock ber-prefix "." (Geyser).
     */
    public void freeze(Player player, boolean mustRegister) {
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

    // Blokir SEMUA klik inventory saat freeze (kecuali AnvilUI auth internal plugin) —
    // pemain belum login tidak boleh memindahkan, mengambil, melempar, atau crafting item.
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onInventoryClick(org.bukkit.event.inventory.InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player p)) return;
        if (!isFrozen(p)) return;
        if (plugin.getUiManager().isAuthUiActive(p.getUniqueId())
                && event.getInventory().getType() == org.bukkit.event.inventory.InventoryType.ANVIL
                && plugin.getAkgauthConfig().getJavaUI().equals("anvil")) {
            return;
        }
        event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onSwapHandItems(org.bukkit.event.player.PlayerSwapHandItemsEvent event) {
        if (isFrozen(event.getPlayer())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onVehicleEnter(org.bukkit.event.vehicle.VehicleEnterEvent event) {
        if (event.getEntered() instanceof Player p && isFrozen(p)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onTeleport(org.bukkit.event.player.PlayerTeleportEvent event) {
        if (isFrozen(event.getPlayer())
                && event.getCause() != org.bukkit.event.player.PlayerTeleportEvent.TeleportCause.PLUGIN) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onPortal(org.bukkit.event.player.PlayerPortalEvent event) {
        if (isFrozen(event.getPlayer())) {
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

    @EventHandler(priority = EventPriority.LOWEST)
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
            String canonical = canonicalCommand(first);
            // Mask password di message event SEBELUM cancel, supaya plugin lain
            // yang mendengarkan PlayerCommandPreprocessEvent (mis. logger/anti-cheat)
            // TIDAK melihat password — setCancelled saja tidak menyembunyikan
            // message dari listener lain.
            event.setMessage(maskSensitiveCommand(canonical, args));
            event.setCancelled(true);
            plugin.getAuthCommands().handleCommand(player, canonical, args);
            return;
        }

        // /authadmin juga di-intercept (resetpassword <player> <newpass> membawa password).
        if (first.equals("authadmin")) {
            String[] args = parseArgs(event.getMessage(), first);
            event.setMessage(maskSensitiveCommand(first, args));
            event.setCancelled(true);
            plugin.getAdminCommands().onCommand(player,
                    org.bukkit.Bukkit.getPluginCommand("authadmin"),
                    "authadmin", args);
            return;
        }

        // Saat freeze, blokir semua command lain
        if (isFrozen(player)) {
            event.setCancelled(true);
            player.sendMessage(plugin.getLang().prefixed("freeze.action-blocked"));
        }
    }

    /**
     * Ganti argumen sensitif (password) dengan asterisk pada message event.
     * Berlaku untuk command yang membawa password sebagai argumen:
     *   /login <pass> [2fa]           -> arg ke-0
     *   /register <pass> <confirm>    -> arg ke-0 dan ke-1
     *   /changepassword <old> <new>   -> arg ke-0 dan ke-1
     *   /unregister <pass>            -> arg ke-0
     *   /authlink <user> <pass>       -> arg ke-1
     *   /2fa disable|verify <code>    -> arg terakhir (kode 2FA)
     *   /authadmin resetpassword <player> <newpass> -> arg ke-2
     */
    private String maskSensitiveCommand(String first, String[] args) {
        int[] maskIdx;
        switch (first) {
            case "login", "unregister", "cracked" -> maskIdx = new int[]{0};
            case "premium" -> maskIdx = (args.length >= 2 && args[1].equalsIgnoreCase("confirm"))
                    ? new int[]{0} : new int[]{};
            case "register", "changepassword" -> maskIdx = new int[]{0, 1};
            case "authlink" -> maskIdx = new int[]{1};
            case "2fa" -> maskIdx = (args.length > 1) ? new int[]{args.length - 1} : new int[]{};
            case "authadmin" -> {
                if (args.length > 2 && args[0].equalsIgnoreCase("resetpassword")) {
                    maskIdx = new int[]{2};
                } else {
                    maskIdx = new int[]{};
                }
            }
            default -> maskIdx = new int[]{};
        }
        StringBuilder sb = new StringBuilder("/").append(first);
        for (int i = 0; i < args.length; i++) {
            sb.append(' ');
            boolean mask = false;
            for (int idx : maskIdx) {
                if (idx == i) {
                    mask = true;
                    break;
                }
            }
            sb.append(mask ? "*****" : args[i]);
        }
        return sb.toString();
    }

    private boolean isAuthCommand(String name) {
        // Termasuk alias: /l (login), /reg (register)
        return name.equals("login") || name.equals("l") || name.equals("register")
                || name.equals("reg") || name.equals("logout")
                || name.equals("2fa") || name.equals("changepassword")
                || name.equals("unregister") || name.equals("authlink")
                || name.equals("sessions") || name.equals("premium")
                || name.equals("cracked");
    }

    /**
     * Petakan alias ke nama command utama (untuk handleCommand + masking).
     */
    private String canonicalCommand(String name) {
        if (name.equals("l")) return "login";
        if (name.equals("reg")) return "register";
        return name;
    }

    private String[] parseArgs(String message, String first) {
        // Cari "/<command>" di message ASLI dengan pencocokan case-insensitive
        // (pemain bisa mengetik "/Login pass" atau "/LOGIN pass") — potong sampai
        // akhir command, sisanya adalah argumen. Preserve case argumen (password!).
        String msg = message;
        int idx = -1;
        String prefix = "/" + first;
        for (int i = 0; i <= msg.length() - prefix.length(); i++) {
            if (msg.regionMatches(true, i, prefix, 0, prefix.length())) {
                // pastikan ini batas command (bukan "/loginfake"): karakter setelah
                // command harus spasi/akhir, dan sebelumnya harus awal atau spasi
                int after = i + prefix.length();
                boolean boundary = after >= msg.length() || msg.charAt(after) == ' ';
                boolean beforeOk = i == 0 || msg.charAt(i - 1) == ' ';
                if (boundary && beforeOk) {
                    idx = i;
                    break;
                }
            }
        }
        if (idx < 0) return new String[0];
        String rest = msg.substring(idx + prefix.length()).trim();
        if (rest.isEmpty()) return new String[0];
        return rest.split("\\s+");
    }

    // ---------- Quit: bersihkan status (PRD 13.5 aturan 2) ----------

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        UUID uuid = event.getPlayer().getUniqueId();
        plugin.getAuthManager().invalidate(uuid);
        // Bersihkan state freeze (FreezeManager.unfreeze mengecek isOnline di dalamnya,
        // jadi aman dipanggil saat quit — hanya membersihkan set frozen + task title).
        plugin.getFreezeManager().unfreeze(event.getPlayer());
        // Tutup UI auth (dialog/anvil) supaya tidak "nyangkut" jika pemain reconnect.
        plugin.getUiManager().close(event.getPlayer());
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
