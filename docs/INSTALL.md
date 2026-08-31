# Instalasi AKGAuth

## Persyaratan

| Komponen | Versi |
|---|---|
| Server | **Paper 26.2** (atau turunan: Purpur, dll.) — API baseline 1.21+ |
| Java | **21+** (runtime) |
| Storage | SQLite (bawaan) atau MySQL / MariaDB / PostgreSQL |

## Dependency opsional (soft-dependency)

Plugin tetap berjalan tanpa semua ini; fitur terkait otomatis nonaktif.

| Plugin | Kegunaan | Jika tidak ada |
|---|---|---|
| LuckPerms | Set grup otomatis setelah register / premium | Grup otomatis nonaktif (graceful) |
| Floodgate + Geyser | Deteksi & auto-auth pemain Bedrock, form Bedrock | Pemain Bedrock diperlakukan sebagai pemain biasa |
| PlaceholderAPI | Placeholder `%akgauth_*%` | Placeholder tidak tersedia |
| ViaVersion | Kompatibilitas klien versi lama | Klien lama mungkin tidak bisa join |

## Langkah Instalasi

1. **Letakkan jar** — salin `AKGAuth-1.1.1.jar` ke folder `plugins/` server.

2. **Restart server** — plugin membuat file berikut otomatis:
   - `plugins/AKGAuth/config.yml` — konfigurasi utama
   - `plugins/AKGAuth/lang/id.yml` & `lang/en.yml` — file bahasa
   - `plugins/AKGAuth/akgauth.db` — database SQLite (jika memakai default)

3. **Periksa log** — seharusnya muncul:
   ```
   [AKGAuth] Database terhubung: sqlite (prefix tabel 'auth_')
   [AKGAuth] AKGAuth siap dalam ... ms.
   ```

4. **(Opsional) Sesuaikan config** — lihat [CONFIGURATION.md](CONFIGURATION.md).
   Setelah mengubah `config.yml`, jalankan `/authadmin reload` (tanpa restart).

## Verifikasi Cepat

1. Join server dengan akun apa pun.
2. Pemain harus **di-freeze** (buta, tidak bisa gerak) dan melihat **title
   "AKGAuth" + subtitle "Gunakan /login ..."**.
3. Ketik `/register <password> <password>` → berhasil → un-freeze.
4. Keluar, join lagi → harus `/login <password>` lagi.
5. Cek log: `/login <password>` **tidak boleh** muncul di console (password
   di-intercept, lihat [SECURITY.md](SECURITY.md)).

## Upgrade dari Versi Lama

1. Hentikan server.
2. Ganti jar lama dengan jar baru di `plugins/`.
3. **Config otomatis diperbarui**: field baru di-insert otomatis; nilai yang
   sudah kamu ubah TIDAK ditimpa (hanya WARN di console jika penting).
4. Mulai server. Data (akun, sesi, log) tetap tersimpan di database.

> Jika upgrade lebih dari 2 versi mayor, baca CHANGELOG.md untuk perubahan
> perilaku yang mungkin perlu penyesuaian config.
