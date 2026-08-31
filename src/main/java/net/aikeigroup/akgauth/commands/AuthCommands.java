package net.aikeigroup.akgauth.commands;

import net.aikeigroup.akgauth.AKGAuthPlugin;
import net.aikeigroup.akgauth.core.AuthManager;
import net.aikeigroup.akgauth.core.Lang;
import net.aikeigroup.akgauth.security.SessionManager;
import net.aikeigroup.akgauth.security.TwoFactorAuth;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

import java.sql.SQLException;
import java.util.List;
import java.util.UUID;

/**
 * Perintah pemain: register, login, changepassword, unregister, 2fa, premium, authlink, sessions.
 */
public class AuthCommands implements CommandExecutor, TabCompleter {

    private final AKGAuthPlugin plugin;

    public AuthCommands(AKGAuthPlugin plugin) {
        this.plugin = plugin;
    }

    public void register() {
        plugin.getCommand("register").setExecutor(this);
        plugin.getCommand("login").setExecutor(this);
        plugin.getCommand("changepassword").setExecutor(this);
        plugin.getCommand("unregister").setExecutor(this);
        plugin.getCommand("2fa").setExecutor(this);
        plugin.getCommand("premium").setExecutor(this);
        plugin.getCommand("authlink").setExecutor(this);
        plugin.getCommand("sessions").setExecutor(this);
    }

