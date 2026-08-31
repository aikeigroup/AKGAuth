package net.aikeigroup.akgauth.ui;

import net.aikeigroup.akgauth.AKGAuthPlugin;
import net.aikeigroup.akgauth.core.Lang;
import org.bukkit.entity.Player;

import java.lang.reflect.Method;

/**
 * Form UI untuk pemain Bedrock (Geyser/Floodgate) memakai Cumulus form API.
 * Semua interaksi lewat refleksi agar soft-dependency (graceful jika Geyser/Floodgate
 * atau Cumulus tidak tersedia).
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
        if (!available || player == null) return;
        try {
            Lang lang = plugin.getLang();
            String title = mustRegister ? "AKGAuth - Register" : "AKGAuth - Login";
            String content = mustRegister
                    ? strip(lang.raw("freeze.register-prompt"))
                    : strip(lang.raw("freeze.login-prompt"));

            // CustomForm (Cumulus 2.x): builder().title(...).input(...).submit(...).build()
            Object form = buildCustomForm(title, content, mustRegister);
            if (form != null) {
                sendFormMethod.invoke(geyserApi, player.getUniqueId(), form);
            }
        } catch (Throwable t) {
            plugin.getLogger().warning("Gagal menampilkan form Bedrock: " + t.getMessage());
        }
    }

    private Object buildCustomForm(String title, String content, boolean mustRegister) {
        try {
            // Coba Cumulus 2.x: org.geysermc.cumulus.form.CustomForm
            Class<?> customFormClass = Class.forName("org.geysermc.cumulus.form.CustomForm");
            Class<?> customFormBuilderClass = Class.forName("org.geysermc.cumulus.form.CustomForm$CustomFormBuilder");

            Method builderMethod = customFormClass.getMethod("builder");
            Object builder = builderMethod.invoke(null);

            Method titleMethod = findMethod(builder.getClass(), "title", String.class);
            if (titleMethod != null) titleMethod.invoke(builder, title);
            Method contentMethod = findMethod(builder.getClass(), "content", String.class);
            if (contentMethod != null) contentMethod.invoke(builder, content);
            Method inputMethod = findMethod(builder.getClass(), "input", String.class, String.class);
            if (inputMethod != null) {
                inputMethod.invoke(builder, strip(lang().raw("register.usage")), strip(lang().raw("login.usage")));
            }

            Method buildMethod = builder.getClass().getMethod("build");
            return buildMethod.invoke(builder);
        } catch (Throwable t) {
            // Fallback: SimpleForm
            try {
                Class<?> simpleFormClass = Class.forName("org.geysermc.cumulus.form.SimpleForm");
                Method builderMethod = simpleFormClass.getMethod("builder");
                Object builder = builderMethod.invoke(null);
                Method titleMethod = findMethod(builder.getClass(), "title", String.class);
                titleMethod.invoke(builder, title);
                Method contentMethod = findMethod(builder.getClass(), "content", String.class);
                if (contentMethod != null) contentMethod.invoke(builder, content);
                Method buttonMethod = findMethod(builder.getClass(), "button", String.class);
                if (buttonMethod != null) buttonMethod.invoke(builder, strip(lang().raw("login.usage")));
                Method buildMethod = builder.getClass().getMethod("build");
                return buildMethod.invoke(builder);
            } catch (Throwable t2) {
                return null;
            }
        }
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
}
