package net.aikeigroup.akgauth.ui;

import net.aikeigroup.akgauth.AKGAuthPlugin;
import net.aikeigroup.akgauth.core.Lang;
import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import io.papermc.paper.registry.data.dialog.DialogInstancesProvider;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.input.TextDialogInput;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import io.papermc.paper.dialog.Dialog;
import org.bukkit.entity.Player;

import java.util.List;

/**
 * UI Java memakai Paper Dialog API native (26.2).
 *
 * Membangun dialog login/register:
 *  - body: pesan sambutan
 *  - input: TextDialogInput untuk password
 *  - action: CommandTemplateAction yang menjalankan /login <password>
 *            (atau /register <password> <password> jika belum terdaftar)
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

            // Input password
            TextDialogInput passwordInput = p.textBuilder("akgauth_password",
                            Component.text("Password"))
                    .maxLength(plugin.getAkgauthConfig().getPasswordMaxLength())
                    .build();

            DialogBase base = DialogBase.builder(title)
                    .canCloseWithEscape(false)
                    .pause(true)
                    .body(List.of(p.plainMessageDialogBody(prompt)))
                    .inputs(List.of(passwordInput))
                    .build();

            // Action submit: jalankan /login <password> (atau /register <pass> <pass>)
            // Perintah ini diproses AuthCommands -> menutup dialog + un-freeze.
            String template = mustRegister
                    ? "register {akgauth_password} {akgauth_password}"
                    : "login {akgauth_password}";
            Dialog dialog = Dialog.create(factory -> {
                factory.empty()
                        .base(base)
                        .type(DialogType.multiAction(
                                List.of(p.actionButtonBuilder(Component.text("Submit"))
                                        .action(p.commandTemplate(template))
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

    public void close(Player player) {
        try {
            Audience.audience(player).closeDialog();
        } catch (Throwable ignored) {
        }
    }
}
