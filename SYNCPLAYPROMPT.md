Kita masuk ke **Tahap 2: Implementasi Sync Play ("Listen Together")** untuk `ytm-rs-mobile`.
Target utama: 2 HP (atau lebih) yang berbeda jaringan bisa mendengarkan lagu bersama secara **real-time, dua arah (bidirectional), dengan akurasi sinkronisasi < 1 detik** (ganti lagu, play/pause, seek maju/mundur 10 detik atau geser seekbar di HP A langsung tersinkron ke HP B, begitu pula sebaliknya), sepenuhnya selaras dengan arsitektur codebase ini, `prd.md`, dan `privacy.md`.

---

### FASE 0: WAJIB BACA DOKUMEN & AUDIT TOTAL CODEBASE (STOP & ANALISIS SEBELUM CODING!)

**ATURAN KERAS:** **JANGAN mengedit, membuat, atau menghapus file apa pun sebelum menyelesaikan seluruh langkah audit di Fase 0 ini.**

1. **Baca Dokumen Spesifikasi & Privasi Sampai Tuntas:**
   - Cari dan baca secara lengkap (jangan di-skip/ringkas sebagian) file **`prd.md`** (cek variasi nama/lokasi seperti `PRD.md`, `docs/prd.md`, dll.) dan **`privacy.md`** (cek juga `PRIVACY.md`, `docs/privacy.md`, dll.).
   - Ekstrak **semua requirement spesifik terkait Sync Play / Listen Together** dari `prd.md` (arsitektur, UX flow, batasan, protokol, perilaku host/guest, dll.).
   - Ekstrak **semua aturan privasi** dari `privacy.md` yang berdampak pada fitur jaringan/Sync Play (misalnya: transparansi koneksi ke relay/server, data apa yang boleh/tidak boleh dikirim, anonimitas/nama perangkat, penyimpanan lokal, tanpa tracking/telemetry, hak user memilih server sendiri).

2. **Telusuri SELURUH File di `crates/ytm-core` Tanpa Terkecuali:**
   - List seluruh struktur direktori dan file di dalam **`crates/ytm-core/`** (semua file `.rs` dan `Cargo.toml`).
   - Baca **SEMUA file di dalam `crates/ytm-core/` satu per satu** agar kamu memahami 100% tipe data, client InnerTube, struktur track/queue, async runtime (`tokio`), error handling, networking (`reqwest`/WebSocket), serta mengecek apakah modul Sync Play / Listen Together / Jam sudah ada (sebagian atau penuh) di dalamnya.
   - Cek juga seluruh file di:
     - **`crates/ytm-ffi/`** (pola ekspos UniFFI saat ini, `CallbackInterface`, runtime Tokio bridge, error mapping).
     - **Crate desktop / binary utama & folder `server/`** (jika ada di repo ini) untuk melihat implementasi protokol Listen Together / Jam bawaan `ytm-rs` (format JSON message, URL relay default, mekanisme room code, izin host/guest, clock sync) supaya tidak ada detail protokol yang terlewat dan bisa kompatibel cross-platform jika memang tersedia di repo.

3. **Audit Layer Android Terkait:**
   - Periksa `PlaybackService.kt`, `PlayerViewModel.kt`, `YtmApp.kt`, `NowPlayingScreen.kt`, `MiniPlayerBar.kt`, `HomeScreen.kt`, `SettingsScreen.kt`, `AndroidManifest.xml`, dan `android/app/build.gradle.kts` untuk memahami alur ExoPlayer, offline download lookup, dan state management saat ini.

4. **Output Ringkasan Audit Sebelum Eksekusi:**
   - Tuliskan ringkasan singkat hasil temuanmu:
     - (a) Poin penting Sync Play dari `prd.md`,
     - (b) Batasan wajib dari `privacy.md`,
     - (c) Inventaris file & temuan di `crates/ytm-core` (+ status apakah protokol Listen Together bawaan sudah ada),
     - (d) Rencana desain final (Rust + UniFFI + Android) yang mengawinkan semuanya tanpa konflik.
   - Setelah rencana matang, langsung lanjutkan ke Fase 1–5.

---

### FASE 1: IMPLEMENTASI RUST (`crates/ytm-core` & `crates/ytm-ffi`)

