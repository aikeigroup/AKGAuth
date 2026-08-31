# Troubleshooting AKGAuth

## Plugin tidak enable / error di startup

### `Failed to initialize pool ... UnsatisfiedLinkError ... NativeDB._open_utf8`
Penyebab: versi lama dengan `org.sqlite` ter-relokasi oleh shade.
**Solusi**: pakai jar ≥ **v1.0.5** (SQLite di-shade di package asli).

### `Gagal menginisialisasi AKGAuth: Failed to initialize pool ...`
- Periksa kredensial/host database di `config.yml` → `database`.
- Untuk MySQL/MariaDB/Postgres: pastikan database & user ada, host bisa
  dijangkau, password benar.
- Pastikan `table-prefix` hanya `A-Za-z0-9_`.

### `Tipe database tidak dikenal`
`database.type` harus salah satu: `sqlite`, `mysql`, `mariadb`, `postgresql`.

## Pemain tidak di-freeze / tidak ada prompt login

- **Penyebab paling umum (sebelum v1.0.7)**: `akgauth.bypass` default `op`
  → pemain OP otomatis bypass. **Solusi**: pakai ≥ v1.0.7 (default `false`),
  atau hapus permission `akgauth.bypass` dari player/group di LuckPerms.
- Periksa log join:
  - `[AKGAuth] ... di-bypass (akgauth.bypass)` → pemain punya permission bypass.
  - `[AKGAuth] ... = pemain Bedrock (Floodgate) — auto-auth` → benar Bedrock
    auto-auth; matikan dengan `bedrock.auto-authenticate: false`.
  - `[AKGAuth] ... di-freeze & diminta login/register` → alur normal.

## Dialog login error `No variables in macro`

Penyebab: versi < v1.1.0 memakai `commandTemplate` dengan variabel macro yang
tidak didukung. **Solusi**: pakai ≥ **v1.1.0** (memakai `CustomClickAction` +
`DialogResponseView`). Fallback otomatis: jika dialog gagal, pemain diarahkan
ke chat `/login`.

## Password tampil di console

- Sejak **v1.1.1** semua command auth di-intercept — tidak masuk dispatcher.
- Jika masih tampil: kemungkinan command lain/log plugin lain yang mencatat,
  atau kamu memakai versi lama. Upgrade.
- Saran tambahan: set `log-commands: false` di `spigot.yml`.

## `Mojang API gagal diakses ... HTTP connect timed out`

- Normal jika memakai mode `offline` (default) — pesan ini tidak muncul lagi.
- Mode `trust`: hanya `/premium confirm` yang memanggil API; timeout = label
  tidak terverifikasi, tidak memengaruhi login.

## Pemain migrasi tidak bisa login

- Hash tak dikenal (md5 polos, dll.) sengaja **gagal aman**.
  **Solusi**: `/authadmin resetpassword <player> <newpass>`.
- Pastikan sudah `/authadmin migrate <source>` dulu.

## `/authadmin` tidak jalan

- Butuh permission `akgauth.admin` (default OP). Cek `hasPermission` player.

## AntiBot terlalu agresif / akun ke-lock

- Batas akun per IP: `security.anti-bot.max-accounts-per-ip` (tambah atau
  whitelist IP di `ip-whitelist`).
- Lockout: `security.rate-limit.max-failures` / `lockout-minutes`.
- Setelah lockout, pemain harus menjawab **tantangan angka** (captcha chat).

## Data hilang / mau reset total

- Hapus `plugins/AKGAuth/akgauth.db` (SQLite) atau tabel `auth_*` di database
  SQL → semua akun/sesi/log hilang. Config & lang tetap.

## Masih buntu?

- Sertakan log lengkap (awal sampai error) dan versi plugin saat melapor.
- Cek `CHANGELOG.md` untuk perubahan perilaku antar versi.
