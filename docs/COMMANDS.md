# Perintah AKGAuth

Semua perintah autentikasi **di-intercept** dan diproses langsung oleh plugin sebelum masuk ke command dispatcher server, serta argumen sensitif (password/kode 2FA) di-masking otomatis menjadi `*****` sehingga **tidak tampil di log console**. Lihat [SECURITY.md](SECURITY.md).

---

## Perintah Pemain (permission `akgauth.use` — default: `true`)

| Perintah | Alias | Syarat | Fungsi |
|---|---|---|---|
| `/register <password> <confirm-password>` | `/reg` | Belum login | Mendaftarkan akun baru (langsung login setelah sukses). Jika `commands.require-confirm: false`, cukup `/register <password>`. |
| `/login <password> [kode-2FA]` | `/l` | Belum login | Masuk ke akun yang sudah terdaftar. Tambahkan kode 2FA jika 2FA aktif. |
| `/logout` | — | Sudah login | Keluar dari akun, mencabut semua sesi aktif, dan membekukan kembali pemain sampai login ulang. |
| `/changepassword <old> <new>` | — | Sudah login | Mengganti password akun. |
| `/unregister <password>` | — | Sudah login | Menghapus akun sendiri secara permanen (dapat dinonaktifkan via `commands.allow-self-unregister: false`). |
| `/2fa enable` | — | Sudah login | Mengaktifkan 2FA TOTP dan menampilkan secret / QR code. |
| `/2fa disable <kode>` | — | Sudah login | Menonaktifkan 2FA setelah memverifikasi kode authenticator. |
| `/2fa verify <kode>` | — | Sudah login | Menguji apakah kode 2FA valid. |
| `/premium [status]` | — | Sudah login | Melihat status premium akun saat ini (`true` / `false`). |
| `/premium <password> confirm` | — | Sudah login (Java) | Memverifikasi password akun & mengecek username ke Mojang API lalu mengaktifkan status premium (`is_premium = true`). |
| `/cracked <password>` | — | Sudah login (Java) | Memverifikasi password akun lalu menonaktifkan status premium sendiri (`is_premium = false`) agar kembali memakai login password. |
| `/authlink <username-java> <password-java>` | — | Pemain Bedrock | Menautkan akun Bedrock (Floodgate) ke akun Java yang sudah ada. |
| `/sessions` | — | Sudah login | Melihat daftar sesi aktif (IP, device, masa berlaku). |
| `/sessions revoke <ip>` | — | Sudah login | Mencabut sesi aktif untuk IP tertentu. |

### Contoh Penggunaan Pemain

```text
/register Rahasia123 Rahasia123
/login Rahasia123
/login Rahasia123 482910
/changepassword Rahasia123 BaruBanget456
/premium BaruBanget456 confirm
/cracked BaruBanget456
/2fa enable
/2fa disable 482910
/authlink SteveJava PasswordJava123
/sessions revoke 192.168.1.10
```

### Catatan Keamanan Perintah Pemain

- **Wajib sudah login**: `/logout`, `/changepassword`, `/unregister`, `/2fa`, `/premium`, `/cracked`, dan `/sessions` hanya bisa dijalankan setelah autentikasi — mencegah pihak luar mengubah status atau mengambil alih akun saat pemain masih di-freeze.
- **Saat freeze**: hanya perintah auth (`/register`, `/login`, `/authlink`, dll.) yang diizinkan; seluruh command lain diblokir.
- **Mode `packet` vs `trust`/`offline`**:
  - Status `is_premium = true` hanya melakukan **auto-login kriptografis** jika `premium-detection.mode: packet` aktif di `config.yml`.
  - Pada mode `offline` atau `trust`, pemain tetap wajib memakai password.
- **Akun tanpa password** (hasil `auto-register-premium: true`): tidak bisa langsung memakai `/cracked <password>` sebelum admin menyetel password via `/authadmin resetpassword <player> <newpass>`.

---

## Perintah Admin (permission `akgauth.admin` — default: `op`)

Seluruh perintah admin berada di bawah `/authadmin` (mendukung tab-completion):

```text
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

| Subcommand | Fungsi |
|---|---|
| `forcelogin <player>` | Memaksa pemain yang sedang online menjadi terautentikasi (un-freeze) tanpa password. |
| `logout <player>` | Force logout satu pemain: mencabut semua sesi, membatalkan status auth, dan kick pemain agar login ulang. |
| `logoutall` | Force logout seluruh pemain yang sedang online. |
| `unregister <player>` | Menghapus akun pemain dari database beserta seluruh sesinya. |
| `resetpassword <player> <newpass>` | Mengatur ulang password pemain (otomatis di-hash dengan Argon2id/BCrypt). |
| `setpremium <player> <true\|false>` | Mengubah status `is_premium` pemain secara manual di database. |
| `migrate <source>` | Mengimpor akun dari plugin auth lama (`AuthMe`, `nLogin`, `JPremium`, `LibrePremium`). Lihat [MIGRATION.md](MIGRATION.md). |
| `logs <player>` | Menampilkan 15 riwayat percobaan login terakhir pemain (waktu, hasil, IP, device). |
| `alts <player\|ip>` | Melacak akun alt yang pernah berbagi IP sama secara permanen dari tabel `auth_ip_history`. |
| `iphistory <player>` | Menampilkan semua alamat IP yang pernah dipakai pemain beserta jumlah login dan waktu pertama/terakhir. |
| `update [download]` | Mengecek pembaruan terbaru dari GitHub Releases. Tambahkan `download` untuk langsung mengunduh JAR terbaru ke `plugins/update/`. |
| `reload` | Memuat ulang `config.yml` (termasuk `ConfigUpdater` untuk field baru), file bahasa `lang/`, dan konfigurasi `PremiumDetection`. |

---

## Permission

| Permission | Default | Fungsi |
|---|---|---|
| `akgauth.use` | `true` | Mengakses perintah autentikasi pemain (`/register`, `/login`, `/premium`, `/cracked`, `/2fa`, dll.) |
| `akgauth.admin` | `op` | Mengakses `/authadmin` serta menerima notifikasi pembaruan plugin saat join (`auto-update.notify-admins`) |

> **Catatan Keamanan**: Permission bypass login (`akgauth.bypass` / `akgauth.bypass.freeze`) telah **dihapus total** untuk mencegah kebocoran akses akibat permission wildcard (`*`) atau inheritance OP.