- **Utamakan Protokol & Modul Bawaan Repo + `prd.md`:**
  - Jika protokol Listen Together / Jam sudah ada di repo (di `ytm-core`, crate desktop, atau `server/`), **gunakan protokol tersebut** secara utuh agar 100% kompatibel (termasuk cross-platform dengan desktop bila relevan). Jika kode klien Jam masih menempel di crate desktop, ekstrak bagian UI-agnostic-nya ke `crates/ytm-core` tanpa merusak build desktop.
  - Jika belum ada di repo, implementasikan sesuai spesifikasi yang tertulis di `prd.md` secara bersih di `crates/ytm-core` (tetap mendukung custom relay/server URL dan mematuhi `privacy.md`).
- **Ekspos API Lengkap di `crates/ytm-ffi` via UniFFI:**
  - Fungsi manajemen sesi: `create_room` / `start_jam`, `join_room` / `join_jam`, `leave_room` / `leave_jam`, konfigurasi izin guest (`allow_guest_control`, `allow_guest_queue`), dan `custom_server_url: Option<String>`.
  - Fungsi kirim aksi sinkronisasi dua arah: `send_track_change`, `send_play_pause`, `send_seek`, `send_queue_update`, `request_resync` / `ping` (sesuaikan penamaan dan payload persis dengan protokol hasil audit).
  - Mekanisme event real-time ke Android (gunakan UniFFI `CallbackInterface` atau channel listener yang thread-safe) yang meneruskan:
    - Status koneksi (`Connecting`, `Connected`, `Reconnecting`, `Disconnected`, `Error`),
    - Metadata room (kode room, daftar peserta, role Host/Guest, status izin),
    - Event playback remote (track info, `isPlaying`, `positionMs`, timestamp UTC server/sender, `senderId`, sequence/version),
    - Estimasi latency/RTT & clock offset (ms).
- Pastikan tidak ada panic di boundary FFI (semua error dimapping rapi ke `FfiError`) dan pastikan task WebSocket/network berhenti bersih (graceful shutdown) saat `leave` dipanggil.

---

### FASE 2: ENGINE SINKRONISASI < 1 DETIK DI ANDROID (`SyncPlayManager` & `PlaybackService`)

Implementasikan `SyncPlayManager` yang terintegrasi erat dengan `PlaybackService` (Foreground Service) dan `PlayerViewModel`:

1. **Sinkronisasi Dua Arah (Bidirectional Control):**
   - Baik HP A maupun HP B (selama izin kontrol aktif; set default **Allow guest playback control = ON** & **Allow guest queue = ON** saat membuat room, dengan toggle yang bisa diubah Host) dapat melakukan:
     - **Ganti lagu** (dari Search, Home, Library, Next, Previous),
     - **Play / Pause**,
     - **Seek** (geser seekbar, maju +10 detik, mundur -10 detik).
   - Setiap aksi lokal dari user segera di-broadcast ke peer.

2. **Akurasi Sinkronisasi < 1 Detik (Target Praktis ±100–300ms):**
   - **RTT & Clock Offset Compensation:** Hitung selisih jam lokal terhadap host/server saat join dan secara periodik menggunakan ping/pong RTT. Hitung posisi target dengan rumus:
     `elapsedMs = (nowLocalUtcMs + clockOffsetMs) - eventSentAtUtcMs`
     `targetPositionMs = if (event.isPlaying) event.positionMs + elapsedMs else event.positionMs`
   - **Kompensasi Waktu Buffering / Stream Resolution (Sangat Penting!):**
     - Saat HP B menerima perintah ganti lagu dari HP A, HP B butuh waktu 1–2 detik untuk me-resolve stream URL (atau memuat file offline lokal—**tetap cek Offline Download lokal dulu sebelum hit internet!**).
     - Simpan `pendingSyncState`. Tepat ketika ExoPlayer HP B masuk `Player.STATE_READY`, **hitung ulang `targetPositionMs` menggunakan waktu real-time saat itu juga**, langsung `seekTo(targetPositionMs)`, lalu sesuaikan `playWhenReady`. Hasilnya audio HP B langsung menyambung sejajar dengan HP A tanpa telat!
   - **Hybrid Drift Correction (Periodic Sync / Heartbeat):**
     - `|driftMs| <= 150ms`: biarkan normal (`playbackSpeed = 1.0f`).
     - `150ms < |driftMs| <= 650ms`: jangan hard seek agar suara tidak patah-patah; lakukan koreksi halus sementara via `exoPlayer.setPlaybackSpeed(if (driftMs > 0) 0.95f else 1.05f)` sampai selisih `< 100ms`, lalu kembalikan ke `1.0f`.
     - `|driftMs| > 650ms`: langsung `exoPlayer.seekTo(targetPositionMs)` dan reset `playbackSpeed = 1.0f`.

