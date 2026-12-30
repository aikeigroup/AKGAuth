# Changelog AKGAuth

## v1.4.5 (2026-12-31) — Hardening Keamanan `verifiedCache` & ViaVersion Fail-Closed

### Keamanan
- **TTL 15 detik & Cleanup `closeFuture` pada `verifiedCache`**: Menutup race window jika pemain premium terputus sebelum `PlayerJoinEvent` selesai — token verifikasi satu-kali langsung dihapus saat koneksi tertutup atau lewat 15 detik.
- **Fail-Closed pada ViaVersion `26.4 -> 26.3`**: Jika redirect `BukkitSessionAuthenticationProvider.redirects` hilang atau gagal dibaca, koneksi langsung diputus alih-alih melanjutkan dengan hash sintetis.

## v1.4.4 (2026-12-31) — Dukungan Client 26.4 via ViaVersion (`Protocol26_3To26_4`)

### Bugfix
- **Dukungan ViaVersion `26.4 -> 26.3` (`PacketEventsLoginListener`)**: Mengambil real Mojang session digest dari `BukkitSessionAuthenticationProvider.redirects` (referensi `ViaLogin.java` FastLoginPlus) ketika client Minecraft 26.4 masuk ke server Paper 26.3 lewat ViaVersion, sehingga verifikasi `hasJoined` tidak lagi ditolak HTTP 204.
- **Urutan Swap Handler ViaVersion**: Menunggu satu siklus Netty eventLoop sebelum memanggil verifikasi Mojang agar ViaVersion sempat menukar handler `decrypt`/`encrypt` ke cipher 26.4.

## v1.4.3 (2026-12-31) — Fix Deadlock Event Loop Enkripsi & Hapus `PlayerChatEvent`

### Bugfix
- **Upgrade PacketEvents ke `2.15.1`**: Menambahkan dukungan penuh untuk Paper/Minecraft **26.3** (sebelumnya `2.13.0` hanya sampai `V_26_2`).
- **Perbaikan `PacketEventsLoginListener`**: Cek `channel.eventLoop().inEventLoop()` sebelum memanggil `syncUninterruptibly()` agar tidak terjadi deadlock/exception saat memasang enkripsi Netty di thread event loop.
- **Logging Diagnostik `[PremiumPacket]`**: Menambahkan log saat memulai handshake enkripsi, hasil verifikasi Mojang sukses, atau penolakan HTTP.
- **Hapus `PlayerChatEvent` Deprecated**: Menghapus listener `onChat(PlayerChatEvent)` dari `PlayerListener` karena Paper sudah memakai `onAsyncChat(AsyncChatEvent)`.

## v1.4.2 (2026-12-31) — Perbaikan Deteksi PacketEvents (`tryInit`)

### Bugfix & Peningkatan
- **Perbaikan `PremiumDetection.tryInit()`**: Menghapus `Class.forName("io.github.retrooper...")` (nama package lama yang menyebabkan `ClassNotFoundException` sehingga mode `packet` selalu fallback ke `offline`) dan langsung mengecek `PacketEvents.getAPI()` yang aman terhadap relocation `maven-shade-plugin`.
- **`/premium` Menampilkan Status & Command**: Saat menjalankan `/premium` atau `/premium status`, selain menampilkan status premium saat ini, plugin juga langsung menampilkan usage `/premium <password> confirm` (jika belum premium) atau `/cracked <password>` (jika sudah premium).

## v1.4.1 (2026-12-31) — Pengamanan `/premium`, Command `/cracked`, & Dokumentasi Lengkap

### Keamanan & Perintah Pemain
- **`/premium <password> confirm`**: Kini mewajibkan password akun sebelum mengaktifkan `is_premium = true` (dengan masking password otomatis di `PlayerListener`).
- **Command Baru `/cracked <password>`**: Pemain dapat menonaktifkan status premium akunnya sendiri (`is_premium = false`) dengan verifikasi password.
- **Kejelasan Prompt Register**: Mengubah placeholder `<confirm>` menjadi `<confirm-password>` di `config.yml` agar pemain tidak salah mengetik kata `confirm`.
- **Dokumentasi Command Lengkap**: Memperbarui [COMMANDS.md](docs/COMMANDS.md) dan [README.md](README.md) untuk seluruh perintah pemain, admin, contoh penggunaan, dan permission.

