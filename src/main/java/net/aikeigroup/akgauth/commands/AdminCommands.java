package net.aikeigroup.akgauth.commands;

import net.aikeigroup.akgauth.AKGAuthPlugin;
import net.aikeigroup.akgauth.core.AuthManager;
import net.aikeigroup.akgauth.core.Lang;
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

    public AdminCommands(AKGAuthPlugin plugin) {
        this.plugin = plugin;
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
        if (args.length < 1) {
            plugin.getLang().sendRaw(sender, "authadmin.help");
            return true;
        }
        return switch (args[0].toLowerCase()) {
            case "forcelogin" -> forcelogin(sender, args);
            case "unregister" -> unregister(sender, args);
            case "resetpassword" -> resetpassword(sender, args);
            case "setpremium" -> setpremium(sender, args);
            case "migrate" -> migrate(sender, args);
            case "logs" -> logs(sender, args);
            case "reload" -> reload(sender);
            default -> {
                plugin.getLang().sendRaw(sender, "authadmin.help");
                yield true;
            }
        };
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
        try {
            Optional<PlayerDAO.PlayerRow> row = plugin.getAuthManager().getPlayerDAO().findByUsername(args[1]);
            if (row.isEmpty()) {
                lang.sendRaw(sender, "authadmin.resetpassword", "player", args[1]);
                return true;
            }
            plugin.getAuthManager().getPlayerDAO().updatePassword(
                    row.get().uuid(), plugin.getAuthManager().getHasher().hash(args[2]));
            lang.send(sender, "authadmin.resetpassword", "player", args[1]);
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

    private boolean reload(CommandSender sender) {
        plugin.reloadAll();
        plugin.getLang().send(sender, "authadmin.reload");
        return true;
    }

    @Override
    public List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command,
                                      @NotNull String alias, @NotNull String[] args) {
        if (args.length == 1) {
            return List.of("forcelogin", "unregister", "resetpassword", "setpremium", "migrate", "logs", "reload");
        }
        if (args.length == 2 && (args[0].equalsIgnoreCase("migrate"))) {
            return List.of("AuthMe", "nLogin", "JPremium", "LibrePremium");
        }
        if (args.length == 2 && (args[0].equalsIgnoreCase("forcelogin") || args[0].equalsIgnoreCase("unregister")
                || args[0].equalsIgnoreCase("resetpassword") || args[0].equalsIgnoreCase("setpremium")
                || args[0].equalsIgnoreCase("logs"))) {
            return Bukkit.getOnlinePlayers().stream().map(Player::getName).toList();
        }
        return List.of();
    }
}