3. **Anti Infinite Echo Loop (Wajib Ketat):**
   - Abaikan event yang berasal dari `myClientId` sendiri.
   - Terapkan proteksi urutan event (`seq` / timestamp monotonic) agar paket jaringan yang datang telat tidak memundurkan state terbaru.
   - Saat menerapkan perintah dari remote ke ExoPlayer, aktifkan guard `isApplyingRemoteSync = true` (beserta jendela debounce/cooldown ~300ms untuk event seek/state change ExoPlayer) agar callback lokal ExoPlayer tidak memantulkan broadcast balik ke peer.

4. **Ketahanan Background & Jaringan:**
   - Jalankan lifecycle koneksi Sync Play di dalam Foreground `PlaybackService` agar sinkronisasi tetap hidup meskipun layar HP terkunci atau aplikasi di-minimize.
   - Tangani perpindahan jaringan (Wi-Fi ↔ 4G/5G) dengan _exponential backoff auto-reconnect_ dan otomatis _resync_ begitu tersambung kembali.
   - Saat keluar room (`Leave`), pastikan `exoPlayer.setPlaybackSpeed(1.0f)` dipulihkan dan seluruh coroutine/koneksi dibersihkan total.

---

### FASE 3: KEPATUHAN PENUH TERHADAP `privacy.md`

- Terapkan setiap ketentuan yang ditemukan di `privacy.md` ke dalam implementasi Sync Play:
  - Minimisasi data: hanya kirim metadata playback yang diperlukan (ID lagu, judul/artis/thumbnail, posisi, status play/pause, display name sementara) — **jangan pernah** mengirim play history lokal, Liked Songs, daftar download, atau identifier perangkat permanen (IMEI/Android ID). Gunakan UUID sesi acak yang di-generate ulang atau bisa di-reset.
  - Transparansi: tampilkan keterangan singkat yang jujur di UI Sync Play mengenai server relay yang digunakan (sesuai `privacy.md`) serta sediakan pengaturan **Custom Sync Server URL** di `SettingsScreen` agar user memegang kendali penuh atas server yang dipakai.

---

### FASE 4: UI / UX SYNC PLAY (AMOLED YOUTUBE MUSIC STYLE)

Sesuaikan detail UI dengan `prd.md` dan desain AMOLED aplikasi saat ini:

- **Entry Points:** Tambahkan tombol ikon **Sync Play / Listen Together** di Top Bar `HomeScreen` dan di baris tombol aksi `NowPlayingScreen`.
- **Sync Play Sheet / Screen:**
  - **Belum Terhubung:** Input Display Name (default ramah & anonim/custom, tersimpan lokal di DataStore), tombol **Create Room / Start Jam** (dengan toggle izin kontrol & antrean guest), serta input **Join Room** (kode room / link) + tombol **Join**.
  - **Saat Terhubung:**
    - Kode room berukuran besar + tombol **Copy Code** & **Share**.
    - Status koneksi real-time (_Connected_ hijau / _Reconnecting_ kuning) + indikator akurasi live (misal `Synced • ±85ms`).
    - Daftar peserta aktif (penanda Host / Guest).
    - Toggle izin khusus Host (ubah izin kontrol/queue secara live).
    - Tombol **Force Resync** dan tombol merah **Leave Room**.
- **Indikator Global:** Tampilkan pill/badge kecil aktif (misal `● Sync • KODE`) di `NowPlayingScreen` dan `MiniPlayerBar` selama sesi berlangsung.
- **SettingsScreen:** Tambahkan pengaturan **Custom Sync / Listen Together Server URL** (kosong = default relay).

---

### FASE 5: VERIFIKASI, TEST & BUILD

1. Jalankan `cargo check` (dan `cargo test` jika ada unit test di `ytm-core`) untuk memastikan `ytm-core`, `ytm-ffi`, dan crate lain di workspace tidak ada yang rusak.
2. Jalankan `./scripts/build-android.sh` (dan build `--release` untuk `arm64-v8a` bila perlu) agar `libytm_ffi.so` dan binding Kotlin `ytm_ffi.kt` 100% terbaru.
3. Jalankan `cd android && ./gradlew assembleDebug` dan pastikan **BUILD SUCCESSFUL** tanpa error.
4. Di akhir respons, berikan **Verification Checklist** yang merinci:
   - Bagaimana setiap poin `prd.md` dan `privacy.md` sudah dipenuhi,
   - File Rust dan Kotlin apa saja yang ditambah/diubah,
   - Langkah singkat untuk mengetes Sync Play di 2 HP.
