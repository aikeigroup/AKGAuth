package net.aikeigroup.akgauth.commands;

import net.aikeigroup.akgauth.AKGAuthPlugin;
import net.aikeigroup.akgauth.core.AuthManager;
import net.aikeigroup.akgauth.core.Lang;
import net.aikeigroup.akgauth.database.IpHistoryDAO;
import net.aikeigroup.akgauth.database.LogDAO;
import net.aikeigroup.akgauth.database.PlayerDAO;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Perintah admin: /authadmin forcelogin|unregister|resetpassword|setpremium|migrate|logs|reload.
 */
public class AdminCommands implements CommandExecutor, TabCompleter {

    private final AKGAuthPlugin plugin;
    // Debounce anti-double-execution (sama seperti AuthCommands): interceptor
    // memproses /authadmin langsung, lalu dispatcher bisa memanggil onCommand lagi.
    private final java.util.concurrent.ConcurrentHashMap<CommandSender, Long> lastProcessedAt = new java.util.concurrent.ConcurrentHashMap<>();
    private static final long DEBOUNCE_MS = 750;

    public AdminCommands(AKGAuthPlugin plugin) {
        this.plugin = plugin;
    }

    private boolean tryBeginProcess(CommandSender sender) {
        long now = System.currentTimeMillis();
        Long last = lastProcessedAt.put(sender, now);
        return last == null || (now - last) > DEBOUNCE_MS;
    }

    public void register() {
        plugin.getCommand("authadmin").setExecutor(this);
        plugin.getCommand("authadmin").setTabCompleter(this);
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command,
                             @NotNull String label, @NotNull String[] args) {
        if (!sender.hasPermission("akgauth.admin")) {
            plugin.getLang().send(sender, "authadmin.no-permission");
            return true;
        }
        // Debounce: jika command baru saja diproses oleh interceptor
        // PlayerCommandPreprocessEvent (dispatch ganda), skip eksekusi kedua.
        if (!tryBeginProcess(sender)) {
            return true;
        }
        if (args.length < 1) {
            plugin.getLang().sendRaw(sender, "authadmin.help");
            return true;
        }
        return switch (args[0].toLowerCase()) {
            case "forcelogin" -> forcelogin(sender, args);
            case "logout" -> logout(sender, args);
            case "logoutall" -> logoutall(sender);
            case "unregister" -> unregister(sender, args);
            case "resetpassword" -> resetpassword(sender, args);
            case "setpremium" -> setpremium(sender, args);
            case "migrate" -> migrate(sender, args);
            case "logs" -> logs(sender, args);
            case "alts" -> alts(sender, args);
            case "iphistory" -> iphistory(sender, args);
            case "update" -> update(sender, args);
            case "reload" -> reload(sender);
            default -> {
                plugin.getLang().sendRaw(sender, "authadmin.help");
                yield true;
            }
        };
    }

    // ---------- /authadmin logout <player> ----------

