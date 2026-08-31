# API Developer AKGAuth

Plugin lain dapat membaca status autentikasi pemain dan mendengarkan event
autentikasi. Semua API publik berada di package `net.aikeigroup.akgauth.api`.

## Menambahkan Dependency

Tambahkan jar AKGAuth sebagai `provided` di project plugin kamu, atau akses
via reflection. Contoh Maven:

```xml
<dependency>
    <groupId>net.aikeigroup</groupId>
    <artifactId>akgauth</artifactId>
    <version>1.1.1</version>
    <scope>provided</scope>
</dependency>
```

## AuthAPI (ServicesManager)

AKGAuth mendaftarkan `AuthAPI` ke Bukkit ServicesManager saat enable.

```java
import net.aikeigroup.akgauth.api.AuthAPI;
import org.bukkit.Bukkit;
import org.bukkit.plugin.RegisteredServiceProvider;

RegisteredServiceProvider<AuthAPI> rsp =
        Bukkit.getServicesManager().getRegistration(AuthAPI.class);
if (rsp != null) {
    AuthAPI api = rsp.getProvider();
    UUID uuid = player.getUniqueId();

    boolean authed   = api.isAuthenticated(uuid);
    boolean reg      = api.isRegistered(uuid);
    boolean premium  = api.isPremium(uuid);   // label, bukan bukti kriptografis
    boolean bedrock  = api.isBedrock(uuid);
    AuthAPI.AuthStatus status = api.getStatus(uuid);
    // AUTHENTICATED | NOT_AUTHENTICATED | NOT_REGISTERED
}
```

Metode:
| Method | Keterangan |
|---|---|
| `isAuthenticated(UUID)` | Sudah login pada koneksi ini |
| `isRegistered(UUID)` | Punya akun (password hash ada) |
| `isPremium(UUID)` | Label premium (dari `/premium confirm` / admin) |
| `isBedrock(UUID)` | Terdeteksi pemain Floodgate/Geyser |
| `getStatus(UUID)` | Enum status gabungan |

## Events

Semua event di package `net.aikeigroup.akgauth.api.events`:

| Event | Saat dipicu | Data |
|---|---|---|
| `PlayerPreAuthEvent` | Setelah join & freeze, sebelum pemain login | `getPlayer()` |
| `PlayerAuthenticatedEvent` | Login/register/auto-login berhasil | `getPlayer()`, `isPremium()` |
| `PlayerRegisterEvent` | Registrasi baru berhasil | `getPlayer()`, `isPremium()` |
| `PremiumStatusDetectedEvent` | Label premium diperbarui saat join | `getPlayer()`, `isPremium()` |
| `BedrockLinkEvent` | Akun Bedrock ditautkan ke akun Java | `getJavaPlayer()`, `getBedrockPlayer()` |

Contoh:

```java
import net.aikeigroup.akgauth.api.events.PlayerAuthenticatedEvent;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;

public class MyListener implements Listener {
    @EventHandler
    public void onAuth(PlayerAuthenticatedEvent e) {
        if (e.getPlayer() != null) {
            getLogger().info(e.getPlayer().getName() + " authenticated, premium=" + e.isPremium());
        }
    }
}
```

## PlaceholderAPI

Expansion terdaftar otomatis jika PlaceholderAPI terpasang:

| Placeholder | Nilai |
|---|---|
| `%akgauth_status%` | `AUTHENTICATED` / `NOT_AUTHENTICATED` / `NOT_REGISTERED` |
| `%akgauth_type%` | `premium` / `cracked` / `bedrock` / `unknown` |
| `%akgauth_premium%` | `true` / `false` |

## Catatan

- `isAuthenticated` bersifat **per-koneksi** (di-reset setiap join) — jangan
  cache lintas koneksi.
- Event dipanggil di **main thread**.
- `isPremium` adalah label — jangan jadikan dasar keputusan keamanan kritis.
