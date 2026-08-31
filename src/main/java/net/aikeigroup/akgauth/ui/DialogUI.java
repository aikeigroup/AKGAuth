package net.aikeigroup.akgauth.ui;

import net.aikeigroup.akgauth.AKGAuthPlugin;
import net.aikeigroup.akgauth.core.AuthManager;
import net.aikeigroup.akgauth.core.Lang;
import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import io.papermc.paper.registry.data.dialog.DialogInstancesProvider;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.input.TextDialogInput;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.dialog.DialogResponseView;
import org.bukkit.entity.Player;

import java.util.List;

/**
 * UI Java memakai Paper Dialog API native (26.2).
 *
 * Membangun dialog login/register:
 *  - body: pesan sambutan
 *  - input: TextDialogInput untuk password
 *  - action: tombol Submit memakai CustomClickAction (register callback) yang
 *    membaca nilai input via DialogResponseView lalu menjalankan login/register.
 *
 * TIDAK memakai commandTemplate dengan variabel macro (di Paper 26.2 gagal
 * dengan "No variables in macro") dan TIDAK pernah mengubah password menjadi
 * string command — password tidak bocor ke log console.
 *
 * Jika API tidak tersedia (Paper versi lama), fallback chat dipakai oleh UIManager.
 */
public class DialogUI {

    private final AKGAuthPlugin plugin;
    private boolean available = false;

    public DialogUI(AKGAuthPlugin plugin) {
        this.plugin = plugin;
        try {
            // Verifikasi kelas API inti ada (native, bukan refleksi)
            Class.forName("io.papermc.paper.dialog.Dialog");
            Class.forName("io.papermc.paper.registry.data.dialog.DialogInstancesProvider");
            DialogInstancesProvider.instance(); // pastikan instance siap
            available = true;
            plugin.getLogger().info("Paper Dialog API tersedia — UI dialog aktif untuk Java Edition.");
        } catch (Throwable t) {
            available = false;
            plugin.getLogger().info("Paper Dialog API tidak tersedia di versi ini — fallback UI chat.");
        }
    }

    public boolean isAvailable() {
        return available;
    }

    public void showLoginDialog(Player player, boolean mustRegister) {
        if (!available) return;
        try {
            Lang lang = plugin.getLang();
            DialogInstancesProvider p = DialogInstancesProvider.instance();

            Component title = Component.text("AKGAuth").color(NamedTextColor.GOLD);
            Component prompt = Component.text(mustRegister
                    ? lang.raw("freeze.register-prompt")
                    : lang.raw("freeze.login-prompt"));

            final String inputKey = "akgauth_password";

            // Input password
            TextDialogInput passwordInput = p.textBuilder(inputKey, Component.text("Password"))
                    .maxLength(plugin.getAkgauthConfig().getPasswordMaxLength())
                    .build();

            DialogBase base = DialogBase.builder(title)
                    .canCloseWithEscape(false)
                    .pause(true)
                    .body(List.of(p.plainMessageDialogBody(prompt)))
                    .inputs(List.of(passwordInput))
                    .build();

            // Submit: baca nilai input dari DialogResponseView, lalu proses
            // login/register. Password TIDAK pernah menjadi command string.
            io.papermc.paper.registry.data.dialog.action.DialogAction action = p.register(
                    (view, audience) -> onDialogSubmit(player, mustRegister, inputKey, view),
                    net.kyori.adventure.text.event.ClickCallback.Options.builder()
                            .lifetime(java.time.Duration.ofSeconds(plugin.getAkgauthConfig().getDialogTimeoutSeconds()))
                            .build());

            Dialog dialog = Dialog.create(factory -> {
                factory.empty()
                        .base(base)
                        .type(DialogType.multiAction(
                                List.of(p.actionButtonBuilder(Component.text("Submit"))
                                        .action(action)
                                        .build()))
                                .build());
            });

            Audience.audience(player).showDialog(dialog);
        } catch (Throwable t) {
            plugin.getLogger().warning("Gagal menampilkan dialog untuk " + player.getName() + ": " + t.getMessage());
            // fallback ke chat
            Lang lang = plugin.getLang();
            player.sendMessage(lang.prefixed(mustRegister ? "freeze.register-prompt" : "freeze.login-prompt"));
        }
    }

    private void onDialogSubmit(Player player, boolean mustRegister, String inputKey, DialogResponseView view) {
        try {
            String password = view.getText(inputKey);
            if (password == null || password.isEmpty()) {
                plugin.getLang().send(player, "login.usage");
                return;
            }
            Lang lang = plugin.getLang();
            AuthManager am = plugin.getAuthManager();
            if (mustRegister) {
                plugin.getAuthManager().registerAsync(player.getUniqueId(), player.getName(), password,
                        Boolean.TRUE.equals(am.getPremiumStatus(player.getUniqueId())),
                        ipOf(player), "java", ok -> {
                            if (ok) {
                                plugin.getUiManager().close(player);
                                plugin.getListener().unfreeze(player);
                                lang.send(player, "register.success");
                            } else {
                                lang.send(player, "errors.db-error");
                            }
                        });
            } else {
                plugin.getAuthManager().loginAsync(player.getUniqueId(), player.getName(), password, null,
                        ipOf(player), "java", result -> {
                            if (result == AuthManager.AuthResult.SUCCESS) {
                                plugin.getUiManager().close(player);
                                plugin.getListener().unfreeze(player);
                                lang.send(player, "login.success", "player", player.getName());
                            } else {
                                lang.send(player, "login.wrong");
                            }
                        });
            }
        } catch (Throwable t) {
            plugin.getLogger().warning("Gagal memproses submit dialog utk " + player.getName() + ": " + t.getMessage());
        }
    }

    private String ipOf(Player player) {
        return player.getAddress() == null ? "unknown" : player.getAddress().getAddress().getHostAddress();
    }

    public void close(Player player) {
        try {
            Audience.audience(player).closeDialog();
        } catch (Throwable ignored) {
        }
    }
}
