# AKGAuth

Plugin autentikasi untuk **Paper 26.2** yang menangani akun **premium (Mojang), cracked/offline, dan Bedrock (Floodgate/Geyser)** dalam satu server — dengan isolasi total dari database **LuckPerms** (zero-conflict).

Package: `net.aikeigroup.akgauth` · Nama: **AKGAuth** · Website: https://aikeigroup.net

> PRD lengkap: [`PRD.md`](PRD.md)

## Dokumentasi

| Dokumen | Isi |
|---|---|
| [INSTALL.md](docs/INSTALL.md) | Persyaratan, instalasi, verifikasi, upgrade |
| [CONFIGURATION.md](docs/CONFIGURATION.md) | Semua opsi config.yml + auto-update |
| [COMMANDS.md](docs/COMMANDS.md) | Perintah pemain & admin, permission |
| [SECURITY.md](docs/SECURITY.md) | Model keamanan, freeze, anti password leak, batas |
| [API.md](docs/API.md) | AuthAPI, events, PlaceholderAPI untuk developer |
| [MIGRATION.md](docs/MIGRATION.md) | Impor akun dari AuthMe/nLogin/JPremium/LibrePremium |
| [TROUBLESHOOTING.md](docs/TROUBLESHOOTING.md) | Solusi masalah umum |

---

## Fitur

| Area | Fitur |
|---|---|
| **Auth inti** | `/register`, `/login`, auto-login premium, freeze total sebelum auth, timeout kick |
| **Premium detection** | Mode `packet` (kriptografis via PacketEvents — ENCRYPTION_REQUEST handshake) atau mode `trust` (Mojang API, tanpa jaminan kriptografis) |
| **Bedrock** | Auto-bypass Floodgate, account linking Bedrock ⇄ Java (`/authlink`) |
| **Keamanan** | Argon2id (pure-Java), rate-limit + lockout, anti-bot join-spam, limit akun per IP, 2FA TOTP, session/remember-me, audit log |
| **LuckPerms** | Integrasi **read-only** via API resmi (soft-dependency), `loadUser` async, set grup premium/default |
| **UI** | Paper Dialog API (Java, dengan fallback chat) · Form API (Bedrock) · i18n MiniMessage |
| **Admin** | `/authadmin` — forcelogin, unregister, resetpassword, setpremium, migrate, logs, reload |
| **Dev API** | Events (`PlayerPreAuthEvent`, `PlayerAuthenticatedEvent`, dst), `AuthAPI` via ServicesManager, PlaceholderAPI expansion |
| **Migrasi** | AuthMe, nLogin, JPremium, LibrePremium |

## Persyaratan

- **Paper 26.2** (atau turunan: Purpur dkk). API baseline 1.21+.
- **Java 21+** runtime.
- Opsional (soft-dependency):
  - **LuckPerms** — grup otomatis premium/default
  - **Floodgate + Geyser** — dukungan Bedrock & form
  - **PlaceholderAPI** — placeholder `%akgauth_*%`
  - **PacketEvents** — wajib untuk mode `packet` (verifikasi premium kriptografis)
  - **ViaVersion** — kompatibilitas klien lama

## Instalasi

1. Letakkan `AKGAuth-1.0.0.jar` di folder `plugins/`.
2. Restart server. Plugin akan membuat `config.yml` + `lang/` otomatis.
3. (Opsional) sesuaikan `config.yml`, terutama bagian `database`, `premium-detection.mode`, dan `bedrock`.
4. Reload dengan `/authadmin reload`.

## Konfigurasi singkat

```yaml
database:
  type: sqlite            # sqlite | mysql | mariadb | postgresql
  table-prefix: auth_     # tabel auth_players, auth_sessions, ... TERPISAH dari luckperms_*

premium-detection:
  mode: trust             # trust = cek Mojang API (tanpa packet)
                          # packet = verifikasi kriptografis (butuh PacketEvents terpasang)

security:
  password-hash: argon2id # argon2id | bcrypt
  auth-timeout-seconds: 90

bedrock:
  auto-authenticate: true # pemain Bedrock otomatis skip login (kecuali wajib password)

sessions:
  single-session-policy: kick-old   # kick-old | deny-new | allow-multi
```

Database AKGAuth **selalu terpisah** dari LuckPerms: koneksi HikariCP sendiri, prefix tabel `auth_` (dapat diubah), tidak pernah menulis ke tabel `luckperms_*`.

## Kustomisasi Pesan (title, subtitle, dll)

Semua teks bisa diubah lewat **`config.yml` → section `messages`** (format MiniMessage), tanpa menyentuh folder `lang/`:

```yaml
messages:
  freeze.title: '<red><bold>AKGAuth'
  freeze.login-prompt: '<yellow>Gunakan /login <password>'
  freeze.register-prompt: '<yellow>Gunakan /register <password> <confirm-password>'
  login.success: '<green>Login berhasil. Selamat datang, %player%!'
```

Path = path di `lang/<bahasa>.yml`. Setelah edit: `/authadmin reload` (tanpa restart). Default diambil dari file bahasa (`lang/id.yml` / `en.yml`).

## Perintah Pemain

