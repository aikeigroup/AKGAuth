# PRD — Plugin Authentication untuk Paper 26.2

**Nama Proyek:** (isi nama plugin, contoh: `NovaAuth`)
**Platform Target:** Paper 26.2 (build terbaru, kompatibel turunan seperti Purpur)
**Bahasa Pemrograman:** Java 21 runtime minimum (Paper sendiri di-compile dengan JDK 25; disarankan target Java 21 agar plugin tetap jalan di server yang belum pindah ke JDK 25)
**Versi Dokumen:** 1.1 (setelah riset API & dependency)
**Status:** Draft untuk pengembangan

> **Catatan penting hasil riset:** Sejak update 26.1, Mojang & PaperMC mengganti skema penomoran versi dari format lama `1.21.x` menjadi format berbasis tahun: `26.1`, `26.2`, dst (bukan lagi "1.26.2"). Jadi target resmi proyek ini adalah **Paper versi `26.2`** (artifact: `io.papermc.paper:paper-api:26.2.build.xxx-stable` atau range `[26.2.build,)`). Paper 26.2 juga sudah migrasi ke **Adventure 5** (API lama yang deprecated sudah dihapus, termasuk `BookMeta` lama & `ClickEvent`/`HoverEvent` lama) — ini berpengaruh ke cara kita membangun teks dialog/form nanti. Sumber: papermc.io/news/26-2, papermc.io/news/26-1, GitHub PaperMC/Paper.

---

## 1. Latar Belakang & Masalah

Server ingin menjalankan mode **online-mode: false** (agar bisa menerima akun cracked/offline) tanpa kehilangan kemampuan memverifikasi pemain yang benar-benar punya akun premium (Mojang/Microsoft) secara otomatis. Server juga sudah memakai **LuckPerms** untuk permission & grup, dan tidak boleh ada risiko data LuckPerms rusak, tertimpa, atau bentrok akibat plugin auth baru ini. Server juga menerima pemain Bedrock melalui **Geyser + Floodgate**, yang secara arsitektur tidak boleh diminta login/register karena Floodgate sudah punya sistem autentikasi sendiri.

## 2. Tujuan (Goals)

1. Satu plugin auth yang menangani **akun premium dan akun offline/cracked dalam satu server yang sama**, dengan deteksi otomatis tanpa konfigurasi manual per-pemain.
2. **Zero-conflict** dengan database LuckPerms — schema, tabel, dan koneksi terpisah total.
3. Pemain **Floodgate/Geyser (Bedrock) auto-bypass** proses login/register (opsional dengan linked-account).
4. UI modern memakai **Dialog (Adventure/Paper Dialog API)** untuk Java Edition dan **Bedrock Form API** untuk pemain Bedrock, bukan hanya chat berbasis command.
5. Fitur lengkap (bukan MVP): keamanan tingkat lanjut, migrasi dari plugin auth lain, API developer, multi-bahasa, dan admin tools.

## 3. Non-Goals

- Tidak menggantikan LuckPerms sebagai sistem permission (hanya integrasi baca status, tidak menulis ke tabel LuckPerms).
- Tidak menyediakan sistem economy/shop.
- Tidak mem-fork kode Floodgate/Geyser; hanya berinteraksi via API resmi mereka.

## 4. Target Pengguna

- Pemilik server survival/faction/skyblock campuran (premium + cracked + Bedrock) dengan populasi menengah–besar.
- Admin server yang butuh migrasi mulus dari AuthMe/nLogin/JPremium/LibrePremium tanpa reset data pemain.

---

## 5. Fitur Utama (Full Feature Set)

### 5.1 Deteksi & Autentikasi Akun
- **Auto-detect Premium vs Cracked** saat pemain connect — **ini bagian paling rawan secara teknis, jadi mekanismenya dijelaskan eksplisit (lihat juga 12.9 untuk detail hasil riset):**
  - Masalah dasarnya: kalau server di-set `online-mode: false`, secara protokol Minecraft **client premium maupun cracked sama-sama langsung dianggap "berhasil login"** tanpa proses verifikasi kriptografi ke Mojang — jadi server **tidak otomatis tahu** siapa yang punya akun asli.
  - Solusi yang benar-benar dipakai plugin sejenis (FastLogin, dll.): plugin **menyisipkan diri di antara proses login** menggunakan library packet interception (**PacketEvents** — direkomendasikan; atau ProtocolLib sebagai alternatif lama), lalu untuk username yang pernah tercatat sebagai premium, plugin **memalsukan proses `ENCRYPTION_REQUEST` seperti server online-mode sungguhan**, menunggu client merespons dengan `ENCRYPTION_RESPONSE`, lalu memverifikasi ke `sessionserver.mojang.com` seperti biasa. Jika client tidak merespons enkripsi (berarti client cracked), proses lanjut sebagai login offline normal.
  - Ini berarti **PacketEvents adalah dependency wajib (hard-dependency), bukan opsional**, untuk mewujudkan fitur "auto-detect premium" di server `online-mode: false`. Tanpa packet interception, deteksi premium hanya bisa dilakukan secara pasif (cek nama pernah premium via cache Mojang) tanpa jaminan kriptografis bahwa yang connect memang pemilik akun aslinya.
  - Jika pemilik server tidak ingin dependency packet-level (karena alasan stabilitas/kompleksitas), sediakan **mode alternatif "Trust-on-First-Use"**: plugin hanya mengecek status premium via Mojang API (nama terdaftar sebagai akun premium atau tidak) tanpa verifikasi kriptografis, lalu tetap mewajibkan password untuk keamanan tambahan. Mode ini lebih sederhana tapi tidak 100% anti-pemalsuan nama.
  - Setelah premium terverifikasi (dengan salah satu mode di atas) → pemain **auto-login** tanpa perlu `/login`.
  - Jika tidak terverifikasi premium → dianggap offline/cracked → wajib `/register` dan `/login` seperti biasa.
  - Opsi **"Premium Auto-Login dengan Password Cadangan"**: pemain premium tetap bisa set password opsional untuk proteksi tambahan (anti session-hijack saat mode offline dieksploitasi).
