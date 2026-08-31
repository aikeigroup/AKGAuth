# Migrasi dari Plugin Auth Lama

AKGAuth dapat mengimpor akun dari plugin auth lain tanpa mereset data pemain.

## Plugin yang Didukung

| Source | Tabel yang dicari | Kolom |
|---|---|---|
| AuthMe | `authme` | `username`, `realname`, `password` |
| nLogin | `nlogin`, `nlogin_users` | `username`, `uuid`, `password` |
| JPremium | `jpremium_data`, `jpremium` | `name`, `uuid`, `password` |
| LibrePremium | `librepremium`, `lp_users` | `username`, `uuid`, `password_hash` |

## Cara Kerja

1. Plugin **mendeteksi tabel otomatis** di database yang sama dengan
   konfigurasi AKGAuth (`MigrationDAO`).
2. Membaca UUID/username/password-hash, lalu mengimpor ke schema `auth_*`.
3. **Data asli tidak diubah** — tabel lama tetap utuh.
4. Akun dengan UUID yang sudah ada **dilewati** (tidak ditimpa).

## Langkah

1. **Arahkan database AKGAuth** ke database yang juga berisi tabel plugin
   lama — set di `config.yml` → `database` (host/name/user/password).
   > Untuk SQLite, salin file `.db` plugin lama ke nama lain, set
   > `database.type: sqlite` dan ganti file-nya (atau impor tabel ke db yang sama).
2. Jalankan:
   ```
   /authadmin migrate AuthMe
   ```
   (ganti source sesuai plugin lama).
3. Cek hasil: pesan `Migrasi AuthMe selesai. N akun diimpor.`
4. **Uji login** dengan akun lama. Jika hash tidak dikenali, reset password:
   ```
   /authadmin resetpassword <player> <newpass>
   ```

## Penanganan Hash

| Hash | Disimpan sebagai | Bisa login langsung? |
|---|---|---|
| bcrypt (`$2a$`/`$2b$`/`$2y$`) | `{bcrypt}...` | ✅ Ya |
| AuthMe `$SHA$salt$hash` | `{legacy}...` | ✅ Ya (diverifikasi) |
| AuthMe `$SHA256$salt$hash` | `{legacy}...` | ✅ Ya (diverifikasi) |
| AuthMe `$MD5$salt$hash` | `{legacy}...` | ✅ Ya (diverifikasi) |
| Format lain (md5 polos, dll.) | `{legacy}...` | ❌ Tidak — **gagal aman**, wajib reset password |

> Hash tak dikenal sengaja **tidak** diverifikasi demi keamanan (md5/sha1
> polos rentan). Pemain yang hash-nya tak dikenal harus reset password via
> admin — tidak ada jalan pintas yang membahayakan.

## Catatan

- Migrasi berjalan **async** (tidak membekukan server).
- Nama tabel dari database **divalidasi** `[A-Za-z0-9_]+` sebelum dipakai di
  SQL (anti injection).
- Jika tabel tidak ditemukan, muncul pesan `Tabel ... tidak ditemukan` —
  periksa `database` config.
