# Changelog AKGAuth

## v1.0.1 (2026-08-31) — Hardening keamanan

Audit keamanan menyeluruh; memperbaiki celah yang ditemukan:

- **Freeze total**: blokir chat via `AsyncChatEvent` (Paper modern; sebelumnya hanya
  `PlayerChatEvent` legacy yang tidak di-fire), blokir interaksi entity,
  damage ke entity lain, pickup item, buka inventory (kecuali Anvil auth)
- **Performa/anti-DoS**: hashing & verifikasi Argon2 dipindah ke async thread
  (`loginAsync`/`registerAsync`) — tidak lagi memblokir main thread;
  HTTP Mojang di join tidak lagi sinkron (hasil async diproses setelah join)
- **Thread-safety**: event Bukkit, `getPlayer()`, dan LuckPerms dipanggil hanya
  di main thread (sebelumnya bisa terpanggil dari async thread via register/login)
- **Mode packet ditandai eksperimental** dengan peringatan saat aktif — handshake
  belum sepenuhnya andal; mode `trust` tetap default yang direkomendasikan
- `/premium confirm` & `/authlink`: API Bukkit dipanggil di main thread

## v1.0.0 (2026-08-31)

Implementasi penuh PRD (6 fase):

### Fase 1 — Core auth
- Setup Maven Project: Paper 26.2 (`paper-api 26.2.build.121-stable`), Java 21 target, package `net.aikeigroup.akgauth`
- Database terpisah total dari LuckPerms: HikariCP pool dedicated, schema `auth_*` (players, sessions, login_logs, bedrock_links, 2fa), prefix tabel konfigurabel
- Password hashing: Argon2id pure-Java (Spring Security Crypto + BouncyCastle), fallback BCrypt
- Register/login, freeze total sebelum auth (pola AuthMe-style, aman berdampingan LuckPerms — PRD 12.10), timeout kick
- Commands pemain & admin lengkap, API publik (AuthAPI + 5 events), i18n MiniMessage (id/en)

### Fase 2 — Premium detection + LuckPerms
- Offline UUID konsisten (algoritma `OfflinePlayer.getUUID`) — kompatibel lintas plugin
- `PremiumStatusDetectedEvent` di-fire saat status premium terdeteksi
- Config grup LuckPerms (`luckperms.default-group` / `premium-group`), apply via `loadUser` async (PRD 12.11)
- Mode deteksi: `trust` (Mojang API) dan `packet` (PacketEvents ENCRYPTION_REQUEST handshake kriptografis)

### Fase 3 — Floodgate/Geyser
- Auto-bypass pemain Bedrock, deteksi via Floodgate API (reflection, soft-dependency)
- Account linking Bedrock ⇄ Java: tabel `auth_bedrock_links` + link level Floodgate (`PlayerLink` API)
- Prefix Bedrock `.` dikecualikan dari aturan anti-bot nama mencurigakan

### Fase 4 — Dialog & Form UI
- Paper Dialog API **native** 26.2 (`Dialog.create` + `DialogInstancesProvider` + `TextDialogInput` + `CommandTemplateAction`), ditampilkan via `Audience#showDialog`
- Fallback berjenjang: Dialog → Anvil GUI (input rename) → chat (config `dialogs.java-ui`)
- Form Bedrock via Cumulus (reflection, fallback 2.x → 1.x)

### Fase 5 — Keamanan lanjutan
- Single-session `kick-old`: login baru meng-kick sesi lama yang masih online
- Deteksi anomali IP: sesi aktif dari IP berbeda memaksa verifikasi ulang penuh
- Tantangan angka acak (captcha chat) setelah lockout
- Notifikasi "under attack" ke webhook Discord (opsional)
- 2FA TOTP, rate-limit + lockout, anti-bot join-spam, limit akun per IP, audit log

### Fase 6 — Developer API & tools
- AuthAPI via Bukkit ServicesManager
- PlaceholderAPI expansion `%akgauth_*%`
- Dashboard REST internal (localhost-only, default nonaktif)
- Migration tool: AuthMe / nLogin / JPremium / LibrePremium
- Periodic cleanup task
- Unit tests: hashing (Argon2/BCrypt), TOTP, OfflineUUID, RateLimiter (10 test lulus)