- Dukungan **name-change detection** (pemain premium ganti nama Mojang tetap dikenali via UUID, bukan username).
- Dukungan **UUID cracked konsisten** (offline UUID dihitung dengan algoritma standar `OfflinePlayer.getUUID` agar kompatibel dengan plugin lain yang menyimpan data berbasis UUID).

### 5.2 Dukungan Floodgate/Geyser (Bedrock)
- Deteksi pemain Bedrock via **Floodgate API** (`FloodgateApi.getInstance().isFloodgatePlayer(uuid)`).
- Pemain Bedrock **otomatis skip login/register** (karena sudah diverifikasi oleh Floodgate/Xbox Live), kecuali admin mengaktifkan mode "wajib password" untuk Bedrock juga.
- Fitur **Account Linking** (opsional): pemain Bedrock bisa menautkan akun Bedrock-nya ke akun Java premium/cracked yang sudah terdaftar, agar data (inventory, statistik) menyatu — mengikuti pola umum plugin seperti FloodgateAuth.
- Prefix username Bedrock (misal `.`) otomatis dikenali dan tidak memicu validasi format username Java.

### 5.3 Dialog & Form UI
- **Java Edition**: memakai Paper **Dialog API** (native 1.21.6+/1.26.2) untuk:
  - Form register (input password + konfirmasi via text input dialog).
  - Form login.
  - Menu pengaturan akun (ganti password, aktifkan 2FA, lihat sesi aktif/log login).
  - Fallback ke **Anvil GUI / Chat-based input** otomatis jika versi klien tidak mendukung Dialog API (untuk kompatibilitas viewer versi lama via ViaVersion).
- **Bedrock Edition**: memakai **Geyser Forms API** (Simple Form / Custom Form / Modal Form) untuk proses linking akun & pengaturan, konsisten secara visual dengan versi Java.
- Semua form dapat dikonfigurasi teksnya lewat file bahasa (i18n).

### 5.4 Keamanan
- Hashing password: **Argon2id** (default) dengan opsi fallback **BCrypt** untuk migrasi data lama.
- **Rate limiting & anti-bruteforce**: limit percobaan login per IP/per akun, delay progresif, auto-blacklist sementara.
- **Anti-bot protection**:
  - Freeze pemain (tidak bisa gerak, chat, interaksi, damage, drop item) sebelum auth selesai.
  - Timeout otomatis kick jika tidak login/register dalam X detik (configurable).
  - Deteksi nama/koneksi mencurigakan (opsional integrasi CAPTCHA sederhana via chat/dialog).
  - Limit jumlah akun per IP (configurable, dengan whitelist IP untuk warnet/NAT).
- **2FA (Two-Factor Authentication)** opsional berbasis TOTP (kompatibel Google Authenticator) untuk akun offline maupun premium.
- **Session/Remember-Me**: token sesi terikat IP + device fingerprint, durasi bisa dikonfigurasi, auto re-login jika IP & token cocok dalam durasi tertentu.
- **Login history & audit log**: mencatat IP, waktu, hasil (sukses/gagal), device (Java/Bedrock).
- Proteksi **anti-alt/anti-VPN** (opsional, integrasi API eksternal seperti IPQualityScore — dijadikan modul opsional agar tidak wajib API key).

### 5.5 Integrasi LuckPerms (Tanpa Konflik)
- **Database terpisah sepenuhnya**: plugin ini memakai koneksi & schema/tabel sendiri (prefix tabel unik, misal `auth_players`, `auth_sessions`, `auth_login_logs`), **tidak pernah** menulis ke tabel `luckperms_*`.
- Mendukung driver database sendiri secara independen (MySQL/MariaDB/PostgreSQL/SQLite/H2), dikonfigurasi terpisah dari config LuckPerms — bahkan jika keduanya memakai host MySQL yang sama, digunakan **database name berbeda** atau **schema berbeda** untuk isolasi total.
- Integrasi bersifat **read-only** terhadap LuckPerms API:
  - Contoh: memberi grup default setelah register sukses (`user.getPrimaryGroup()` diset via LuckPerms API resmi, bukan query manual ke DB LuckPerms).
  - Event hook: saat pemain terverifikasi premium, bisa otomatis assign permission/group premium (misal grup `premium`) — dilakukan lewat **LuckPerms API (soft-dependency)**, bukan manipulasi database langsung.
- Startup-safety check: plugin memverifikasi koneksinya sendiri terpisah dari LuckPerms; jika LuckPerms tidak terdeteksi, fitur grup otomatis dinonaktifkan tanpa error fatal (graceful degradation).

### 5.6 Manajemen Akun (Command & Fitur Pemain)
- `/register <password> <confirm>`
- `/login <password>`
- `/changepassword <old> <new>`
- `/unregister <password>` (self-service, opsional dimatikan admin)
- `/2fa enable|disable|verify <code>`
- `/premium confirm` — verifikasi ulang status premium manual jika auto-detect gagal
- `/authlink` — untuk pemain Bedrock menautkan akun
- `/sessions` — lihat & revoke sesi aktif

