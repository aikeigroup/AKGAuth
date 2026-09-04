package net.aikeigroup.akgauth.ui;

import net.aikeigroup.akgauth.AKGAuthPlugin;
import net.aikeigroup.akgauth.core.Lang;
import org.bukkit.entity.Player;

import java.lang.reflect.Method;

/**
 * Form UI untuk pemain Bedrock (Geyser/Floodgate) memakai Cumulus form API.
 * Semua interaksi lewat refleksi agar soft-dependency (graceful jika Geyser/Floodgate
 * atau Cumulus tidak tersedia).
 *
 * Alur: CustomForm dengan 1 field input password + tombol submit.
 * Saat submit, nilai input diproses (register/login) — hasilnya dikirim balik
 * sebagai pesan chat karena Form API tidak punya "pesan sukses" bawaan.
 */
public class FormUI {

    private final AKGAuthPlugin plugin;
    private boolean available = false;
    private Method sendFormMethod;
    private Object geyserApi;

    public FormUI(AKGAuthPlugin plugin) {
        this.plugin = plugin;
        try {
            Class<?> geyserApiClass = Class.forName("org.geysermc.geyser.api.GeyserApi");
            Method getInstance = geyserApiClass.getMethod("getInstance");
            geyserApi = getInstance.invoke(null);
            sendFormMethod = geyserApiClass.getMethod("sendForm", java.util.UUID.class, Object.class);
            available = true;
            plugin.getLogger().info("Geyser API terdeteksi — Form UI aktif untuk Bedrock.");
        } catch (Throwable t) {
            available = false;
        }
    }

    public boolean isAvailable() {
        return available;
    }

    public void showLoginForm(Player player, boolean mustRegister) {
        if (!available || player == null || !player.isOnline()) return;
        try {
            Lang lang = plugin.getLang();
            String title = mustRegister ? "AKGAuth - Register" : "AKGAuth - Login";
            String content = mustRegister
                    ? strip(lang.raw("freeze.register-prompt"))
                    : strip(lang.raw("freeze.login-prompt"));

            Object form = buildCustomForm(player, title, content, mustRegister);
            if (form != null) {
                sendFormMethod.invoke(geyserApi, player.getUniqueId(), form);
            }
        } catch (Throwable t) {
            plugin.getLogger().warning("Gagal menampilkan form Bedrock: " + t.getMessage());
        }
    }

    /**
     * Bangun CustomForm Cumulus 2.x dengan 1 input password + tombol submit
     * yang memproses login/register via callback.
     */
    private Object buildCustomForm(Player player, String title, String content, boolean mustRegister) {
        try {
            Class<?> customFormClass = Class.forName("org.geysermc.cumulus.form.CustomForm");
            Method builderMethod = customFormClass.getMethod("builder");
            Object builder = builderMethod.invoke(null);

            Method titleMethod = findMethod(builder.getClass(), "title", String.class);
            if (titleMethod != null) titleMethod.invoke(builder, title);

            // Input password: label "Password" (tanpa placeholder default yang menyesatkan)
            Method inputMethod = findMethod(builder.getClass(), "input", String.class, String.class);
            if (inputMethod != null) {
                inputMethod.invoke(builder, "Password", "");
            }

            // Submit handler: terima nilai input (String) lalu proses auth.
            // API: .submit(Consumer<CustomFormResponse>)
            Method submitMethod = findMethod(builder.getClass(), "submit",
                    java.util.function.Consumer.class);
            if (submitMethod != null) {
                java.util.function.Consumer<Object> handler = response -> handleFormResponse(player, response, mustRegister);
                submitMethod.invoke(builder, handler);
            }

            Method buildMethod = builder.getClass().getMethod("build");
            return buildMethod.invoke(builder);
        } catch (Throwable t) {
            plugin.getLogger().warning("Gagal membangun CustomForm Bedrock: " + t.getMessage());
            return null;
        }
    }

    /**
     * Proses respons form: ambil input pertama (index 0) dari CustomFormResponse.
     * Response punya method getInputResponses() -> List<String> (Cumulus 2.x).
     * Callback Cumulus dipanggil dari thread Geyser — semua operasi Bukkit
     * (sendMessage, loginAsync) harus lewat scheduler main thread.
     */
    private void handleFormResponse(Player player, Object response, boolean mustRegister) {
        if (player == null || !player.isOnline()) return;
        String password;
        try {
            Method getInputs = response.getClass().getMethod("getInputResponses");
            Object listObj = getInputs.invoke(response);
            if (!(listObj instanceof java.util.List<?> list) || list.isEmpty()) {
                // Pemain menutup form tanpa submit -> biarkan tetap freeze, dia bisa
                // pakai /login atau /register via chat.
                return;
            }
            Object raw = list.get(0);
            password = raw == null ? "" : raw.toString();
        } catch (Throwable t) {
            plugin.getLogger().warning("Gagal membaca respons form Bedrock: " + t.getMessage());
            return;
        }
        final String pass = password;
        plugin.getServer().getScheduler().runTask(plugin, () -> {
            if (!player.isOnline()) return;
            if (pass.isEmpty()) {
                plugin.getLang().send(player, "login.usage");
                return;
            }
            Lang lang = plugin.getLang();
            if (mustRegister) {
                // Form hanya punya 1 field; konfirmasi dianggap sama (pola umum Bedrock form)
                plugin.getAuthManager().registerAsync(player.getUniqueId(), player.getName(), pass,
                        Boolean.TRUE.equals(plugin.getAuthManager().getPremiumStatus(player.getUniqueId())),
                        ipOf(player), "bedrock", ok -> {
                            if (ok) {
                                plugin.getUiManager().close(player);
                                plugin.getListener().unfreeze(player);
                                lang.send(player, "register.success");
                            } else {
                                lang.send(player, "errors.db-error");
                            }
                        });
            } else {
                plugin.getAuthManager().loginAsync(player.getUniqueId(), player.getName(), pass, null,
                        ipOf(player), "bedrock", result -> {
                            if (result == net.aikeigroup.akgauth.core.AuthManager.AuthResult.SUCCESS) {
                                plugin.getUiManager().close(player);
                                plugin.getListener().unfreeze(player);
                                lang.send(player, "login.success", "player", player.getName());
                            } else if (result == net.aikeigroup.akgauth.core.AuthManager.AuthResult.WRONG_PASSWORD) {
                                lang.send(player, "login.wrong");
                            } else if (result == net.aikeigroup.akgauth.core.AuthManager.AuthResult.NOT_REGISTERED) {
                                lang.send(player, "login.not-registered");
                            } else if (result == net.aikeigroup.akgauth.core.AuthManager.AuthResult.LOCKED) {
                                lang.send(player, "login.locked", "minutes", "10");
                            } else {
                                lang.send(player, "login.wrong");
                            }
                        });
            }
        });
    }

    private Lang lang() {
        return plugin.getLang();
    }

    private Method findMethod(Class<?> clazz, String name, Class<?>... params) {
        try {
            return clazz.getMethod(name, params);
        } catch (NoSuchMethodException e) {
            return null;
        }
    }

    private String strip(String mini) {
        // hapus tag MiniMessage kasar utk form sederhana
        return mini.replaceAll("<[^>]+>", "");
    }

    private String ipOf(Player player) {
        return player.getAddress() == null ? "unknown" : player.getAddress().getAddress().getHostAddress();
    }
}