    public void reload() {
        // tidak ada state yang perlu di-reload selain config (sudah di reloadAll)
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command,
                             @NotNull String label, @NotNull String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(plugin.getLang().msg("errors.player-only"));
            return true;
        }
        return handleCommand(player, command.getName(), args);
    }

    /**
     * Handler langsung dari Player (tidak lewat command dispatcher).
     * Dipakai oleh interceptor PlayerCommandPreprocessEvent agar password
     * TIDAK pernah tampil di log console (log-commands spigot).
     * @return true jika command dikenali & diproses.
     */
    public boolean handleCommand(Player player, String name, String[] args) {
        return switch (name.toLowerCase()) {
            case "register" -> register(player, args);
            case "login" -> login(player, args);
            case "changepassword" -> changePassword(player, args);
            case "unregister" -> unregister(player, args);
            case "2fa" -> twofa(player, args);
            case "premium" -> premium(player, args);
            case "authlink" -> authlink(player, args);
            case "sessions" -> sessions(player, args);
            default -> false;
        };
    }

    // ---------- /register ----------

    private boolean register(Player player, String[] args) {
        Lang lang = plugin.getLang();
        AuthManager am = plugin.getAuthManager();
        UUID uuid = player.getUniqueId();

        // pemain Bedrock auto-auth tidak perlu register
        if (am.isBedrock(uuid) && plugin.getAkgauthConfig().isBedrockAutoAuthenticate()) {
            lang.send(player, "login.not-required");
            return true;
        }
        if (am.isRegistered(uuid)) {
            lang.send(player, "register.already");
            return true;
        }
        // Premium TETAP boleh register password cadangan — mode trust tidak auto-login,
        // jadi akun premium butuh password seperti akun lain.
        // (Tidak ada pesan "sudah auto-login" di sini karena itu hanya untuk mode packet
        // yang sudah di-authenticate di join.)

        int min = plugin.getAkgauthConfig().getPasswordMinLength();
        boolean confirm = plugin.getAkgauthConfig().isRequireConfirm();
        if (confirm && args.length < 2) {
            lang.send(player, "register.usage");
            return true;
        }
        if (!confirm && args.length < 1) {
            lang.send(player, "register.usage");
            return true;
        }
        String password = args[0];
        if (confirm && !password.equals(args[1])) {
            lang.send(player, "register.mismatch");
            return true;
        }
        if (password.length() < min) {
            lang.send(player, "register.too-short", "min", String.valueOf(min));
            return true;
        }
        if (!am.getHasher().isValidFormat(password)) {
            lang.send(player, "register.invalid-char");
            return true;
        }

        // batas akun per IP (PRD 13.3) — selalu aktif, bukan hanya saat anti-bot mode
        String ip = ipOf(player);
        if (!plugin.getAntiBot().tryRegisterAccount(ip)) {
            lang.send(player, "antibot.ip-limit");
            return true;
        }

        boolean premiumStatus = Boolean.TRUE.equals(am.getPremiumStatus(uuid));
        plugin.getAuthManager().registerAsync(uuid, player.getName(), password, premiumStatus, ip, "java", ok -> {
            if (ok) {
                plugin.getUiManager().close(player);
                plugin.getListener().unfreeze(player);
                lang.send(player, "register.success");
                // un-freeze
                plugin.getAuthManager().markAuthenticated(uuid);
            } else {
                lang.send(player, "errors.db-error");
            }
        });
        return true;
    }

    // ---------- /login ----------

    private boolean login(Player player, String[] args) {
        Lang lang = plugin.getLang();
        AuthManager am = plugin.getAuthManager();
        UUID uuid = player.getUniqueId();

        if (am.isAuthenticated(uuid)) {
            lang.send(player, "login.already");
            return true;
        }
        if (!am.isRegistered(uuid)) {
            lang.send(player, "login.not-registered");
            return true;
        }

        // Tantangan pasca-lockout (PRD 13.2): jika ada captcha pending, verifikasi dulu
        if (plugin.getRateLimiter().hasPendingCaptcha(uuid)) {
            if (args.length < 1) {
                lang.send(player, "register.captcha", "code", plugin.getRateLimiter().getPendingCaptcha(uuid));
                return true;
            }
            if (!plugin.getRateLimiter().verifyCaptcha(uuid, args[0])) {
                lang.send(player, "register.captcha-wrong");
                return true;
            }
            lang.send(player, "login.usage");
            return true;
        }

        if (args.length < 1) {
            lang.send(player, "login.usage");
            return true;
        }
        String password = args[0];
        String twoFactor = args.length > 1 ? args[1] : null;

        // Login async: hashing Argon2 tidak memblokir main thread
        plugin.getAuthManager().loginAsync(uuid, player.getName(), password, twoFactor, ipOf(player), "java", result -> {
            switch (result) {
                case SUCCESS -> {
                    plugin.getUiManager().close(player);
                    plugin.getListener().unfreeze(player);
                    lang.send(player, "login.success", "player", player.getName());
                }
                case WRONG_PASSWORD -> {
                    if (plugin.getRateLimiter().check(uuid, ipOf(player)) < 0) {
                        // terbitkan tantangan angka acak setelah lockout
                        String code = plugin.getRateLimiter().issueCaptcha(uuid);
                        lang.send(player, "register.captcha", "code", code);
                        long mins = plugin.getRateLimiter().getLockedMinutesRemaining(uuid, ipOf(player));
                        lang.send(player, "login.locked", "minutes", String.valueOf(mins));
                    } else {
                        lang.send(player, "login.wrong");
                    }
                }
                case NOT_REGISTERED -> lang.send(player, "login.not-registered");
                case LOCKED -> {
                    String code = plugin.getRateLimiter().issueCaptcha(uuid);
                    lang.send(player, "register.captcha", "code", code);
                    long mins = plugin.getRateLimiter().getLockedMinutesRemaining(uuid, ipOf(player));
                    lang.send(player, "login.locked", "minutes", String.valueOf(mins));
                }
                case DELAYED -> {
                    long delay = plugin.getRateLimiter().check(uuid, ipOf(player));
                    lang.send(player, "login.delay", "seconds", String.valueOf(delay));
                }
                case WRONG_2FA -> lang.send(player, "twofa.wrong-code");
                case TWOFA_REQUIRED -> lang.send(player, "twofa.required");
                case ERROR -> lang.send(player, "errors.db-error");
            }
        });
        return true;
    }

    // ---------- /changepassword ----------

    private boolean changePassword(Player player, String[] args) {
        Lang lang = plugin.getLang();
        AuthManager am = plugin.getAuthManager();
        UUID uuid = player.getUniqueId();
        // KEAMANAN: wajib sudah login — mencegah siapa pun yang memakai nama korban
        // (sebelum login) mengganti password korban.
        if (!am.isAuthenticated(uuid)) {
            lang.send(player, "errors.not-authenticated");
            return true;
        }
        if (args.length < 2) {
            lang.send(player, "changepassword.usage");
            return true;
        }
        try {
            var opt = am.getPlayerDAO().findByUuid(uuid);
            if (opt.isEmpty() || opt.get().passwordHash() == null) {
                lang.send(player, "login.not-registered");
                return true;
            }
            if (!am.getHasher().verify(args[0], opt.get().passwordHash())) {
                lang.send(player, "changepassword.wrong-old");
                return true;
            }
            if (!am.getHasher().isValidFormat(args[1])) {
                lang.send(player, "register.invalid-char");
                return true;
            }
            am.getPlayerDAO().updatePassword(uuid, am.getHasher().hash(args[1]));
            lang.send(player, "changepassword.success");
        } catch (SQLException e) {
            lang.send(player, "errors.db-error");
        }
        return true;
    }

    // ---------- /unregister ----------

    private boolean unregister(Player player, String[] args) {
        Lang lang = plugin.getLang();
        AuthManager am = plugin.getAuthManager();
        UUID uuid = player.getUniqueId();
        // KEAMANAN: wajib sudah login — mencegah penghapusan akun oleh pihak yang
        // belum terbukti pemiliknya.
        if (!am.isAuthenticated(uuid)) {
            lang.send(player, "errors.not-authenticated");
            return true;
        }
        if (!plugin.getAkgauthConfig().isAllowSelfUnregister()) {
            lang.send(player, "unregister.disabled");
            return true;
        }
        if (args.length < 1) {
            lang.send(player, "unregister.usage");
            return true;
        }
        try {
            var opt = am.getPlayerDAO().findByUuid(uuid);
            if (opt.isEmpty() || opt.get().passwordHash() == null) {
                lang.send(player, "login.not-registered");
                return true;
            }
            if (!am.getHasher().verify(args[0], opt.get().passwordHash())) {
                lang.send(player, "unregister.wrong");
                return true;
            }
            am.getPlayerDAO().delete(uuid);
            plugin.getSessionManager().revokeAll(uuid);
            lang.send(player, "unregister.success");
            player.kick(plugin.getLang().msg("unregister.success"));
        } catch (SQLException e) {
            lang.send(player, "errors.db-error");
        }
        return true;
    }

    // ---------- /2fa ----------

    private boolean twofa(Player player, String[] args) {
        Lang lang = plugin.getLang();
        AuthManager am = plugin.getAuthManager();
        TwoFactorAuth tfa = plugin.getTwoFactorAuth();
        UUID uuid = player.getUniqueId();
        if (!tfa.isEnabled()) {
            lang.send(player, "twofa.disabled");
            return true;
        }
        if (args.length < 1) {
            lang.send(player, "twofa.usage");
            return true;
        }
        // KEAMANAN: kelola 2FA hanya setelah autentikasi.
        // Mencegah penyerang mengaktifkan 2FA miliknya di akun korban saat
        // korban belum login (sabotase/ransom).
        if (!am.isAuthenticated(uuid)) {
            lang.send(player, "errors.not-authenticated");
            return true;
        }
        try {
            switch (args[0].toLowerCase()) {
                case "enable" -> {
                    if (tfa.isEnabledFor(uuid)) {
                        lang.send(player, "twofa.already-enabled");
                    } else {
                        String secret = tfa.enable(uuid);
                        lang.send(player, "twofa.enabled", "secret", secret);
                        player.sendMessage(plugin.getLang().msg("twofa.qr", "qr", tfa.qrDataUri(uuid, secret)));
                    }
                }
                case "disable" -> {
                    if (!tfa.isEnabledFor(uuid)) {
                        lang.send(player, "twofa.not-enabled");
                    } else if (args.length < 2 || !tfa.verifyCode(uuid, args[1])) {
                        lang.send(player, "twofa.code-required");
                    } else {
                        tfa.disable(uuid);
                        lang.send(player, "twofa.disabled");
                    }
                }
                case "verify" -> {
                    if (args.length < 2) {
                        lang.send(player, "twofa.code-required");
                    } else if (tfa.verifyCode(uuid, args[1])) {
                        lang.send(player, "twofa.verify-success");
                    } else {
                        lang.send(player, "twofa.verify-fail");
                    }
                }
                default -> lang.send(player, "twofa.usage");
            }
        } catch (SQLException e) {
            lang.send(player, "errors.db-error");
        }
        return true;
    }

    // ---------- /premium confirm ----------

    private boolean premium(Player player, String[] args) {
        Lang lang = plugin.getLang();
        if (args.length < 1 || !args[0].equalsIgnoreCase("confirm")) {
            lang.send(player, "premium.status", "player", player.getName(),
                    "status", String.valueOf(Boolean.TRUE.equals(plugin.getAuthManager().getPremiumStatus(player.getUniqueId()))));
            return true;
        }
        // verifikasi ulang manual (async HTTP, lalu kembali ke main thread)
        // KEAMANAN: hasil cek nama via Mojang API hanyalah LABEL status premium —
        // TIDAK membuktikan kepemilikan akun, jadi TIDAK PERNAH auto-login.
        // Hasil disimpan permanen ke database (is_premium) sebagai label.
        plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> {
            boolean premium = plugin.getPremiumDetection().isPremiumName(player.getName());
            plugin.getPremiumDetection().cacheResult(player.getUniqueId(), premium);
            try {
                // Simpan permanen (buat record jika belum ada)
                var row = plugin.getAuthManager().getPlayerDAO().findByUuid(player.getUniqueId());
                long now = System.currentTimeMillis();
                if (row.isEmpty()) {
                    plugin.getAuthManager().getPlayerDAO().insert(new net.aikeigroup.akgauth.database.PlayerDAO.PlayerRow(
                            player.getUniqueId(), player.getName(), null, premium, premium ? now : 0, now, now));
                } else {
                    plugin.getAuthManager().getPlayerDAO().setPremium(player.getUniqueId(), premium, now);
                }
            } catch (SQLException e) {
                plugin.getLogger().warning("Gagal simpan status premium " + player.getName() + ": " + e.getMessage());
            }
            plugin.getServer().getScheduler().runTask(plugin, () -> {
                plugin.getAuthManager().setPremiumStatus(player.getUniqueId(), premium);
                lang.send(player, "premium.confirm-success", "status", premium ? "premium" : "cracked");
            });
        });
        return true;
    }

    // ---------- /authlink (Bedrock) ----------

    private boolean authlink(Player player, String[] args) {
        Lang lang = plugin.getLang();
        AuthManager am = plugin.getAuthManager();
        UUID uuid = player.getUniqueId();
        if (!am.isBedrock(uuid)) {
            lang.send(player, "authlink.not-bedrock");
            return true;
        }
        if (!plugin.getAkgauthConfig().isAccountLinkingAllowed()) {
            lang.send(player, "authlink.failed");
            return true;
        }
        if (am.isBedrockLinked(uuid)) {
            lang.send(player, "authlink.already-linked");
            return true;
        }
        if (args.length < 2) {
            lang.send(player, "authlink.usage");
            return true;
        }
        // verifikasi kredensial akun Java lalu tautkan
        String javaName = args[0];
        String password = args[1];
        plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                var javaRow = am.getPlayerDAO().findByUsername(javaName);
                if (javaRow.isEmpty() || !am.getHasher().verify(password, javaRow.get().passwordHash())) {
                    plugin.getServer().getScheduler().runTask(plugin, () -> lang.send(player, "authlink.failed"));
                    return;
                }
                UUID javaUuid = javaRow.get().uuid();
                boolean ok = am.linkBedrock(uuid, javaUuid);
                plugin.getServer().getScheduler().runTask(plugin, () -> {
                    if (ok) {
                        lang.send(player, "authlink.success", "java", javaName);
                    } else {
                        lang.send(player, "authlink.failed");
                    }
                });
            } catch (SQLException e) {
                plugin.getServer().getScheduler().runTask(plugin, () -> lang.send(player, "errors.db-error"));
            }
        });
        return true;
    }

    // ---------- /sessions ----------

    private boolean sessions(Player player, String[] args) {
        Lang lang = plugin.getLang();
        UUID uuid = player.getUniqueId();
        // KEAMANAN: daftar sesi berisi IP; hanya untuk pemain yang sudah
        // terautentikasi (mencegah bocor info sebelum login).
        if (!plugin.getAuthManager().isAuthenticated(uuid)) {
            lang.send(player, "errors.not-authenticated");
            return true;
        }
        try {
            var sessions = plugin.getSessionManager().getSessions(uuid);
            if (sessions.isEmpty()) {
                lang.send(player, "sessions.empty");
                return true;
            }
            lang.send(player, "sessions.header");
            for (var s : sessions) {
                String expires = new java.text.SimpleDateFormat("dd-MM-yyyy HH:mm")
                        .format(new java.util.Date(s.expiresAt()));
                lang.sendRaw(player, "sessions.entry",
                        "ip", s.ip(), "device", s.deviceType(), "expires", expires);
            }
            // revoke via /sessions revoke <ip>
            if (args.length == 2 && args[0].equalsIgnoreCase("revoke")) {
                String ip = args[1];
                for (var s : sessions) {
                    if (s.ip().equals(ip)) {
                        plugin.getSessionManager().revokeToken(uuid, s.token());
                        lang.send(player, "sessions.revoked", "ip", ip);
                    }
                }
            }
        } catch (SQLException e) {
            lang.send(player, "errors.db-error");
        }
        return true;
    }

    // ---------- helpers ----------

    private boolean hasBackupPassword(Player player) {
        try {
            var row = plugin.getAuthManager().getPlayerDAO().findByUuid(player.getUniqueId());
            return row.isPresent() && row.get().passwordHash() != null;
        } catch (SQLException e) {
            return false;
        }
    }

    private String ipOf(Player player) {
        return player.getAddress() == null ? "unknown" : player.getAddress().getAddress().getHostAddress();
    }

    @Override
    public List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command,
                                      @NotNull String alias, @NotNull String[] args) {
        if (command.getName().equalsIgnoreCase("2fa") && args.length == 1) {
            return List.of("enable", "disable", "verify");
        }
        return List.of();
    }
}
