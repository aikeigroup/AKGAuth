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
- `/premium confirm` mengecek nama ke Mojang API secara manual, hasilnya
  disimpan permanen (`is_premium`) sebagai **label** — **tidak pernah
  auto-login**. Cek nama bukan bukti kepemilikan akun.
- Mode `packet` (verifikasi kriptografis via PacketEvents) **dinonaktifkan**
  — handshake belum stabil dan bisa menggantung login.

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

## Sesi & Single-Session (PRD §13.4)

- Token sesi 64-char acak, terikat UUID + IP + device.
- Auto-login "remember me" **hanya jika IP sama** dengan sesi tersimpan.
- Anomali: sesi aktif dari IP berbeda → auto-login ditolak (wajib login penuh).
- Kebijakan: `kick-old` (default) | `deny-new` | `allow-multi`.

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
- `akgauth.bypass` dan `akgauth.bypass.freeze` adalah **lubang yang disengaja** —
  berikan hanya ke entitas tepercaya.
- Mode `trust`/`offline`: label premium tidak anti-pemalsuan — itu bukan
  bukti kriptografis. Premium kriptografis (`packet`) masih eksperimental
  dan sengaja dimatikan.
