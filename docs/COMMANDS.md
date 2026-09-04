# Perintah AKGAuth

Semua command auth **di-intercept** dan diproses langsung oleh plugin —
command tidak pernah masuk command dispatcher server, sehingga **tidak tampil
di log console** (termasuk password). Lihat [SECURITY.md](SECURITY.md).

## Perintah Pemain (permission `akgauth.use` — default semua pemain)

| Perintah | Fungsi |
|---|---|
| `/register <password> <confirm>` | Daftar akun baru (auto login setelahnya) |
| `/login <password> [kode-2FA]` | Login ke akun |
| `/changepassword <old> <new>` | Ganti password (wajib sudah login) |
| `/unregister <password>` | Hapus akun sendiri (wajib sudah login, opsional dimatikan admin) |
| `/2fa enable` | Aktifkan 2FA (tampilkan secret/QR) |
| `/2fa disable <code>` | Nonaktifkan 2FA |
| `/2fa verify <code>` | Uji kode 2FA |
| `/premium confirm` | Verifikasi ulang label status premium (disimpan permanen) |
| `/authlink <username-java> <password-java>` | Tautkan akun Bedrock ke akun Java |
| `/sessions [revoke <ip>]` | Lihat & cabut sesi aktif |

### Catatan keamanan perintah

- `/changepassword`, `/unregister`, `/2fa`, `/sessions` **wajib sudah login**
  — mencegah pihak yang belum autentikasi mengambil alih akun.
- `/premium confirm` hanya **label** — tidak pernah auto-login.
- Saat freeze, hanya perintah auth di atas yang bisa dijalankan; yang lain
  diblokir.

## Perintah Admin (permission `akgauth.admin` — default OP)

```
/authadmin forcelogin <player>
/authadmin unregister <player>
/authadmin resetpassword <player> <newpass>
/authadmin setpremium <player> <true|false>
/authadmin migrate <AuthMe|nLogin|JPremium|LibrePremium>
/authadmin logs <player>
/authadmin alts <player|ip>
/authadmin iphistory <player>
/authadmin logout <player>
/authadmin logoutall
/authadmin reload
```

| Subcommand | Fungsi |
|---|---|
| `forcelogin <player>` | Tandai pemain sudah login (un-freeze) |
| `unregister <player>` | Hapus akun pemain + cabut semua sesinya |
| `resetpassword <player> <newpass>` | Set password baru pemain |
| `setpremium <player> <true\|false>` | Override status premium manual |
| `migrate <source>` | Impor akun dari plugin auth lama (lihat [MIGRATION.md](MIGRATION.md)) |
| `logs <player>` | Lihat riwayat percobaan login pemain |
| `alts <player\|ip>` | Lacak akun alternatif yang berbagi IP sama secara permanen |
| `iphistory <player>` | Lihat riwayat semua alamat IP yang pernah dipakai akun |
| `logout <player>` | Force logout satu pemain (revoke sesi + kick) |
| `logoutall` | Force logout semua pemain online |
| `reload` | Muat ulang config & bahasa (tanpa restart) |

## Permission

| Permission | Default | Fungsi |
|---|---|---|
| `akgauth.use` | true | Memakai perintah auth dasar |
| `akgauth.admin` | op | Perintah `/authadmin` |

> **Catatan Keamanan**: Permission bypass login (`akgauth.bypass` / `akgauth.bypass.freeze`)
> telah **dihapus total** untuk mencegah kebocoran permission wildcard (`*`) pada server offline.