### 5.7 Fitur Admin
- `/authadmin forcelogin <player>`
- `/authadmin unregister <player>`
- `/authadmin resetpassword <player> <newpass>`
- `/authadmin setpremium <player> <true/false>` — override manual
- `/authadmin migrate <AuthMe|nLogin|JPremium|LibrePremium>` — tool migrasi data
- `/authadmin logs <player>` — lihat riwayat login
- Dashboard opsional (web panel via REST API internal, dimatikan default demi keamanan).

### 5.8 Konfigurasi & Lokalisasi
- `config.yml` modular: bagian terpisah untuk `database`, `security`, `bedrock`, `premium-detection`, `dialogs`, `messages`.
- Multi-bahasa penuh (folder `lang/`, mendukung placeholder `%player%`, MiniMessage/Adventure formatting untuk warna & style modern.
- Semua pesan, judul dialog, dan teks form bisa diedit tanpa reload kode (auto-reload via `/authadmin reload`).

### 5.9 API untuk Developer Lain
- Event API: `PlayerPreAuthEvent`, `PlayerAuthenticatedEvent`, `PlayerRegisterEvent`, `PremiumStatusDetectedEvent`, `BedrockLinkEvent`.
- Expose service via `ServicesManager` Bukkit agar plugin lain bisa cek status auth pemain (`AuthAPI.isAuthenticated(uuid)`).
- PlaceholderAPI expansion (opsional): `%auth_status%`, `%auth_type%` (premium/cracked/bedrock).

### 5.10 Kompatibilitas & Migrasi
- Soft-dependency: LuckPerms, Floodgate, Geyser-Spigot, PlaceholderAPI, ViaVersion.
- Migration tool otomatis mendeteksi tabel plugin auth lama dan mengimpor UUID, password hash, email (jika ada) ke schema baru tanpa downtime data.
- Backward-compat: mendukung Paper 1.20.x ke atas sebagai baseline API, dioptimalkan untuk 1.26.2 (menyesuaikan perubahan Dialog API & event terbaru).

---

## 6. Arsitektur Teknis (Ringkas)

```
plugin/
 ├─ core/            (lifecycle, config loader, dependency check)
 ├─ database/        (connection pool terpisah — HikariCP, schema sendiri)
 ├─ auth/            (logika premium-detection, session, password hashing)
 ├─ integration/
 │   ├─ luckperms/   (read-only hook via LuckPerms API)
 │   ├─ floodgate/   (deteksi & linking Bedrock)
 │   └─ geyserforms/ (form UI Bedrock)
 ├─ ui/
 │   ├─ dialog/      (Paper Dialog API — Java)
 │   └─ gui-fallback/(Anvil/chat fallback)
 ├─ security/        (rate-limit, anti-bot, 2FA, audit log)
 ├─ api/             (public API & events untuk plugin lain)
 └─ commands/
```

- **Database Pooling**: HikariCP dedicated pool, konfigurasi timeout & pool size sendiri agar tidak membebani pool LuckPerms.
- **Async-first**: semua query DB dan panggilan Mojang API dijalankan async agar tidak nge-freeze main thread server.

## 7. Skema Database (Contoh, Prefix Kustom)

| Tabel | Fungsi |
|---|---|
| `auth_players` | uuid, username, password_hash, is_premium, created_at, last_login |
| `auth_sessions` | uuid, token, ip, device_type (java/bedrock), expires_at |
| `auth_login_logs` | uuid, ip, timestamp, result, device_type |
| `auth_bedrock_links` | bedrock_uuid, java_uuid, linked_at |
| `auth_2fa` | uuid, totp_secret, enabled |

> Semua nama tabel diberi prefix yang bisa dikonfigurasi (`table-prefix: auth_`) agar admin bisa menghindari bentrok nama tabel jika berbagi database dengan plugin lain.

## 8. Alur Login (Flow Singkat — Revisi Setelah Verifikasi Kompatibilitas LuckPerms)

> **Perubahan penting dari draf awal:** flow di bawah **tidak** memakai teknik "blokir join lewat Dialog di configuration-phase" (`AsyncPlayerConnectionConfigureEvent`), karena teknik itu **konflik langsung dengan LuckPerms** (lihat 12.10). Sebagai gantinya, dipakai pola standar plugin auth (AuthMe-style): pemain **diizinkan join dulu**, langsung di-freeze total, baru ditampilkan Dialog/Form.

1. Pemain connect → `AsyncPlayerPreLoginEvent` (di sinilah, jika PacketEvents dipasang, proses deteksi premium via handshake terjadi — lihat 5.1).
2. Cek apakah pemain Floodgate → jika ya, tandai auto-authenticated, lanjut ke langkah 7.
3. Cek status premium (hasil dari langkah 1, atau fallback cache/Mojang API untuk mode Trust-on-First-Use).
4. Pemain diizinkan **join penuh ke world** (bukan ditahan di configuration-phase) agar tidak bentrok dengan plugin lain yang mendengarkan `PlayerLoginEvent` (LuckPerms termasuk salah satunya).
5. Begitu masuk (`PlayerJoinEvent`), **langsung freeze total**: kunci gerak/chat/interaksi/damage/drop-item, lalu kirim Dialog (Java) atau Form (Bedrock) untuk login/register.
6. Jika premium terverifikasi kriptografis & password cadangan tidak aktif → auto-login instan tanpa menampilkan dialog sama sekali.
7. Jika cracked/offline, password cadangan aktif, atau Bedrock dengan mode wajib-password → freeze berlanjut sampai dialog/form diisi benar atau timeout habis (lalu kick).
8. Setelah sukses → un-freeze, trigger event plugin sendiri, baru **opsional** panggil LuckPerms API untuk set grup (lihat 12.11 soal timing loadUser async), catat log.

## 9. Metrik Keberhasilan

- 0 insiden korupsi/kehilangan data LuckPerms setelah instalasi (target mutlak).
- Waktu deteksi premium < 1 detik (dengan cache) di 95% kasus.
- Tingkat false-positive deteksi premium/cracked mendekati 0%.
- Pemain Bedrock tidak pernah diminta login manual (kecuali diaktifkan admin).

## 10. Risiko & Mitigasi

| Risiko | Mitigasi |
|---|---|
| Mojang API down/rate-limited | Cache lokal + fallback ke status terakhir diketahui |
| Konflik nama tabel dengan plugin lain | Prefix konfigurabel + auto-check saat startup |
| Pemain premium dipalsukan di mode offline | Verifikasi via handshake/plugin-level check, bukan hanya nama |
| Versi klien lama tidak support Dialog API | Fallback UI otomatis |
| LuckPerms update breaking API | Soft-dependency + versi API check saat startup |

## 11. Roadmap Pengembangan (Usulan)

1. **Fase 1** — Core auth (register/login, database terpisah, password hashing).
2. **Fase 2** — Premium auto-detection + integrasi LuckPerms read-only.
3. **Fase 3** — Floodgate/Geyser support + account linking.
4. **Fase 4** — Dialog UI (Java) + Form UI (Bedrock).
5. **Fase 5** — Keamanan lanjutan (2FA, anti-bot, audit log).
6. **Fase 6** — API developer, PlaceholderAPI, migration tool, dashboard opsional.

---


---

## 12. Hasil Riset Teknis (Dependency, API, Versi Konkret)

Bagian ini adalah hasil pengecekan langsung ke sumber resmi (situs, javadoc, repo Maven) per 31 Agustus 2026, supaya PRD ini tidak berisi asumsi versi yang basi.

### 12.1 Paper 26.2
- Artifact API: `io.papermc.paper:paper-api:26.2.build.<terbaru>-stable` (contoh saat riset: build 119). Untuk selalu ambil build stabil terbaru, gunakan Paper Downloads API (`fill.papermc.io/v3/projects/paper/versions/26.2/builds`, filter `channel == STABLE`).
- Compile-time butuh JDK 25 kalau mau build Paper sendiri; untuk **membuat plugin** cukup target Java 21 (baseline umum ekosistem Paper saat ini) agar tetap kompatibel ke belakang, kecuali memang ingin memanfaatkan fitur Java 25 murni.
- **Breaking change penting:** Adventure 5 di 26.2 menghapus API lama yang dulunya deprecated — `BookMeta` tidak lagi mewarisi `Book` milik Adventure (pakai method `pages()` miliknya sendiri), dan `ClickEvent`/`HoverEvent` versi lama sudah dibuang. Ini relevan kalau plugin menampilkan buku panduan/tutorial in-game atau memakai hover/click text di chat.
- World storage format berubah sejak 26.1 (struktur folder `data/`, `dimensions/`) — tidak berdampak langsung ke plugin auth, tapi perlu dicatat kalau plugin menyentuh file dunia (tidak relevan untuk auth, jadi aman).

### 12.2 Dialog API (Java Edition UI)
- Package: `io.papermc.paper.dialog.Dialog`, dibuat lewat `Dialog.create(Consumer<DialogBuilder>)`.
- Tipe input yang tersedia di `io.papermc.paper.registry.data.dialog.input`: `TextDialogInput` (untuk field password), `BooleanDialogInput`, `NumberRangeDialogInput`, `SingleOptionDialogInput` — ini artinya form register/login **bisa dibuat 100% native** (input password sebagai `TextDialogInput`, tombol aksi sebagai `ActionButton`).
- Referensi resmi & contoh kode: `docs.papermc.io/paper/dev/dialogs/` (menunjukkan pola `RegistryAccess` + `CompletableFuture` untuk menunggu respons pemain sebelum mengizinkan join — pola ini persis yang dibutuhkan untuk memblokir pemain sebelum login/register selesai).
- Catatan: sebagian kelas di package `io.papermc.paper.registry.data.dialog.input` masih ditandai `@Experimental`, jadi perlu strategi fallback (chat/Anvil GUI) untuk jaga-jaga jika ada perubahan API di update Paper berikutnya.

### 12.3 LuckPerms API
- Dependency: `net.luckperms:api:5.5` (versi terbaru saat riset; sebelumnya 5.1–5.4), scope `provided`, package `net.luckperms.api`.
- Cara ambil instance: via Bukkit `ServicesManager` (`RegisteredServiceProvider<LuckPerms>`) — **bukan** connect ke database LuckPerms secara langsung.
- Method kunci yang dipakai untuk integrasi "assign grup setelah verifikasi premium": `User.setPrimaryGroup(String)` dan `User.getPrimaryGroup()` (interface `net.luckperms.api.model.user.User`), lalu commit lewat `UserManager.saveUser(user)`.
- Ini menegaskan desain di PRD: plugin auth **tidak pernah** query tabel LuckPerms secara manual — semua interaksi lewat API resmi, sehingga tidak mungkin merusak data LuckPerms.

### 12.4 Floodgate API (deteksi & link Bedrock)
- Dependency: `org.geysermc.floodgate:api:2.2.5-SNAPSHOT` (repo snapshot: `repo.opencollab.dev/maven-snapshots`), scope `provided`.
- Method inti: `FloodgateApi.getInstance()`, lalu `isFloodgatePlayer(UUID)` — **bisa dipanggil bahkan di pre-login event**, jadi keputusan "skip auth untuk Bedrock" bisa diambil sangat awal di alur koneksi.
- `FloodgateApi#getPlayerLink()` menyediakan `PlayerLink` untuk fitur account-linking (Bedrock ⇄ Java) — inilah dasar fitur "Account Linking" di PRD bagian 5.2.
- Perhatian: banyak method lama seperti `sendForm(UUID, FormBuilder)` di `FloodgateApi`/`FloodgatePlayer` sudah **deprecated sejak Cumulus 1.1** dan akan dihapus di Cumulus 2.0 — implementasi form Bedrock harus pakai kelas form baru (lihat 12.5), bukan API lama ini.

### 12.5 Cumulus (Form API Bedrock)
- Cumulus adalah library form Bedrock resmi, diakses lewat Floodgate API atau Geyser API (`GeyserApi#sendForm(UUID, FormBuilder)`).
- Tiga tipe form: `ModalForm` (2 tombol, paling simpel), `SimpleForm` (banyak tombol + gambar), `CustomForm` (paling fleksibel — cocok untuk form register: field password + confirm password + checkbox).
- Pola pemakaian: `SimpleForm.builder().title("...").content("...").button("...").build()` lalu dikirim via `sendForm`. Untuk PRD ini, **CustomForm** yang paling relevan karena mendukung banyak field input sekaligus (mirip form register).

### 12.6 Password Hashing (Java)
- **Opsi A — Argon2 native:** `de.mkammerer:argon2-jvm-nolibs:2.11` (atau `argon2-jvm` versi dengan binary bundled). Catatan risiko: karena membawa library native (.so/.dll per OS), proses **shading ke dalam plugin jar** butuh perhatian ekstra (merge resource, bukan relocate biasa) dan wajib testing di tiap OS target server (Linux/Windows).
- **Opsi B — Argon2 pure-Java (direkomendasikan untuk plugin):** `org.springframework.security:spring-security-crypto` + `org.bouncycastle:bcprov-jdk15on` → `Argon2PasswordEncoder`. Tidak butuh native library, jadi jauh lebih aman untuk lingkungan plugin server yang berpindah-pindah OS/host.
- **Opsi C — BCrypt pure-Java (fallback/migrasi):** `at.favre.lib:bcrypt` atau `org.mindrot:jbcrypt`, dipakai untuk kompatibilitas saat migrasi dari plugin auth lama yang sudah pakai BCrypt (AuthMe dkk rata-rata pakai BCrypt/SHA turunan lama).
- **Rekomendasi akhir PRD:** pakai **Opsi B (Argon2 pure-Java via BouncyCastle)** sebagai default agar tidak ada masalah kompatibilitas native library lintas OS, dengan **Opsi C** disediakan khusus sebagai hash-verifier saat proses migrasi data lama.

### 12.7 Ringkasan Dependency Maven (Draft)

```xml
<dependencies>
  <!-- Paper API -->
  <dependency>
    <groupId>io.papermc.paper</groupId>
    <artifactId>paper-api</artifactId>
    <version>26.2.build-latest</version>
    <scope>provided</scope>
  </dependency>

  <!-- LuckPerms (soft-dependency, read-only integration) -->
  <dependency>
    <groupId>net.luckperms</groupId>
    <artifactId>api</artifactId>
    <version>5.5</version>
    <scope>provided</scope>
  </dependency>

  <!-- Floodgate (Bedrock detection & linking) -->
  <dependency>
    <groupId>org.geysermc.floodgate</groupId>
    <artifactId>api</artifactId>
    <version>2.2.5-SNAPSHOT</version>
    <scope>provided</scope>
  </dependency>

  <!-- PacketEvents (WAJIB untuk deteksi premium kriptografis di online-mode:false) -->
  <dependency>
    <groupId>com.github.retrooper</groupId>
    <artifactId>packetevents-spigot</artifactId>
    <version>2.12.0</version>
    <scope>provided</scope>
  </dependency>

  <!-- Password hashing: Argon2 pure-Java -->
  <dependency>
    <groupId>org.springframework.security</groupId>
    <artifactId>spring-security-crypto</artifactId>
    <version>6.x</version>
  </dependency>
  <dependency>
    <groupId>org.bouncycastle</groupId>
    <artifactId>bcprov-jdk18on</artifactId>
    <version>1.78.x</version>
  </dependency>

  <!-- Database pooling -->
  <dependency>
    <groupId>com.zaxxer</groupId>
    <artifactId>HikariCP</artifactId>
    <version>6.x</version>
  </dependency>
</dependencies>

<repositories>
  <repository>
    <id>opencollab-snapshot-repo</id>
    <url>https://repo.opencollab.dev/maven-snapshots/</url>
  </repository>
  <repository>
    <id>codemc-releases</id>
    <url>https://repo.codemc.io/repository/maven-releases/</url>
  </repository>
</repositories>
```

> Nomor versi persis (`26.2.build-latest`, versi minor Spring/BouncyCastle/HikariCP) perlu dicek ulang saat mulai coding karena rilis baru bisa muncul kapan saja — draft ini memakai versi terkini yang terverifikasi saat riset (31 Agustus 2026).

### 12.9 Mekanisme Konkret Deteksi Premium di `online-mode: false` (klarifikasi wajib, sebelumnya ambigu)

Draf PRD versi awal menulis "verifikasi via handshake/plugin-level check" — ini **terlalu kabur** dan bisa disalahartikan sebagai sesuatu yang otomatis tersedia dari API Paper. Faktanya:

- Saat `online-mode: false`, protokol Minecraft **melewati seluruh tahap enkripsi/verifikasi Mojang**. Server tidak menerima info kriptografis apa pun untuk membuktikan client itu premium asli atau bukan.
- Teknik nyata yang dipakai plugin sejenis (dikonfirmasi dari dokumentasi resmi **FastLogin**, plugin premium-detection paling banyak dipakai): plugin menyisipkan diri di jalur packet login menggunakan **PacketEvents** (modern, direkomendasikan — dipakai juga oleh AuthMe versi terbaru yang bermigrasi dari ProtocolLib) atau **ProtocolLib** (opsi lama, masih didukung tapi lebih rawan error di update Minecraft besar seperti terlihat di banyak laporan bug lintas versi). Plugin memalsukan `ENCRYPTION_REQUEST` seolah server online-mode, lalu memverifikasi respons client ke Mojang `sessionserver`.
- **Konsekuensi desain:** fitur "auto-detect premium" versi penuh (kriptografis) **mewajibkan PacketEvents sebagai dependency**, bukan fitur yang bisa dibuat murni dari Paper API standar. Ini sudah dicerminkan di bagian 5.1 & tabel dependency 12.7.
- Alternatif "Trust-on-First-Use" (tanpa packet interception) tetap disediakan sebagai mode yang lebih ringan tapi harus didokumentasikan ke pemilik server bahwa mode ini **tidak 100% anti-pemalsuan username**.

### 12.10 Konflik Nyata: LuckPerms & Event Login Lama (Paper) — Ditemukan Saat Riset Ulang

Ini temuan paling penting terkait syarat "tidak boleh conflict" dari awal permintaan:

- Paper memberi peringatan resmi di log server: **`[HorriblePlayerLoginEventHack] You have plugins listening to the PlayerLoginEvent, this will cause re-configuration APIs to be unavailable`** — dan dalam laporan bug nyata di GitHub PaperMC/Paper, plugin yang disebut ada di daftar itu **termasuk LuckPerms sendiri**, bersama DiscordSRV dan ProtocolLib.
- Artinya: **LuckPerms sudah lebih dulu memakai event lama (`PlayerLoginEvent`)**, yang membuat API baru Paper untuk "configuration phase" (termasuk pola blocking-dialog-sebelum-join yang dicontohkan di dokumentasi Dialog API resmi Paper) **tidak bisa diandalkan** di server yang juga menjalankan LuckPerms.
- **Dampak ke PRD:** desain awal di bagian 8 (memblokir pemain di configuration-phase pakai Dialog sebelum masuk world) berisiko tidak berjalan konsisten di server dengan LuckPerms terpasang — ini justru bentuk "conflict" tersembunyi yang harus dihindari sesuai permintaan awal. **Sudah diperbaiki**: alur di bagian 8 direvisi total memakai pola yang sudah terbukti aman dan lazim dipakai plugin auth populer (AuthMe dkk) — izinkan join dulu, langsung freeze total di `PlayerJoinEvent`, baru tampilkan Dialog/Form. Pola ini tidak bersinggungan dengan `PlayerLoginEvent` sama sekali sehingga aman berdampingan dengan LuckPerms.

### 12.11 Detail Teknis Tambahan: Timing LuckPerms User Loading

- `User` di LuckPerms API **tidak selalu langsung tersedia di memori** — untuk pemain yang baru saja join, praktik resminya adalah memanggil `LuckPerms#getUserManager().loadUser(uuid)` yang mengembalikan `CompletableFuture<User>`, baru setelah itu aman memanggil `getPrimaryGroup()`/`setPrimaryGroup()`.
- Konsekuensi desain: pemanggilan "assign grup setelah verifikasi sukses" di bagian 5.5 & 8 **harus dibungkus dalam `CompletableFuture` async**, bukan dipanggil langsung secara sinkron saat event — kalau tidak, berisiko `NullPointerException` atau data user yang belum ter-cache dengan benar. Ini detail implementasi yang sebelumnya tidak disebutkan eksplisit di draf awal (sumber potensi bug kalau langsung dikodekan tanpa pengecekan ini).

### 12.12 Dampak Riset terhadap Desain PRD (Diperbarui)

1. Deteksi Bedrock via Floodgate **bisa dilakukan sebelum event login penuh terjadi**, sehingga arsitektur "skip auth untuk Bedrock" di bagian 5.2 & 8 valid secara teknis dan tidak perlu workaround tambahan.
2. Dialog API Paper mendukung input teks native (`TextDialogInput`), jadi target di 5.3 (form password native) **bisa dicapai dengan API resmi** — tapi dipakai **setelah** pemain join & freeze (bukan sebagai gerbang configuration-phase), sesuai revisi 12.10.
3. Integrasi LuckPerms terbukti hanya butuh API tingkat tinggi (`setPrimaryGroup` via `loadUser` async), memperkuat jaminan "zero-conflict data" di bagian 5.5 — tapi ditemukan juga **konflik di level event lifecycle** (12.10) yang harus dihindari lewat perubahan arsitektur, bukan hanya soal database.
4. Pemilihan Argon2 pure-Java (bukan versi native) mengurangi risiko kegagalan deployment lintas OS.
5. Form Bedrock harus pakai Cumulus versi baru (`SimpleForm`/`CustomForm`), bukan method `sendForm` lama yang deprecated.
6. **Deteksi premium kriptografis butuh PacketEvents sebagai hard-dependency** — ini fakta teknis yang sebelumnya disamarkan dengan frasa ambigu "verifikasi via handshake". Sekarang eksplisit di 5.1, 8, dan tabel dependency.

---

## 13. Antisipasi Serangan & Skenario Abuse (DDoS, Brute-force, Bot, Multi-Device)

Bagian ini menjawab langsung kebutuhan proteksi tambahan, dengan batasan yang jujur: sebagian ancaman **bisa** ditangani penuh oleh plugin, sebagian **hanya bisa dikurangi**, dan sebagian **di luar kemampuan plugin apa pun** (butuh infrastruktur).

### 13.1 DDoS (Distributed Denial of Service) — Batasan Jujur

- **Yang TIDAK BISA ditangani plugin:** serangan volumetrik/jaringan murni (SYN flood, UDP amplification, bandwidth saturation). Plugin Bukkit/Paper berjalan di atas JVM dan hanya "melihat" koneksi **setelah** lolos handshake TCP — kalau serangannya di level jaringan, plugin tidak akan pernah sempat memprosesnya. Ini butuh: hosting dengan proteksi DDoS bawaan, proxy/anti-DDoS (misalnya TCPShield, Cloudflare Spectrum), atau firewall/iptables di level server.
- **Yang BISA dibantu plugin/konfigurasi Paper:** serangan Layer 7 seperti *join-flood* (ribuan koneksi login palsu) dan *packet-spam* setelah terkoneksi. Untuk ini:
  - Aktifkan `packet-limiter` bawaan Paper (`paper-global.yml`) untuk membatasi jumlah packet per detik per koneksi.
  - Set `connection-throttle` di `spigot.yml` untuk membatasi kecepatan reconnect per IP — **catatan penting**: kalau server berada di belakang proxy (Velocity/BungeeCord), nilai ini **wajib di-set `-1`** (dimatikan), karena kalau tidak, semua pemain akan terlihat datang dari satu IP proxy dan pemain asli ikut terblokir.
  - Plugin ini menyediakan **rate-limit tambahan di level aplikasi** (lihat 13.2) sebagai lapisan kedua setelah konfigurasi Paper.
- **Rekomendasi desain:** dokumentasi plugin harus secara eksplisit memberi tahu admin bahwa fitur anti-bot plugin ini adalah **lapisan tambahan (defense in depth)**, bukan pengganti proteksi DDoS di level hosting/proxy.

### 13.2 Brute-Force Protection (Detail Konkret)

- Batas percobaan login: default **5 kali gagal** per akun per IP dalam jendela waktu tertentu (configurable), setelah itu:
  - Percobaan ke-1 s.d. ke-3 gagal → delay progresif (mis. 1 detik → 3 detik → 8 detik) sebelum server memproses percobaan berikutnya (memperlambat automated brute-force tanpa mengganggu pemain asli yang salah ketik sesekali).
  - Percobaan ke-4/5 gagal → **lockout sementara** (default 5–15 menit, configurable) untuk kombinasi akun+IP tersebut.
  - Semua percobaan gagal dicatat di `auth_login_logs` dengan IP, waktu, dan hasil, untuk audit.
- Setelah lockout terpicu **berulang kali dalam periode singkat** (misal 3x lockout dalam 1 jam untuk akun yang sama) → tandai akun sebagai "under attack", kirim notifikasi ke admin (console log tebal + opsional webhook Discord), dan opsional paksa 2FA/reset password di login berikutnya.
- Verifikasi tambahan opsional: setelah lockout pertama terjadi, tampilkan **tantangan sederhana** (mis. dialog konfirmasi angka acak) sebelum mengizinkan percobaan login berikutnya — bukan CAPTCHA gambar kompleks (tidak praktis dalam Dialog/Form Minecraft), tapi cukup untuk menyulitkan bot polos.

### 13.3 Bot / Fake-Connection Attack (Join-Spam)

- **Deteksi otomatis lonjakan koneksi**: plugin menghitung jumlah percobaan join baru dalam jendela singkat (misal >20 koneksi baru dalam 10 detik dari IP yang bervariasi). Kalau ambang ini terlampaui, plugin otomatis masuk **"AntiBot Mode"** sementara:
  - Semua akun baru (belum pernah terdaftar) wajib melewati tantangan tambahan sebelum bisa register (mis. delay singkat + konfirmasi dialog, bukan langsung diizinkan mengisi form register).
  - Nama pemain yang mencurigakan (pola karakter acak, panjang tidak wajar) langsung ditolak lebih awal.
  - Mode ini otomatis nonaktif lagi setelah laju koneksi kembali normal selama periode tertentu.
- **Batasan jujur:** karena plugin ini bekerja di level Bukkit API (bukan langsung di Netty/level packet paling awal), untuk server dengan **skala serangan bot besar**, kombinasikan dengan plugin anti-bot khusus (mis. EpicGuard) yang bekerja lebih dekat ke level koneksi mentah — plugin auth ini dirancang untuk **berdampingan (soft-dependency), bukan menggantikan** plugin semacam itu.
- Limit akun baru per IP (sudah ada di 5.4) juga berfungsi sebagai mitigasi bot yang mencoba membuat banyak akun sekaligus dari IP/rentang IP yang sama.

### 13.4 Satu Akun Login di 2+ Device Berbeda (Concurrent Session)

Ini poin yang sebelumnya belum dijelaskan eksplisit di PRD — sekarang dirinci karena justru berkaitan langsung dengan inti fungsi plugin (mencegah pencurian identitas akun premium/cracked):

- **Catatan penting hasil riset:** secara bawaan, Minecraft/Bukkit **sudah otomatis menolak** dua koneksi dengan username yang identik persis (client kedua akan meng-kick client pertama dengan pesan "logged in from another location"). **Tapi perilaku bawaan ini tidak cukup diandalkan** untuk sistem campuran premium/cracked/Bedrock-link seperti di PRD ini, karena:
  - Bisa ada perbedaan casing username, atau username Bedrock dengan prefix (`.namaBedrock`) yang membuat pengecekan by-string jadi tidak konsisten.
  - Ditemukan laporan bug nyata di plugin auth populer bahwa fitur sejenis ("ForceSingleSession") pernah gagal berfungsi karena kesalahan timing pengecekan terhadap event yang salah.
  - Karena itu, plugin ini **tidak mengandalkan perilaku vanilla di atas**, melainkan membangun mekanisme sesi sendiri berbasis `auth_sessions` (per UUID kanonik, bukan per string username).
- **Kebijakan default (configurable):** `single-session-policy: kick-old` — begitu ada login baru yang berhasil untuk UUID yang sama, sesi lama otomatis di-kick dengan pesan jelas ("Akun Anda baru saja login dari device/IP lain"), dan device/IP baru itu yang aktif. Opsi lain yang bisa dipilih admin:
  - `deny-new`: login baru ditolak selama sesi lama masih aktif (cocok untuk server yang ingin benar-benar strict).
  - `allow-multi`: izinkan login bersamaan (tidak direkomendasikan untuk survival serius, tapi berguna untuk server kreatif/testing).
- **Deteksi anomali tambahan:** kalau sesi baru muncul dari IP/negara yang sangat berbeda dari histori login sebelumnya (data dari `auth_login_logs`) dan berjarak sangat dekat waktunya dengan sesi sebelumnya yang masih aktif (indikasi kuat password bocor, bukan sekadar pindah device wajar) → paksa verifikasi ulang (password + 2FA jika aktif) alih-alih auto-login dari token "remember me", meskipun token tersebut secara teknis masih valid.
- Semua kejadian "kick sesi lama karena login dobel" dicatat di log dan bisa dilihat pemain sendiri lewat `/sessions`, supaya pemain sadar kalau akunnya mungkin dipakai orang lain.

### 13.5 Skenario Disconnect Mendadak + Login dari Device/IP Lain (Klarifikasi Keamanan "Cache")

Ini skenario spesifik yang perlu ditegaskan karena berpotensi jadi celah kalau salah desain: **pemain sedang main normal (statusnya sudah lolos login), koneksinya putus mendadak (bukan logout), lalu ada pihak lain dari IP/device berbeda mencoba masuk ke akun yang sama.**

- **Fakta teknis (dikonfirmasi dari perilaku nyata server Minecraft):** saat koneksi putus mendadak (crash/network drop, bukan quit bersih), server **tidak langsung sadar** — ada jeda "sesi hantu" (umumnya puluhan detik, tergantung timeout jaringan) di mana server masih menganggap pemain itu online. Kalau ada koneksi baru dengan identitas akun yang sama masuk selama jeda ini, **perilaku bawaan Minecraft adalah meng-kick sesi hantu tersebut** (pesan `"You logged in from another location"`) dan **memproses koneksi baru sebagai join yang benar-benar baru** — bukan melanjutkan sesi lama.
- **Aturan wajib desain (untuk memastikan "cache" ini aman):**
  1. **Status "sudah login/authenticated" TIDAK BOLEH disimpan sebagai flag yang dipercaya lintas-koneksi hanya berdasarkan UUID.** Setiap `PlayerJoinEvent` baru — siapa pun yang memicunya — **wajib dianggap belum terautentikasi secara default**, lalu dicek ulang dari nol (apakah ini reconnect sah dengan sesi yang masih valid & IP cocok, atau harus login penuh).
  2. **Pembersihan status sesi lama harus terjadi sinkron di titik paling awal**, tidak peduli sebab keluarnya (`PlayerQuitEvent` normal, `PlayerKickEvent`, atau di-kick otomatis karena duplikat login) — bukan menunggu proses cleanup yang bisa telat.
  3. **Auto-login via "remember me"/sesi tersimpan wajib dicocokkan IP (dan idealnya device fingerprint) milik koneksi yang baru masuk**, bukan sekadar UUID. Karena skenario di pertanyaan ini penyerang datang dari **IP dan device berbeda**, pencocokan ini otomatis gagal — sehingga sistem **wajib jatuh kembali ke alur login penuh (password + 2FA jika aktif)**, sama seperti pemain baru yang belum pernah login sama sekali. Auto-login tidak boleh "mewarisi" status dari sesi lama yang sempat aktif di device asli.
  4. Bahkan untuk kasus "grace period reconnect" (misalnya pemain asli ingin diberi keringanan login otomatis dalam beberapa detik setelah crash, supaya tidak perlu ketik password lagi kalau memang dia yang reconnect) — keringanan ini **tetap wajib disyaratkan IP yang sama** dengan sesi yang terputus. Kalau IP berbeda, keringanan ini tidak berlaku dan pemain (atau penyerang) tetap harus login penuh.
- **Kesimpulan jawaban:** dengan keempat aturan di atas diterapkan, skenario di pertanyaan ini **aman** — pihak lain dari IP/device berbeda akan tetap dipaksa memasukkan password asli (dan 2FA kalau aktif), sama sekali tidak bisa "menumpang" status login dari sesi yang baru saja terputus. **Satu-satunya cara skenario ini jadi berbahaya** adalah kalau (a) plugin diimplementasikan dengan cache status login yang naif seperti disebut di poin 1, atau (b) penyerang memang sudah tahu password aslinya (itu bukan lagi masalah "cache", tapi masalah kebocoran kredensial — mitigasinya adalah 2FA & deteksi anomali IP di bagian 13.4, bukan desain sesi itu sendiri).

---

*Dokumen ini adalah kerangka kebutuhan (PRD) yang sudah divalidasi dengan riset API/dependency terkini. Tahap berikutnya: breakdown teknis per fase menjadi task list/issue tracker, lalu mulai setup project (Gradle/Maven + repository di atas) sebelum coding fitur inti.*
