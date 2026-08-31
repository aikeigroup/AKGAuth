# Konfigurasi AKGAuth

Semua pengaturan ada di `plugins/AKGAuth/config.yml`. Format YAML.
Setelah mengubah file, jalankan `/authadmin reload` — tanpa restart server.

> **Auto-update config**: saat startup/reload, field baru yang belum ada di
> config kamu **di-insert otomatis** dari default bawaan. Nilai yang **sudah
> kamu ubah tidak pernah ditimpa** — jika berbeda dari default terbaru dan
> termasuk field penting, muncul peringatan `WARN` di console.

---

## `language`

```yaml
language: id
```
Bahasa default. File di `lang/` (`id.yml`, `en.yml`, atau tambahan sendiri).
Jika bahasa tidak ditemukan, fallback ke `id`.

## `database`

```yaml
database:
  type: sqlite            # sqlite | mysql | mariadb | postgresql
  host: localhost
  port: 3306              # mysql/mariadb: 3306, postgresql: 5432
  name: akgauth
  username: root
  password: ''
  table-prefix: auth_
  pool:
    maximum-pool-size: 8
    minimum-idle: 1
    connection-timeout-ms: 5000
    max-lifetime-ms: 1800000
```

- **Terpisah total dari LuckPerms** — koneksi & schema sendiri, tidak pernah
  menyentuh tabel `luckperms_*`. Disarankan pakai database **name berbeda**
  dari LuckPerms walau di host yang sama.
- `table-prefix` hanya boleh karakter `A-Za-z0-9_` (divalidasi saat start).
- `type: sqlite` → file `plugins/AKGAuth/akgauth.db`.

## `security`

```yaml
security:
  password-min-length: 6
  password-max-length: 64
  password-hash: argon2id     # argon2id | bcrypt
  bcrypt-strength: 10
  auth-timeout-seconds: 90
  reconnect-grace-seconds: 60
```

- `password-hash: argon2id` (default) — pure-Java, tanpa native library.
  `bcrypt` untuk kompatibilitas/migrasi.
- `auth-timeout-seconds` — pemain di-kick jika belum login/register dalam X detik.
- Hash **selalu diverifikasi & dihitung di thread async** (tidak membekukan server).

### rate-limit (anti brute-force)

```yaml
  rate-limit:
    max-failures: 5        # gagal ke-N -> lockout
    delay-base-seconds: 1  # delay progresif 1s, 3s, 9s
    lockout-minutes: 10
    attack-threshold: 3    # lockout >= 3x dalam window -> "under attack"
    attack-window-minutes: 60
```

- Setelah lockout, pemain dapat **tantangan angka acak** (captcha chat)
  sebelum boleh mencoba lagi.
- Jika banyak IP berbeda gagal untuk akun yang sama → **lock akun-wide**
  (semua IP) untuk mencegah brute-force rotate-IP.
- "Under attack" memicu notifikasi webhook Discord (jika dikonfigurasi).

### anti-bot

```yaml
  anti-bot:
    enabled: true
    max-joins: 20          # lonjakan join dalam window -> AntiBot mode
    window-seconds: 10
    cooldown-seconds: 120
    max-accounts-per-ip: 3 # batas akun per IP (selalu aktif)
    ip-whitelist: []       # IP bebas dari batas akun (warnet/NAT)
```

## `premium-detection`

```yaml
premium-detection:
  mode: offline   # offline (default) | trust
  cache-minutes: 1440
  http-timeout-ms: 4000
```

- **`offline` (default & disarankan)**: tidak ada auto-detect saat join.
  Semua pemain wajib login/register. Status premium hanya label dari
  `/premium confirm` (disimpan permanen) dan **tidak pernah auto-login**.
- **`trust`**: `/premium confirm` mengecek nama ke Mojang API untuk label —
  tetap **tidak auto-login**.
- Mode `packet` (verifikasi kriptografis) **dinonaktifkan** — handshake belum
  stabil; plugin selalu memakai `offline`/`trust`.

## `sessions` (remember-me)

```yaml
sessions:
  enabled: true
  token-ttl-days: 7
  single-session-policy: kick-old   # kick-old | deny-new | allow-multi
```

- Auto-login via sesi **hanya jika IP cocok** dengan token tersimpan.
- Sesi dari IP berbeda → tidak diwariskan (wajib login penuh).

## `2fa`

```yaml
2fa:
  enabled: true
  issuer: AKGAuth
```
TOTP kompatibel Google Authenticator / Authy. Kelola via `/2fa`.

## `bedrock`

```yaml
bedrock:
  enabled: true
  auto-authenticate: true   # pemain Bedrock otomatis login (tanpa password)
  allow-account-linking: true
```
- `auto-authenticate: false` → pemain Bedrock **wajib password** juga.
- Account linking Bedrock ⇄ Java via `/authlink`.

## `premium`

```yaml
premium:
  allow-backup-password: true
```
Izinkan pemain premium menyetel password cadangan (label premium tidak
mengubah kewajiban login).

## `luckperms`

```yaml
luckperms:
  default-group: ''    # mis. 'default' — diberikan setelah register
  premium-group: ''    # mis. 'premium' — diberikan setelah /premium confirm
```
Kosong = fitur nonaktif. Integrasi **read-only** via API resmi (loadUser async),
tidak pernah menyentuh database LuckPerms.

## `commands`

```yaml
commands:
  allow-self-unregister: true
  require-confirm: true   # /register butuh konfirmasi password
```

## `dialogs`

```yaml
dialogs:
  java-ui: dialog   # dialog | anvil | chat
  dialog-timeout-seconds: 60
```
- `dialog` — Paper Dialog API native (fallback otomatis ke chat jika versi
  Paper tidak mendukung).
- `anvil` — input password via Anvil GUI.
- `chat` — murni chat `/login` & `/register`.

## `messages` (override teks)

Semua pesan bisa diubah di sini tanpa menyentuh `lang/` (format MiniMessage):

```yaml
messages:
  freeze.title: '<red><bold>AKGAuth'
  freeze.login-prompt: '<yellow>Gunakan /login <password>'
  freeze.register-prompt: '<yellow>Gunakan /register <password> <confirm>'
  login.success: '<green>Login berhasil. Selamat datang, %player%!'
```
Path = path di `lang/<bahasa>.yml`. Kosongkan section → pakai default lang.

## `webhook` (Discord)

```yaml
webhook:
  enabled: false
  url: ''
```
Notifikasi "under attack" (brute-force terdeteksi) ke Discord.

## `dashboard` (REST internal — default NONAKTIF)

```yaml
dashboard:
  enabled: false
  port: 8234
  token: ''
```
Hanya bind `127.0.0.1`. Aktifkan + set token (header `X-Auth-Token`).
Endpoint: `GET /health`, `GET /status?uuid=<uuid>`.
