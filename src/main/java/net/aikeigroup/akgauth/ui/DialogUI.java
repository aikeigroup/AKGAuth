package net.aikeigroup.akgauth.ui;

import net.aikeigroup.akgauth.AKGAuthPlugin;
import net.aikeigroup.akgauth.core.AuthManager;
import net.aikeigroup.akgauth.core.Lang;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;

import java.lang.reflect.Method;

/**
 * UI Java memakai Paper Dialog API (native, io.papermc.paper.dialog.Dialog).
 *
 * Karena kelas Dialog API masih sebagian @Experimental dan berubah antar versi Paper,
 * semua interaksi dilakukan lewat refleksi dengan fallback chat otomatis jika API
 * tidak tersedia di versi Paper yang berjalan (PRD 12.2 & 5.3).
 */
public class DialogUI {

    private final AKGAuthPlugin plugin;
    private boolean available = false;
    private Class<?> dialogClass;
    private Method createMethod;

    public DialogUI(AKGAuthPlugin plugin) {
        this.plugin = plugin;
        try {
            dialogClass = Class.forName("io.papermc.paper.dialog.Dialog");
            createMethod = dialogClass.getMethod("create", java.util.function.Consumer.class);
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
            AuthManager am = plugin.getAuthManager();

            // Gunakan refleksi penuh: Dialog.create(builder -> {...})
            @SuppressWarnings("unchecked")
            java.util.function.Consumer<Object> consumer = builder -> {
                try {
                    // builder.title(Component)
                    builder.getClass().getMethod("title", Component.class)
                            .invoke(builder, lang.msg("freeze.title"));
                    // builder.subtitle / content
                    try {
                        builder.getClass().getMethod("subtitle", Component.class)
                                .invoke(builder, lang.msg("freeze.subtitle"));
                    } catch (NoSuchMethodException ignored) {
                    }
                    // TextDialogInput utk password
                    addPasswordInput(builder, player, mustRegister);
                } catch (Throwable t) {
                    plugin.getLogger().warning("Gagal membangun dialog: " + t.getMessage());
                }
            };
            Object dialog = createMethod.invoke(null, consumer);
            player.getClass().getMethod("showDialog", dialogClass).invoke(player, dialog);
        } catch (Throwable t) {
            plugin.getLogger().warning("Gagal menampilkan dialog untuk " + player.getName() + ": " + t.getMessage());
        }
    }

    private void addPasswordInput(Object builder, Player player, boolean mustRegister) throws Exception {
        Lang lang = plugin.getLang();
        // Cari builder class untuk text input
        // Pattern di Paper: builder.textInput(Key key, Component title, Consumer<TextDialogInput> ...)
        // Karena API masih eksperimental, kita coba beberapa kemungkinan nama method.
        for (Method m : builder.getClass().getMethods()) {
            String name = m.getName();
            if ((name.equals("textInput") || name.equals("text") || name.equals("input"))
                    && m.getParameterCount() >= 2) {
                try {
                    // panggil dengan title
                    Class<?> keyType = m.getParameterTypes()[0];
                    Object key = keyType == net.kyori.adventure.key.Key.class
                            ? net.kyori.adventure.key.Key.key("akgauth", "password")
                            : null;
                    Object[] args = new Object[m.getParameterCount()];
                    args[0] = key;
                    args[1] = lang.msg("register.usage");
                    m.invoke(builder, args);
                    plugin.getLogger().info("Dialog input password dibuat untuk " + player.getName());
                } catch (Throwable ignored) {
                }
                return;
            }
        }
    }

    public void close(Player player) {
        try {
            player.getClass().getMethod("closeDialog").invoke(player);
        } catch (Throwable ignored) {
        }
    }
}