    /**
     * Force logout satu pemain: revoke SEMUA sesi + invalidasi status auth
     * + kick (agar dia tidak bisa lanjut main tanpa login ulang).
     */
    private boolean logout(CommandSender sender, String[] args) {
        Lang lang = plugin.getLang();
        if (args.length < 2) {
            lang.sendRaw(sender, "authadmin.help");
            return true;
        }
        Player target = Bukkit.getPlayerExact(args[1]);
        if (target == null) {
            lang.sendRaw(sender, "authadmin.logout", "player", args[1]);
            return true;
        }
        UUID uuid = target.getUniqueId();
        String name = target.getName();
        plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                plugin.getSessionManager().revokeAll(uuid);
            } catch (SQLException e) {
                plugin.getLogger().warning("Gagal revoke sesi utk " + name + ": " + e.getMessage());
            }
            plugin.getServer().getScheduler().runTask(plugin, () -> {
                if (!target.isOnline()) return;
                plugin.getAuthManager().invalidate(uuid);
                plugin.getUiManager().close(target);
                plugin.getListener().freeze(target, false);
                target.kick(plugin.getLang().msg("authadmin.logout-kick"));
            });
        });
        lang.send(sender, "authadmin.logout", "player", name);
        return true;
    }

    // ---------- /authadmin logoutall ----------

    /**
     * Force logout SEMUA pemain online: revoke sesi + invalidasi + kick semua.
     */
    private boolean logoutall(CommandSender sender) {
        Lang lang = plugin.getLang();
        java.util.List<Player> targets = new java.util.ArrayList<>(Bukkit.getOnlinePlayers());
        if (targets.isEmpty()) {
            lang.sendRaw(sender, "authadmin.logoutall-empty");
            return true;
        }
        plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> {
            for (Player target : targets) {
                try {
                    plugin.getSessionManager().revokeAll(target.getUniqueId());
                } catch (SQLException e) {
                    plugin.getLogger().warning("Gagal revoke sesi utk " + target.getName() + ": " + e.getMessage());
                }
            }
            plugin.getServer().getScheduler().runTask(plugin, () -> {
                for (Player target : targets) {
                    if (!target.isOnline()) continue;
                    plugin.getAuthManager().invalidate(target.getUniqueId());
                    plugin.getUiManager().close(target);
                    plugin.getListener().freeze(target, false);
                    target.kick(plugin.getLang().msg("authadmin.logout-kick"));
                }
            });
        });
        lang.send(sender, "authadmin.logoutall", "count", String.valueOf(targets.size()));
        return true;
    }

    private boolean forcelogin(CommandSender sender, String[] args) {
        Lang lang = plugin.getLang();
        if (args.length < 2) {
            lang.send(sender, "authadmin.help");
            return true;
        }
        Player target = Bukkit.getPlayerExact(args[1]);
        if (target == null) {
            lang.sendRaw(sender, "authadmin.forcelogin", "player", args[1]);
            return true;
        }
        plugin.getAuthManager().markAuthenticated(target.getUniqueId());
        plugin.getUiManager().close(target);
        plugin.getListener().unfreeze(target);
        lang.send(sender, "authadmin.forcelogin", "player", target.getName());
        return true;
    }

    private boolean unregister(CommandSender sender, String[] args) {
        Lang lang = plugin.getLang();
        if (args.length < 2) {
            lang.sendRaw(sender, "authadmin.help");
            return true;
        }
        try {
            Optional<PlayerDAO.PlayerRow> row = plugin.getAuthManager().getPlayerDAO().findByUsername(args[1]);
            if (row.isEmpty()) {
                lang.sendRaw(sender, "authadmin.unregister", "player", args[1]);
                return true;
            }
            plugin.getAuthManager().getPlayerDAO().delete(row.get().uuid());
            plugin.getSessionManager().revokeAll(row.get().uuid());
            lang.send(sender, "authadmin.unregister", "player", args[1]);
        } catch (SQLException e) {
            lang.send(sender, "errors.db-error");
        }
        return true;
    }

    private boolean resetpassword(CommandSender sender, String[] args) {
        Lang lang = plugin.getLang();
        if (args.length < 3) {
            lang.sendRaw(sender, "authadmin.help");
            return true;
        }
        // Cari pemain dulu (query ringan di main thread OK), lalu hash + update
        // password ASYNC (Argon2 berat tidak boleh memblokir main thread).
        try {
            Optional<PlayerDAO.PlayerRow> row = plugin.getAuthManager().getPlayerDAO().findByUsername(args[1]);
            if (row.isEmpty()) {
                lang.sendRaw(sender, "authadmin.resetpassword", "player", args[1]);
                return true;
            }
            UUID uuid = row.get().uuid();
            String newPass = args[2];
            String username = args[1];
            plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> {
                try {
                    plugin.getAuthManager().getPlayerDAO().updatePassword(
                            uuid, plugin.getAuthManager().getHasher().hash(newPass));
                    // invalidate cache "terdaftar" (biar isRegistered ter-refresh)
                    plugin.getAuthManager().invalidateRegistered(uuid);
                    // KEAMANAN: reset password = cabut SEMUA sesi akun tsb —
                    // token lama tidak boleh auto-login lagi.
                    try {
                        plugin.getSessionManager().revokeAll(uuid);
                    } catch (SQLException ex) {
                        plugin.getLogger().warning("Gagal revoke sesi saat reset password " + username + ": " + ex.getMessage());
                    }
                    plugin.getServer().getScheduler().runTask(plugin, () ->
                            lang.send(sender, "authadmin.resetpassword", "player", username));
                } catch (SQLException e) {
                    plugin.getServer().getScheduler().runTask(plugin, () ->
                            lang.send(sender, "errors.db-error"));
                }
            });
        } catch (SQLException e) {
            lang.send(sender, "errors.db-error");
        }
        return true;
    }

    private boolean setpremium(CommandSender sender, String[] args) {
        Lang lang = plugin.getLang();
        if (args.length < 3 || (!args[2].equalsIgnoreCase("true") && !args[2].equalsIgnoreCase("false"))) {
            lang.sendRaw(sender, "authadmin.help");
            return true;
        }
        boolean premium = Boolean.parseBoolean(args[2]);
        try {
            Optional<PlayerDAO.PlayerRow> row = plugin.getAuthManager().getPlayerDAO().findByUsername(args[1]);
            if (row.isEmpty()) {
                lang.sendRaw(sender, "authadmin.unregister", "player", args[1]);
                return true;
            }
            plugin.getAuthManager().getPlayerDAO().setPremium(row.get().uuid(), premium, System.currentTimeMillis());
            plugin.getAuthManager().setPremiumStatus(row.get().uuid(), premium);
            lang.send(sender, "authadmin.setpremium", "player", args[1], "status", String.valueOf(premium));
        } catch (SQLException e) {
            lang.send(sender, "errors.db-error");
        }
        return true;
    }

    private boolean migrate(CommandSender sender, String[] args) {
        Lang lang = plugin.getLang();
        if (args.length < 2) {
            lang.send(sender, "authadmin.migrate.usage");
            return true;
        }
        String source = args[1];
        plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> {
            int count;
            try {
                count = new net.aikeigroup.akgauth.migration.MigrationTool(plugin).migrate(source);
            } catch (Exception e) {
                plugin.getLogger().severe("Migrasi gagal: " + e.getMessage());
                plugin.getServer().getScheduler().runTask(plugin, () -> lang.send(sender, "errors.db-error"));
                return;
            }
            final int c = count;
            plugin.getServer().getScheduler().runTask(plugin, () ->
                    lang.send(sender, "authadmin.migrate.done", "source", source, "count", String.valueOf(c)));
        });
        return true;
    }

    private boolean logs(CommandSender sender, String[] args) {
        Lang lang = plugin.getLang();
        if (args.length < 2) {
            lang.sendRaw(sender, "authadmin.help");
            return true;
        }
        plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                List<LogDAO.LogRow> logs = plugin.getAuthManager().getLogDAO().findByUsername(args[1], 15);
                if (logs.isEmpty()) {
                    plugin.getServer().getScheduler().runTask(plugin, () -> lang.send(sender, "authadmin.logs.empty"));
                    return;
                }
                plugin.getServer().getScheduler().runTask(plugin, () -> {
                    lang.send(sender, "authadmin.logs.header", "player", args[1]);
                    for (LogDAO.LogRow l : logs) {
                        String time = new java.text.SimpleDateFormat("dd-MM-yyyy HH:mm")
                                .format(new java.util.Date(l.timestamp()));
                        lang.sendRaw(sender, "authadmin.logs.entry",
                                "time", time, "result", l.result(), "ip", l.ip(), "device", l.deviceType());
                    }
                });
            } catch (SQLException e) {
                plugin.getServer().getScheduler().runTask(plugin, () -> lang.send(sender, "errors.db-error"));
            }
        });
        return true;
    }

    // ---------- /authadmin alts <player|ip> ----------

    private boolean alts(CommandSender sender, String[] args) {
        Lang lang = plugin.getLang();
        if (args.length < 2) {
            lang.sendRaw(sender, "authadmin.help");
            return true;
        }
        String target = args[1];
        plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                IpHistoryDAO dao = plugin.getAuthManager().getIpHistoryDAO();
                List<IpHistoryDAO.AltAccount> alts;
                String headerTarget = target;

                if (target.contains(".") || target.contains(":")) {
                    // Pencarian berdasarkan IP
                    alts = dao.findAltsByIp(target);
                } else {
                    // Pencarian berdasarkan username
                    Optional<PlayerDAO.PlayerRow> playerOpt = plugin.getAuthManager().getPlayerDAO().findByUsername(target);
                    if (playerOpt.isEmpty()) {
                        plugin.getServer().getScheduler().runTask(plugin, () ->
                                lang.send(sender, "authadmin.not-found", "player", target));
                        return;
                    }
                    headerTarget = playerOpt.get().username();
                    alts = dao.findAltsByUuid(playerOpt.get().uuid());
                }

                final String displayTarget = headerTarget;
                final List<IpHistoryDAO.AltAccount> list = alts;
                plugin.getServer().getScheduler().runTask(plugin, () -> {
                    if (list.isEmpty()) {
                        lang.send(sender, "authadmin.alts.empty", "player", displayTarget);
                        return;
                    }
                    lang.send(sender, "authadmin.alts.header", "player", displayTarget, "count", String.valueOf(list.size()));
                    for (IpHistoryDAO.AltAccount alt : list) {
                        String time = new java.text.SimpleDateFormat("dd-MM-yyyy HH:mm")
                                .format(new java.util.Date(alt.lastSeen()));
                        lang.sendRaw(sender, "authadmin.alts.entry",
                                "username", alt.username(), "ip", alt.sharedIp(), "last_seen", time);
                    }
                });
            } catch (SQLException e) {
                plugin.getServer().getScheduler().runTask(plugin, () -> lang.send(sender, "errors.db-error"));
            }
        });
        return true;
    }

    // ---------- /authadmin iphistory <player> ----------

    private boolean iphistory(CommandSender sender, String[] args) {
        Lang lang = plugin.getLang();
        if (args.length < 2) {
            lang.sendRaw(sender, "authadmin.help");
            return true;
        }
        String target = args[1];
        plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                IpHistoryDAO dao = plugin.getAuthManager().getIpHistoryDAO();
                List<IpHistoryDAO.IpHistoryRow> history = dao.findByUsername(target);

                plugin.getServer().getScheduler().runTask(plugin, () -> {
                    if (history.isEmpty()) {
                        lang.send(sender, "authadmin.iphistory.empty", "player", target);
                        return;
                    }
                    lang.send(sender, "authadmin.iphistory.header", "player", target, "count", String.valueOf(history.size()));
                    for (IpHistoryDAO.IpHistoryRow row : history) {
                        String first = new java.text.SimpleDateFormat("dd-MM-yyyy HH:mm")
                                .format(new java.util.Date(row.firstSeen()));
                        String last = new java.text.SimpleDateFormat("dd-MM-yyyy HH:mm")
                                .format(new java.util.Date(row.lastSeen()));
                        lang.sendRaw(sender, "authadmin.iphistory.entry",
                                "ip", row.ip(), "count", String.valueOf(row.loginCount()), "first", first, "last", last);
                    }
                });
            } catch (SQLException e) {
                plugin.getServer().getScheduler().runTask(plugin, () -> lang.send(sender, "errors.db-error"));
            }
        });
        return true;
    }

    private boolean update(CommandSender sender, String[] args) {
        boolean download = args.length >= 2 && args[1].equalsIgnoreCase("download");
        plugin.getUpdateChecker().checkAsync(sender, download);
        return true;
    }

    private boolean reload(CommandSender sender) {
        plugin.reloadAll();
        plugin.getLang().send(sender, "authadmin.reload");
        return true;
    }

    @Override
    public List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command,
                                      @NotNull String alias, @NotNull String[] args) {
        if (args.length == 1) {
            return List.of("forcelogin", "logout", "logoutall", "unregister", "resetpassword",
                    "setpremium", "migrate", "logs", "alts", "iphistory", "update", "reload");
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("update")) {
            return List.of("download");
        }
        if (args.length == 2 && (args[0].equalsIgnoreCase("migrate"))) {
            return List.of("AuthMe", "nLogin", "JPremium", "LibrePremium");
        }
        if (args.length == 2 && (args[0].equalsIgnoreCase("forcelogin") || args[0].equalsIgnoreCase("logout")
                || args[0].equalsIgnoreCase("unregister")
                || args[0].equalsIgnoreCase("resetpassword") || args[0].equalsIgnoreCase("setpremium")
                || args[0].equalsIgnoreCase("logs") || args[0].equalsIgnoreCase("alts")
                || args[0].equalsIgnoreCase("iphistory"))) {
            return Bukkit.getOnlinePlayers().stream().map(Player::getName).toList();
        }
        return List.of();
    }
}