| Perintah | Fungsi |
|---|---|
| `/register <pass> <confirm-password>` (alias `/reg`) | Daftar akun baru |
| `/login <pass> [2fa]` (alias `/l`) | Login |
| `/logout` | Keluar dari akun & cabut semua sesi aktif |
| `/changepassword <old> <new>` | Ganti password |
| `/unregister <pass>` | Hapus akun sendiri (opsional) |
| `/2fa enable\|disable\|verify <code>` | Kelola 2FA |
| `/premium <password> confirm` | Verifikasi & aktifkan status premium (cek password + Mojang) |
| `/cracked <password>` | Nonaktifkan status premium sendiri |
| `/authlink <java-user> <java-pass>` | Tautkan akun Bedrock (khusus Bedrock) |
| `/sessions [revoke <ip>]` | Lihat/cabut sesi aktif |

## Perintah Admin (permission `akgauth.admin`)

```
/authadmin forcelogin <player>
/authadmin logout <player>
/authadmin logoutall
/authadmin unregister <player>
/authadmin resetpassword <player> <newpass>
/authadmin setpremium <player> <true|false>
/authadmin migrate <AuthMe|nLogin|JPremium|LibrePremium>
/authadmin logs <player>
/authadmin alts <player|ip>
/authadmin iphistory <player>
/authadmin update [download]
/authadmin reload
```

## Dashboard REST (opsional, default NONAKTIF)

Aktifkan di `config.yml` (`dashboard.enabled: true`, set `token`). Hanya bind ke `127.0.0.1`.

```
GET /health                      -> {"status":"ok"}
GET /status?uuid=<uuid>          -> status auth pemain (header: X-Auth-Token)
```

## API Developer

```java
// cek status auth dari plugin lain
RegisteredServiceProvider<AuthAPI> rsp =
    Bukkit.getServicesManager().getRegistration(AuthAPI.class);
if (rsp != null) {
    boolean authed = rsp.getProvider().isAuthenticated(player.getUniqueId());
}
```

Events: `PlayerPreAuthEvent`, `PlayerAuthenticatedEvent`, `PlayerRegisterEvent`, `PremiumStatusDetectedEvent`, `BedrockLinkEvent`.

PlaceholderAPI: `%akgauth_status%`, `%akgauth_type%`, `%akgauth_premium%`.

## Migrasi dari plugin lama

Pastikan konfigurasi database di `config.yml` mengarah ke database yang **juga berisi tabel plugin auth lama** (AuthMe: `authme`, nLogin: `nlogin*`, JPremium: `jpremium*`, LibrePremium: `librepremium*`), lalu:

```
/authadmin migrate AuthMe
```

Plugin mendeteksi tabel otomatis dan mengimpor UUID/username/password-hash. Hash BCrypt lama langsung bisa diverifikasi; hash lain dinormalisasi.

## Keamanan yang perlu diketahui

- **Premium detection default `offline`**: tidak ada auto-detect otomatis saat join — semua pemain wajib login/register. Status premium hanya label dari `/premium confirm` (cek manual ke Mojang API, disimpan permanen) dan **tidak pernah auto-login**. Ini menghindari masalah timeout Mojang API dan false-positive.
- Plugin adalah **lapisan tambahan** anti-bot/brute-force; untuk DDoS level jaringan tetap perlu proteksi hosting/proxy (lihat `PRD.md` §13).
- Setiap koneksi baru dianggap belum login (status tidak diwariskan), auto-login via sesi hanya jika **IP cocok** — aman dari skenario pencurian sesi lintas IP (PRD §13.5).
- **Fail-closed**: jika terjadi error apa pun (DB, Mojang API timeout, dll.), pemain tetap wajib autentikasi — tidak ada celah bypass.
- Sebelum auth selesai pemain **di-freeze total**: tidak bisa gerak, chat, interaksi, damage, pickup item, atau buka inventory (kecuali UI auth), **tidak bisa drop item** (tombol Q maupun shift-click).
- Pemain yang belum login **mendapat effect blindness** (buta total) dan **disembunyikan dari pemain lain** (dan pemain lain disembunyikan darinya) sampai auth selesai. Berbasis UUID — aman untuk pemain Bedrock ber-prefix "." (Geyser).
- Hashing password dijalankan async agar tidak membekukan server saat banyak login bersamaan.

## Struktur Kode

```
src/main/java/net/aikeigroup/akgauth/
 ├─ AKGAuthPlugin.java        # entry point
 ├─ core/                     # Config, Lang, AuthManager
 ├─ database/                 # HikariCP pool + DAO (players, sessions, logs, links, 2fa)
 ├─ auth/                     # PasswordHasher (Argon2id/BCrypt)
 ├─ security/                 # RateLimiter, AntiBot, SessionManager, TwoFactorAuth
 ├─ integration/
 │   ├─ luckperms/            # read-only hook (soft)
 │   ├─ floodgate/            # deteksi & linking Bedrock (soft, reflection)
 │   ├─ packetevents/         # deteksi premium kriptografis
 │   └─ placeholderapi/       # expansion
 ├─ ui/                       # DialogUI (Java), FormUI (Bedrock), UIManager
 ├─ api/                      # AuthAPI + events publik
 ├─ commands/                 # AuthCommands, AdminCommands
 ├─ listeners/                # PlayerListener (freeze, timeout, anti-abuse)
 └─ migration/                # MigrationTool
```

## Build

```bash
mvn package
# hasil: target/AKGAuth-1.0.0.jar
```

Dependency runtime di-shade ke `net.aikeigroup.akgauth.libs.*` agar tidak bentrok dengan plugin lain.

## Lisensi

MIT — lihat [LICENSE](LICENSE).

## Changelog

Lihat [CHANGELOG.md](CHANGELOG.md) untuk riwayat per fase.