## v1.4.0 (2026-12-30) — Login Premium Kriptografis (PacketEvents) & Sistem Auto-Update

### Login Premium Kriptografis (`premium-detection.mode: packet`)
- **Inisialisasi PacketEvents Ter-shade**: `AKGAuthPlugin` kini memuat & menginisialisasi PacketEvents (`SpigotPacketEventsBuilder`) di `onLoad`/`onEnable`/`onDisable`.
- **Handshake Enkripsi Penuh (`PacketEventsLoginListener`)**:
  - Mengikuti pola per-channel dari [FastLoginPlus](https://github.com/Hayston1001/FastLoginPlus):
    - Menahan `LOGIN_START` sementara pengecekan database (`is_premium`) atau Mojang API (`auto-register-premium`) berjalan async.
    - Hanya memicu `ENCRYPTION_REQUEST` untuk akun yang benar-benar premium (pemain cracked tidak terganggu).
    - Mendekripsi `SecretKey`, memverifikasi token, mengaktifkan enkripsi cipher pada Netty `Connection`, memverifikasi ke `sessionserver.mojang.com/session/minecraft/hasJoined` (dengan retry), dan me-*replay* `LOGIN_START` secara silent pada Netty event loop.
  - Status terverifikasi bersifat **satu-kali** (`consumeVerifiedPremium`) per koneksi dan langsung melakukan auto-login di `PlayerListener.onJoin`.

### Sistem Auto-Update (`auto-update` + `/authadmin update`)
- **Pengecekan GitHub Releases (`UpdateChecker`)**:
  - Cek versi terbaru dari `https://api.github.com/repos/aikeigroup/AKGAuth/releases/latest` saat startup dan secara berkala (`check-interval-hours`).
  - Notifikasi otomatis ke console dan admin (`akgauth.admin`) saat join (`notify-admins`).
  - Opsional `auto-download: true` untuk mengunduh JAR terbaru secara atomik ke `plugins/update/`.
  - Perintah baru `/authadmin update [download]` untuk cek & unduh pembaruan secara manual.

## v1.3.1 (2026-09-04) — Audit Keamanan: Hapus Bypass Permission, Proteksi Pembajakan 1-IP, Pelacakan IP & Alt Permanen

### Pembersihan Celah Bypass Permission
- **Hapus Total `akgauth.bypass` & `akgauth.bypass.freeze`**:
  Dihapus dari `plugin.yml` dan `PlayerListener`. Pada server offline-mode, permission
  wildcard (`*`) atau inheritance OP di LuckPerms sebelumnya berisiko membocorkan bypass login
  ke pemain tanpa password. Kini semua pemain tanpa terkecuali wajib melewati proses autentikasi penuh.

### Pencegahan Pembajakan Akun 1-IP (Session Auto-Login)
- **Eliminasi Celah Pembajakan Sesi pada IP Bersama**:
  Pada server offline-mode, auto-login berbasis IP berisiko fatal: pemain lain di IP yang sama
  (Wi-Fi bersama/kos/warnet/CGNAT seluler) dapat membajak akun pemain lain yang sedang offline tanpa password.
- Auto-login sesi **dinonaktifkan secara default** (`sessions.enabled: false`) dan logika
  auto-login di `PlayerListener` dihapus demi keamanan absolut akun.

### Pelacakan Akun Alt & Riwayat IP Permanen
- **Tabel Baru `auth_ip_history`**:
  Mencatat riwayat login (UUID, username, IP, `first_seen`, `last_seen`, `login_count`)
  secara **permanen** di database (didukung SQLite, MySQL, MariaDB, PostgreSQL) dengan 3 index performa.
- **Auto-Backfill Async**:
  Plugin otomatis melakukan migrasi data historis dari `auth_login_logs` ke `auth_ip_history`
  saat startup jika tabel history masih kosong.
- **Command Baru `/authadmin alts` & `/authadmin iphistory`**:
  Admin dapat mengecek semua akun alt yang pernah login dari IP tertentu atau berbagi IP dengan
  pemain tertentu via `/authadmin alts <player|ip>`, serta melihat riwayat IP via `/authadmin iphistory <player>`.
- **Enforcement Batas Akun per IP Persisten**:
  `AntiBot.isAccountsPerIpExceeded` kini mengecek `auth_ip_history` secara langsung,
  sehingga batasan akun per IP tetap bertahan dan aktif lintas restart server.

### Penetralan Sistem Premium Tanpa Gangguan UX / Data
- Command `/premium` dinetralkan: tidak lagi memicu request HTTP eksternal ke Mojang API
  dan memberikan penjelasan aman bahwa semua pemain wajib login demi integritas akun.
- Seluruh kolom database existing (`is_premium`, dsb.) dan tabel production tetap utuh
  100% tanpa ada data yang diubah atau dihapus.

### Penguatan Event Listener & Rate Limiter
- **Proteksi Freeze Komprehensif**:
  Menambahkan pemblokiran event saat pemain dalam status belum terautentikasi untuk:
  `PlayerSwapHandItemsEvent`, `VehicleEnterEvent`, `PlayerTeleportEvent`, `PlayerPortalEvent`,
  dan `InventoryClickEvent` (hanya AnvilUI internal yang diizinkan).
- **Perbaikan Thread-Safety RateLimiter**:
  Mengubah `recordLockout` menjadi operasi atomic `compute` di `ConcurrentHashMap` untuk
  mencegah kemungkinan race condition dan `NullPointerException`.
- **Audit Login Bedrock**:
  Pemain Bedrock yang diautentikasi otomatis oleh Floodgate kini dicatat ke `auth_ip_history`
  dan `auth_login_logs` demi audit yang konsisten.

## v1.3.0 (2026-08-31) — Command logout, alias, fix title, session hardening

### Fitur baru
- **`/logout`** — keluar dari akun: revoke SEMUA sesi remember-me + invalidasi
  status + freeze ulang + minta login lagi.
- **`/authadmin logout <player>`** — force logout satu pemain (revoke sesi +
  kick agar wajib login ulang).
- **`/authadmin logoutall`** — force logout SEMUA pemain online.
- **Alias command**: `/l` untuk `/login`, `/reg` untuk `/register` (plugin.yml
  + interceptor anti-leak + masking ikut menangani alias).
- Pesan `/register` diperjelas: `<password> <konfirmasi-password>` di usage,
  prompt freeze, dan plugin.yml.

### Fix title tidak sesuai status
- Akar masalah: freeze pertama di `onJoin` hardcode `mustRegister=true` sebelum
  status "sudah terdaftar?" diketahui (async).
- **Fix**: status "terdaftar?" di-preload di `AsyncPlayerPreLoginEvent` (thread
  async, aman SQL) dan di-cache — jadi title/prompt register-vs-login sudah
  benar sejak freeze pertama. Cache tidak lagi di-reset di `onJoin`.

### Session hardening (keamanan)
- **Revoke semua sesi saat ganti password** (`/changepassword`) dan saat admin
  reset password (`/authadmin resetpassword`) — token sesi lama tidak bisa
  auto-login lagi setelah password diganti (mencegah pencuri dengan token basi).
- **Validasi sesi kini mencocokkan IP + device type** (java vs bedrock) — sesi
  Java tidak bisa auto-login dari klien Bedrock di IP yang sama (dan sebaliknya).

### Fix dialog hilang (regresi v1.2.0)
- Dialog/UI auth kini **selalu tampil langsung di `onJoin`** (instan) — tidak
  lagi menunggu hasil async (yang bisa gagal/terlambat dan membuat dialog tidak
  pernah muncul). Jalur async hanya untuk: load status premium (label) + cek
  sesi remember-me (jika valid → dialog ditutup + unfreeze; jika tidak → dialog
  yang sudah tampil dibiarkan).

## v1.2.0 (2026-08-31) — Perbaikan bug besar (audit + referensi LimboAuth/AuthMe/nLogin/LibreLogin)

Audit menyeluruh terhadap alur auth, thread-safety, dan SQL blocking. Referensi:
pola kick di join (AuthMe), freeze fail-closed, cache query (AuthMe), dan
session binding (LibreLogin).

### Fix keamanan & kebenaran
- **Single-session (kick-old) kini benar-benar bekerja**: koneksi duplikat dengan
  UUID sama di-kick di `PlayerJoinEvent` (sebelumnya `enforceSingleSession` adalah
  no-op — hanya mengandalkan vanilla yang bisa gagal untuk kasus casing/exploit).
- **Freeze fail-closed lebih awal**: pemain langsung di-freeze di `onJoin` (LOWEST)
  SEBELUM query async selesai — tidak ada jeda bebas-gerak saat DB lambat.
- **`onJoin` tidak lagi memblokir main thread**: query premium status + auto-buat
  record Bedrock dipindah ke async.
- **Status login/register di-update hanya di main thread** — race `authenticated`/
  `premiumStatus` map antara thread async dan main thread dihilangkan.
- **Cache `isRegistered`** — pengecekan "sudah terdaftar" tidak lagi query SQL di
  main thread (di-invalidate saat register/unregister/reset/join).

### Fix anti password-leak di command
- **`/authadmin resetpassword <player> <newpass>` kini di-intercept juga** —
  sebelumnya password hasil reset admin masih masuk command dispatcher.
- **Password di-mask di `event.setMessage()` SEBELUM cancel** — plugin lain yang
  mendengarkan `PlayerCommandPreprocessEvent` (logger, anti-cheat) tidak lagi
  melihat password; `setCancelled` saja tidak menyembunyikan message dari
  listener lain.
- **Interceptor tidak lagi `ignoreCancelled`** — tetap memproses & masking
  command auth meskipun plugin lain sudah membatalkan event (sebelumnya bisa
  dilewati → password bocor ke dispatcher).
- **Fix bug parah: password tidak lagi di-lowercase** — `parseArgs` sebelumnya
  memakai message yang sudah di-lowercase, sehingga `/login Secret123` dianggap
  `secret123`. Sekarang memakai message asli dengan pencocokan command
  case-insensitive (`/Login`, `/LOGIN` tetap dikenali, argumen preserve case).
- **Auto-disable `spigot.yml commands.log`** (tulis permanen + set
  `SpigotConfig.commandsLog` via refleksi saat runtime) — baris
  `"<player> issued server command: /login ..."` dicetak oleh server di level
  internal SEBELUM event Bukkit, jadi tidak bisa dicegah dari event; satu-satunya
  cara adalah mematikan log-command server.
- **Anti-double-execution**: di Paper, command tetap diteruskan ke dispatcher
  meski event di-cancel → `/login` diproses 2x (terlihat dari log ganda).
  Ditambahkan debounce 750ms per pemain di `AuthCommands.handleCommand` &
  `AdminCommands.onCommand`.
- Log tidak lagi dobel prefix `[AKGAuth] [AKGAuth]`.

### Fix performa (SQL/hash tidak memblokir main thread)
- `/changepassword`, `/unregister`, `/2fa` (enable/disable/verify), `/sessions`,
  `/authadmin resetpassword` — semua operasi hash Argon2 + SQL dipindah ke async.
- Dashboard REST `/status` — query `isRegistered` tidak lagi di thread HTTP.

### Fix UI
- **FormUI Bedrock**: form kini punya handler submit yang benar-benar memproses
  login/register (sebelumnya form tampil tapi tidak melakukan apa-apa). Response
  diproses di main thread (Cumulus memanggil callback dari thread Geyser).
- **AnvilUI**: item slot 0 tanpa display name agar field rename aktif (sebelumnya
  item sudah bernama → hasil rename tidak pernah muncul di slot 2).
- **DialogUI**: prompt login/register di-render via MiniMessage (sebelumnya tag
  `<yellow>` dll. tampil literal).
- Pesan `twofa.qr` yang hilang ditambahkan ke lang id/en.

### Fix lainnya
- **PremiumDetection**: cache hasil Mojang API kini punya TTL
  (`premium-detection.cache-minutes`) — hasil tidak basi selamanya.
- **AntiBot**: counter akun per-IP dihitung atomik (`compute`) — cegah race
  antar-thread yang bisa melebihi batas.
- **UIManager.cleanup** tidak lagi menghapus status UI pemain yang masih online.
- Pesan captcha diperjelas: `/login <code>` (bukan "ketik di chat").

## v1.1.2 (2026-08-31) — Dokumentasi lengkap

- Tambah folder `docs/`:
  - INSTALL.md — persyaratan, instalasi, verifikasi, upgrade
  - CONFIGURATION.md — semua opsi config.yml + auto-update
  - COMMANDS.md — perintah pemain & admin, permission
  - SECURITY.md — model keamanan, freeze, anti password leak, batas jujur
  - API.md — AuthAPI, events, PlaceholderAPI untuk developer
  - MIGRATION.md — impor akun dari plugin auth lama
  - TROUBLESHOOTING.md — solusi masalah umum
- README ditautkan ke semua docs

## v1.1.1 (2026-08-31) — Command auth di-intercept (password tidak tampil di console)

- **SEMUA command auth (`/login`, `/register`, `/changepassword`, `/unregister`,
  `/2fa`, `/premium`, `/authlink`, `/sessions`) di-intercept** di
  `PlayerCommandPreprocessEvent`: event di-cancel lalu diproses langsung via
  handler internal — command TIDAK pernah masuk command dispatcher.
- Efek: **password tidak pernah tampil di log console** meskipun
  `spigot.yml` `log-commands: true`.
- Anvil UI juga memakai handler langsung (bukan `performCommand`).
- Berlaku baik saat freeze maupun sudah login — konsisten & aman.
- Versi 1.1.1

## v1.1.0 (2026-08-31) — Fix dialog "No variables in macro" + config auto-update

- **Fix dialog**: tidak lagi memakai `commandTemplate` dengan variabel macro
  (di Paper 26.2 gagal "No variables in macro"). Submit dialog memakai
  `CustomClickAction` (register callback) yang membaca nilai input via
  `DialogResponseView` lalu menjalankan login/register langsung.
- **Password tidak pernah menjadi string command** — tidak bocor ke log console.
- **Config auto-update**: field baru di config.yml DI-INSERT otomatis dari
  default bawaan saat startup/reload. Nilai yang SUDAH ADA tidak ditimpa —
  jika berbeda dari default terbaru dan termasuk field penting, muncul WARN
  di console (bukan ditimpa).
- Versi 1.1.0

## v1.0.9 (2026-08-31) — Pesan (title/subtitle/dll) bisa diset dari config.yml

- Section baru `messages` di config.yml: override SEMUA teks pesan
  (termasuk freeze.title, freeze.login-prompt, freeze.register-prompt,
  login.success, dll.) tanpa menyentuh folder lang/
- Format MiniMessage; reload via /authadmin reload (tanpa restart)
- Default tetap dari file bahasa (lang/id.yml / en.yml)
- Versi 1.0.9

## v1.0.8 (2026-08-31) — Title + subtitle statis saat belum login/register

- Pemain yang di-freeze (belum login/register) kini melihat title+subtitle
  statis yang diulang setiap 3 detik sampai autentikasi selesai:
  - title: "AKGAuth" (merah)
  - subtitle: "Gunakan /login <password>" atau "Gunakan /register <password> <confirm>"
    (otomatis menyesuaikan status terdaftar/belum)
- Title dibersihkan saat login/register sukses (resetTitle)
- Teks sepenuhnya dari file lang (id/en, MiniMessage)
- Versi 1.0.8

## v1.0.7 (2026-08-31) — Fix: pemain tidak di-freeze (bypass permission default op)

Masalah: permission `akgauth.bypass` default-nya `op` — pemain OP (termasuk
pemilik server) otomatis di-bypass, tidak di-freeze, tidak ada prompt login,
bisa gerak bebas & lihat item.

Perbaikan:
- `akgauth.bypass` default jadi **false** — siapa pun (termasuk OP) wajib
  login/register, kecuali permission diberikan eksplisit
- Tambah log diagnostik di onJoin: bypass / bedrock auto-auth / freeze+prompt,
  supaya alur auth gampang dilacak
- Versi 1.0.7

## v1.0.6 (2026-08-31) — Mode offline default, hapus auto-detect premium

Menanggapi masalah nyata: auto-detect premium via Mojang API sering timeout
("HTTP connect timed out") dan tidak bisa diandalkan.

- **Mode `offline` jadi default**: TIDAK ada HTTP Mojang otomatis saat join.
  Semua pemain wajib login/register — tidak ada auto-login premium.
- **Premium hanya label** via `/premium confirm` (cek manual, disimpan permanen
  ke DB `is_premium`), TIDAK pernah auto-login.
- **Fail-closed**: jika ada error (DB, Mojang API timeout, dll.), pemain tetap
  wajib autentikasi — tidak ada celah.
- Hapus seluruh path auto-login premium (`autoLoginPremium` di AuthManager &
  PlayerListener) — dead code berbahaya dihilangkan.
- `config.yml` mode default `offline`; mode `trust` hanya untuk label saat
  `/premium confirm`; mode `packet` tetap dinonaktifkan.

## v1.0.5 (2026-08-31) — Fix kritis SQLite native shade

- Hapus relokasi shade `org.sqlite` — driver SQLite mengekstrak library native
  dari path hardcoded `/org/sqlite/native/...`; relokasi mematahkan loading
  `.so` dan menyebabkan `UnsatisfiedLinkError` / "Failed to initialize pool"
  saat plugin di-enable.
- `org.sqlite` di-shade di package asli (konsisten dengan `org.slf4j`).
- Verifikasi: `libsqlitejdbc.so` kembali ke `org/sqlite/native/...`.

## v1.0.4 (2026-08-31) — Audit keamanan menyeluruh (pass 1-4)

Audit ulang baris-per-baris seluruh kode; semua temuan diperbaiki:

KRITIS:
- Mode `packet` (premium kriptografis) DINONAKTIFKAN total — handshake
  ENCRYPTION_REQUEST belum stabil dan bisa menggantung login. Mode efektif
  selalu `trust` (default), dengan peringatan sekali saat config minta packet.
- `/premium confirm` tidak lagi auto-login — hasil cek nama via Mojang API
  (trust) bukan bukti kepemilikan akun (anti impersonasi).
- Migrasi: hash `$SHA$` AuthMe TIDAK lagi salah dikira bcrypt; verifikasi
  legacy AuthMe SHA/SHA256/MD5 didukung; format tak dikenal gagal aman
  (wajib reset password, tidak ada bypass login).
- `findByUsername` memakai record terbaru (LAST_LOGIN DESC) — mencegah
  reset password akun yang salah saat username duplikat historis.
- Prefix tabel divalidasi `[A-Za-z0-9_]+` sebelum dipakai di SQL DDL.
- `verifyCaptcha` benar-benar melepas lockout akun-wide + per-IP.
- Whitelist command saat freeze memakai exact-match (cegah `/loginfake`).

SERIUS:
- Freeze total: blokir lompat (Y), consume, bucket, bed, shear, fish,
  vehicle damage; hapus handler vehicle collision yang salah.
- Anvil UI auth dilacak per-UUID (bukan window 5 detik) — pemain lambat
  mengetik tidak terkunci; anvil dunia tetap diblokir.
- `/sessions` wajib sudah login (cegah bocor daftar IP).
- FormUI: null-check method refleksi (cegah NPE saat Cumulus 2.x).
- Dashboard: `/health` juga butuh token; executor fixed (2 thread).
- `register()` sinkron di-private (cegah callEvent dari thread async);
  `autoLoginPremium` guard main thread.
- Log warning mode packet hanya sekali (anti log-spam).
- Pesan admin `resetpassword`/`unregister` diperbaiki.

## v1.0.3 (2026-08-31) — Freeze visual (blindness + hide), anti drop item, audit lanjutan

Fitur baru (sesuai permintaan & praktik standar plugin auth):
- **Force blindness**: pemain yang belum login buta total (tidak bisa melihat
  dunia/item) sampai auth selesai
- **Hide player**: pemain belum login disembunyikan dari pemain lain (dan
  pemain lain disembunyikan darinya) — berbasis UUID, aman untuk nama Bedrock
  ber-prefix "." (Geyser) karena tidak pernah match by string
- **Anti drop item**: blokir drop via tombol Q dan via inventory (shift-click,
  drag keluar) saat freeze
- Penerapan hide juga berlaku untuk pemain yang join setelahnya (pemain frozen
  selalu tersembunyi dari siapa pun)

Audit lanjutan:
- **Anvil click hanya untuk pemain frozen** (pemain login yang pakai anvil dunia
  tidak terpicu /login)
- **Counter akun-per-IP dibersihkan berkala** (tidak terkunci permanen)
- **Anti brute-force rotate-IP**: kegagalan dari banyak IP berbeda utk akun sama
  → lock akun-wide (semua IP) + batasi jejak entry agar tidak membengkak
- **SQL injection di migrasi ditutup**: identifier tabel/kolom divalidasi
  [A-Za-z0-9_]+ sebelum disisipkan ke query
- **Mode packet makin aman**: hanya efektif jika listener benar-benar terdaftar;
  jika tidak, fallback otomatis ke trust
- **onQuit** membersihkan freeze state (blindness/hide) dengan benar

## v1.0.2 (2026-08-31) — Perbaikan MySQL/MariaDB + audit keamanan tambahan

Dukungan database:
- **Fix MySQL 8**: `CREATE INDEX IF NOT EXISTS` tidak didukung MySQL —
  index dibuat portabel dengan penanganan error "already exists" (idempotent)
- **Fix MariaDB**: `mysql-connector-j` 9.x tidak kompatibel dengan MariaDB —
  driver resmi `mariadb-java-client` ditambahkan & dipilih otomatis via
  `database.type: mariadb` (JDBC URL `jdbc:mariadb://`)
- Test integrasi DDL baru (SQLite in-memory): schema idempotent, tabel &
  index terbentuk, insert/select valid

Audit keamanan tambahan:
- **Impersonasi premium di mode `trust` ditutup**: auto-login tanpa password
  HANYA di mode `packet` (kriptografis). Mode `trust` sekarang selalu wajib
  password — sesuai PRD 5.1 ("trust tetap wajib password")
- **Soft-lock dihapus**: pemain premium mode trust tidak lagi mendapat pesan
  "auto-login" tanpa benar-benar di-authenticate
- **Sabotase 2FA ditutup**: `/2fa enable` wajib sudah login — mencegah
  penyerang mengunci akun korban dengan 2FA miliknya
- **Self-kick diperbaiki**: `enforceSingleSession` tidak lagi menendang
  pemain yang baru saja login
- **MiniMessage injection dicegah**: placeholder user-controlled (nama, IP)
  di-escape (`<` `>`) sebelum di-render
- **Batas akun per IP selalu aktif** (bukan hanya saat anti-bot mode)
- **Anvil dunia diblokir saat freeze**: pengecualian hanya untuk AnvilUI auth
- **`isPremiumName`** tidak lagi memanggil HTTP untuk nama non-Java
  (Bedrock ber-spasi/prefix) — cegah IllegalArgumentException
- `/changepassword` & `/unregister` wajib sudah login — cegah takeover akun
  oleh pihak yang belum login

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
