# Keamanan AKGAuth

Ringkasan model keamanan dan keputusan desain penting.

## Prinsip Inti

1. **Fail-closed** — setiap error (database, Mojang API timeout, apa pun)
   membuat pemain **tetap wajib autentikasi**. Tidak ada celah bypass karena
   error.
2. **Status tidak diwariskan lintas koneksi** (PRD §13.5) — setiap
   `PlayerJoinEvent` dianggap belum login; auto-login via sesi hanya jika
   **IP cocok** dengan token tersimpan.
3. **Zero-conflict LuckPerms** — koneksi & schema database terpisah total;
   integrasi LuckPerms read-only via API resmi (`loadUser` async), tidak
   pernah query tabel `luckperms_*`.
4. **Password tidak pernah masuk log** — semua command auth di-intercept
   dan diproses langsung, tidak lewat command dispatcher (lihat di bawah).

## Freeze Total (sebelum login/register)

Pemain yang belum autentikasi:
- **Tidak bisa gerak** (termasuk lompat), chat, interaksi (block/entity),
  consume, bucket, bed, shear, fish, damage (masuk/keluar), pickup item,
  drop item (tombol Q maupun shift-click inventory), buka inventory
  (kecuali UI auth), atau menjalankan command non-auth.
- Mendapat **effect blindness** (buta total) dan **disembunyikan dari pemain
  lain** (dan pemain lain disembunyikan darinya) — berbasis UUID, aman untuk
  nama Bedrock ber-prefix "." (Geyser).
- Melihat **title + subtitle statis** "Gunakan /login ..." yang diulang
  setiap 3 detik sampai autentikasi selesai.
- Di-**kick** otomatis jika melewati `auth-timeout-seconds`.

## Anti Password Leak ke Console

Mekanisme (sejak v1.1.1):
- `PlayerCommandPreprocessEvent` menangkap semua command auth
  (`/login`, `/register`, `/changepassword`, `/unregister`, `/2fa`,
  `/premium`, `/authlink`, `/sessions`).
- Event **di-cancel** → command **tidak pernah masuk command dispatcher**
  → tidak di-log oleh `log-commands` di `spigot.yml`.
- Argumen di-parse dan diteruskan langsung ke handler internal
  (`AuthCommands.handleCommand`).
- Dialog UI tidak memakai template command; password dibaca via
  `DialogResponseView` dan diproses langsung (tidak jadi string command).
- Anvil UI juga memanggil handler langsung (bukan `performCommand`).

> **Sisa permukaan**: `/authadmin resetpassword <player> <newpass>` TIDAK
> di-intercept (admin command) — password baru akan tampil di console jika
> `log-commands: true`. Disarankan set `log-commands: false` di `spigot.yml`,
> atau terima bahwa command admin tampil (hanya admin yang memakainya).

## Deteksi Premium

- **Default `offline`** — tidak ada panggilan ke Mojang API saat join.
  Semua pemain wajib login/register. Ini menghilangkan masalah timeout
  ("HTTP connect timed out") dan false-positive.
- `/premium <password> confirm` mengecek password akun & nama ke Mojang API,
  lalu menyimpan `is_premium = true`. Untuk menonaktifkannya kembali, pemain
  dapat memakai `/cracked <password>`.
- **Mode `packet`** (verifikasi kriptografis via PacketEvents) kini **aktif dan
  didukung** sejak v1.4.0: menjalankan handshake `ENCRYPTION_REQUEST` /
  `ENCRYPTION_RESPONSE`, memasang enkripsi Netty, dan memverifikasi sesi ke
  `sessionserver.mojang.com/session/minecraft/hasJoined` sebelum auto-login.

## Anti Brute-Force

- Batas percobaan gagal per akun+IP (default 5) → **lockout sementara**.
- **Delay progresif** 1s → 3s → 9s setelah kegagalan.
- Kegagalan dari **banyak IP berbeda** untuk akun sama → **lock akun-wide**
  (semua IP).
- Setelah lockout → **tantangan angka acak** (captcha chat) sebelum mencoba
  lagi; jawaban benar melepas lockout.
- Lockout berulang dalam window → akun ditandai **"under attack"** +
  notifikasi webhook Discord (opsional).
- Semua percobaan dicatat di `auth_login_logs` (audit).

## Anti Bot / Join-Spam

- Deteksi lonjakan join → **AntiBot mode** sementara (nama mencurigakan
  ditolak, registrasi akun baru ditunda).
- **Batas akun per IP** (selalu aktif, bukan hanya saat AntiBot mode) —
  mitigasi pembuatan akun massal; IP whitelist untuk warnet/NAT.
- Nama Bedrock ber-prefix "." dikecualikan dari aturan nama mencurigakan.

## Sesi & Keamanan Auto-Login (Offline-Mode)

- **Auto-login Sesi Dinonaktifkan Default** (`sessions.enabled: false`):
  Pada server offline-mode (cracked), klien Minecraft tidak menyimpan token kredensial
  rahasia di sisi klien. Jika fitur auto-login "remember me" berbasis IP aktif, pemain lain
  yang berada pada **IP yang sama** (satu Wi-Fi/kos/kantor, warnet, atau CGNAT operator seluler)
  bisa otomatis login ke akun pemain yang sedang offline tanpa memasukkan password!
  Oleh karena itu, auto-login berbasis IP dinonaktifkan demi menjamin keamanan akun.
- Token sesi dan tabel `auth_sessions` tetap dipertahankan untuk pencatatan/kompatibilitas,
  namun auto-login saat join tidak dieksekusi.
- Kebijakan single-session: `kick-old` (default) | `deny-new` | `allow-multi`.

## Riwayat IP Permanen & Pelacakan Akun Alt

- Tabel `auth_ip_history` mencatat setiap kombinasi akun, UUID, dan alamat IP secara
  **permanen** (tidak pernah dihapus otomatis).
- Menyimpan metadata audit: `first_seen`, `last_seen`, dan total `login_count`.
- Admin dapat melacak seluruh akun alternatif (alts) yang berbagi IP via `/authadmin alts <player|ip>`
  serta riwayat IP akun via `/authadmin iphistory <player>`.
- Proteksi `max-accounts-per-ip` pada AntiBot mengecek data permanen ini sehingga batasan
  akun per IP tetap efektif dan persisten meskipun server direstart.

## Password Hashing

- Default **Argon2id** (pure-Java via Spring Security Crypto + BouncyCastle)
  — tanpa native library, aman lintas OS.
- Fallback **BCrypt** (config) untuk kompatibilitas/migrasi.
- Verifikasi hash legacy hasil migrasi: bcrypt (`{bcrypt}`), AuthMe
  `$SHA$`/`$SHA256$`/`$MD5$` (`{legacy}`). Format tak dikenal **gagal aman**
  (wajib reset password, tidak ada bypass).

## Batas yang Jujur

- **DDoS level jaringan** (SYN flood, bandwidth) tidak bisa ditangani plugin —
  butuh proteksi hosting/proxy (PRD §13.1). Plugin adalah lapisan aplikasi.
- **Tidak ada permission bypass**: Permission `akgauth.bypass` dan `akgauth.bypass.freeze`
  telah **dihapus total** dari codebase. Pada server offline, permission wildcard (`*`)
  atau OP berisiko menyebabkan pemain masuk tanpa memasukkan password. Semua pemain (termasuk OP/Admin)
  wajib melalui proses login yang aman.
- Mode `offline`: label premium dinonaktifkan demi keamanan konsisten. Semua pemain wajib
  autentikasi melalui sistem password/2FA standar.
