# PRD: ytm-rs Mobile (Android), versi ringan

|         |                                                                      |
| ------- | -------------------------------------------------------------------- |
| Status  | Draft untuk review. Belum ada kode yang diubah.                      |
| Branch  | `feat/android-mobile` (di atas `main` @ `8e36f98`)                   |
| Basis   | `ytm-rs` 0.4.2, edition 2024, sekitar 111k baris Rust di `src/`      |
| Lisensi | GPL-3.0-only. Aplikasi Android yang me-link `ytm-core` ikut GPL-3.0. |

---

## 1. Tujuan & non-goal

**Tujuan.** Aplikasi Android native yang ringan untuk mencari lagu YouTube Music, memutarnya di background (notifikasi, lockscreen, tombol Bluetooth), dan menampilkan lirik tersinkron. Logika YouTube (InnerTube, pemilihan stream, lirik) dipakai bersama dengan desktop lewat crate Rust headless. Desktop tidak boleh rusak.

**Non-goal (MVP).** Login Google atau Premium, download offline, Jam (Listen together), tema/preset, music video/canvas, Chromecast/AirPlay, scrobbling (Last.fm/ListenBrainz), Discord, transfer Spotify, recognize song, EQ/tempo/reverb, integrasi yt-dlp/Node.

---

## 2. Hasil inspeksi

### 2.1 `Cargo.toml`

- Satu crate binary (`ytm-rs`) yang belum berupa workspace. `[patch.crates-io]` menunjuk ke `vendor/epaint`, `vendor/souvlaki`, dan `vendor/winit`.
- Banyak dependency khusus desktop: `eframe`/`egui`/`wgpu`/`glow`, `rodio` (cpal), `symphonia`, `openh264`, `rusty-opus`, `wry`/`tao`, `tray-icon`, `global-hotkey`, `souvlaki`, `rfd`, `discord-rich-presence`, `mdns-sd`, `keyring`, `gtk`, `dbus`, `x11rb`, `windows`, dan `objc2*`.
- Dependency yang aman untuk core: `reqwest`, `tokio`, `serde`/`serde_json`, `anyhow`, `log`, `base64`, `url`, `uuid`, `roxmltree`, `unicode-normalization`, `flate2` (`zlib-rs`, pure Rust), `sha1`.
- `[profile.release]`: `lto = "fat"`, `codegen-units = 1`, `panic = "unwind"`. `unwind` justru cocok untuk UniFFI, yang menangkap panic menjadi error.
- `build.rs` meng-embed `locales/` (sekitar 3 MB, 22 bahasa), theme presets/covers, dan key Last.fm ke `OUT_DIR`.
- Di repo ada crate lain yang bukan bagian dari app: `server/`, `server/smoke/`, dan `lyrics-server/` (Cloudflare Workers, masing-masing punya `Cargo.lock` sendiri).

### 2.2 Networking & TLS

| Item                         | Kondisi sekarang                                                                                | Dampak ke Android                                                                                                                                        |
| ---------------------------- | ----------------------------------------------------------------------------------------------- | -------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `reqwest 0.12`               | `default-features = false`, `features = ["default-tls", …, "socks"]`, jadi pakai **native-tls** | native-tls di Android memakai **OpenSSL** (`openssl-sys`)                                                                                                |
| `openssl` vendored           | Hanya di `[target.'cfg(target_os = "linux")']`                                                  | `target_os` Android adalah `"android"`, bukan `"linux"`. Fitur `vendored` tidak aktif, sehingga `openssl-sys` mencari OpenSSL sistem dan **build gagal** |
| `tokio-tungstenite`          | `native-tls` (hanya untuk `jam.rs`)                                                             | Tidak masuk core                                                                                                                                         |
| `native-tls` langsung        | `chromecast.rs`                                                                                 | Tidak masuk core                                                                                                                                         |
| `rustls` / `ring` / `aws-lc` | **Tidak ada** di `Cargo.lock`                                                                   | Perlu ditambahkan untuk core di Android                                                                                                                  |

Kesimpulannya, stack saat ini **OpenSSL-only**. `ytm-core` perlu feature TLS yang bisa dipilih: `tls-native` (default, dipakai desktop agar perilakunya tidak berubah) dan `tls-rustls` (Android, provider `ring`, root certs dari `webpki-roots`).

### 2.3 Peta modul & coupling

Hitungan referensi `egui::`/`eframe::` dan `rodio::`/`symphonia::`/`cpal::` per file, ditambah blocker lain yang ditemukan.

| Area                                                                                                 | File (LOC)                                                                                    | egui  | audio          | Blocker lain                                                                                  | Verdict                                                      |
| ---------------------------------------------------------------------------------------------------- | --------------------------------------------------------------------------------------------- | ----- | -------------- | --------------------------------------------------------------------------------------------- | ------------------------------------------------------------ |
| **InnerTube `/player`** (visionOS, iOS Producer, HLS, album queue)                                   | `innertube.rs` (406)                                                                          | 0     | 0              | hanya `locale::ENGLISH`                                                                       | **Siap pindah**, hampir apa adanya                           |
| **InnerTube WEB_REMIX transport** (context, visitor data, client version)                            | `ytmapi.rs` (868)                                                                             | 0     | 0              | 7× `tr!`, `localzone`, `webmusic::Session`, `proxy`, `unix_ms/secs`                           | Pindah setelah dependensinya                                 |
| **Parsing halaman & search** (home, search, suggestions, album, playlist, artist, radio, lyrics YTM) | `ytm.rs` (5295)                                                                               | 0     | 0              | memakai tipe dari `backend.rs` (`Collection`, `ArtistPage`, `ArtistRelease*`)                 | Pindah setelah tipe itu dipisah                              |
| Data model                                                                                           | `model.rs` (249)                                                                              | **2** | 0              | `Thumb::square_uv() -> egui::Rect`                                                            | Pindahkan satu method itu, sisanya pure                      |
| Bahasa/negara konten                                                                                 | `locale.rs` (268)                                                                             | 0     | 0              | `i18n::content_language_name` (label UI)                                                      | Pisahkan label                                               |
| Sesi web (cookie, SAPISIDHASH) + player web                                                          | `webmusic.rs` (648)                                                                           | 0     | 0              | `jsc::Solver` (rquickjs), `vault`                                                             | Belah dua: `Session` ke core, player ke feature `web-player` |
| Solver JS (QuickJS)                                                                                  | `jsc.rs` (325)                                                                                | 0     | 0              | `rquickjs` (C)                                                                                | Feature `web-player`, tidak dipakai Android MVP              |
| Proxy + HTTP client global                                                                           | `proxy.rs` (655)                                                                              | 0     | 0              | 12× `tr!` (label setting), `vault`                                                            | Pindah, label ke desktop                                     |
| Penyimpanan secret                                                                                   | `vault.rs` (411)                                                                              | 0     | 0              | `keyring` hanya di `cfg(windows/linux/macos)` dan **sudah punya fallback file** untuk OS lain | Pindah, `keyring` jadi feature                               |
| **Ekstraksi stream URL** (urutan sumber, fallback, retry visitor data)                               | `backend.rs` L3211–3530 (`resolve`, `resolve_from`, `signed_in*`, `visionos_*`, `is_premium`) | 0     | 0              | tercampur di dalam `Backend` (4382 LOC) yang memegang `AudioHandle`, art, discord, downloads  | **Ekstrak** ke `ytm-core::resolver`                          |
| Buffer HTTP + decoder                                                                                | `stream.rs` (1596)                                                                            | 0     | **18**         | `rodio::Decoder`, `Mp4Trim`, `TrackDecoder`                                                   | **Tetap di desktop**. ExoPlayer punya buffer sendiri         |
| HLS (segmen, TS)                                                                                     | `hls.rs` (437)                                                                                | 0     | **11**         | decoder symphonia                                                                             | Tetap di desktop                                             |
| **Lirik** (Better Lyrics, Unison, LRCLib, NetEase, YTM; parser TTML/LRC/QRC)                         | `lyrics.rs` (2782)                                                                            | 0     | 0              | 2× `tr!`, `turnstile` (wry/tao) hanya untuk `YTM_LYRICS_DIRECT`                               | Pindah, `turnstile` ke feature `lyrics-direct`               |
| Cache lirik                                                                                          | `lyrics_cache.rs` (316)                                                                       | 0     | 0              | `flate2`                                                                                      | Pindah apa adanya                                            |
| **Antrean (queue)**                                                                                  | `ui/queue.rs` (1739) + `ui/shuffle.rs` (425)                                                  | **0** | 0              | `jam::QueueEntry`, `super::shuffle*`                                                          | Sebenarnya pure logic. Opsional dipindah di Phase 2+         |
| Orkestrasi request                                                                                   | `backend.rs` (sisanya)                                                                        | 0     | 1 + `AudioCmd` | `art`, `canvas`, `discord`, `downloads` (yang import `ui`)                                    | Tetap di desktop                                             |
| Audio engine                                                                                         | `audio.rs` (3597) + `audio/*`                                                                 | 0     | **65+**        | —                                                                                             | Tetap di desktop                                             |
| i18n                                                                                                 | `i18n.rs` (415)                                                                               | 0     | 0              | `fluent-templates`, 3 MB locales                                                              | Tetap di desktop, core dapat hook                            |

Catatan:

- **Coupling ke `egui` di modul core-candidate sangat tipis.** Satu-satunya referensi ada di `model.rs` (`square_uv`). `egui` yang berat ada di `ui/*`, `theme.rs` (76), `video.rs` (29), `images.rs` (23), dan `shader.rs` (20), yang semuanya tetap di desktop.
- **Coupling ke `rodio` terkonsentrasi** di `audio.rs`, `stream.rs`, `hls.rs`, `opus.rs`, dan `audio/tempo.rs`. Pemilihan stream URL sendiri (`innertube.rs` dan `backend::resolve*`) **tidak** menyentuh rodio. Hanya saja ia tinggal di dalam `Backend` yang juga memegang audio.
- **Coupling tersembunyi yang perlu diputus:**
  1. macro `crate::tr!` (dari `i18n.rs`),
  2. `crate::unix_ms()` / `crate::unix_secs()` (di `main.rs`),
  3. tipe halaman di `backend.rs` yang dipakai `ytm.rs`,
  4. `webmusic`, yang menarik `jsc` (rquickjs) ke dependency graph `ytmapi`,
  5. `lyrics`, yang menarik `turnstile` (wry/tao).

---

## 3. Arsitektur target

### 3.1 Layout workspace

Package desktop **tetap di root** (`src/` tidak dipindah), sehingga `cargo build` di root, skrip `linux/*.sh`, `installer/`, `flake.nix`, dan workflow `release.yml` tetap jalan.

```
ytm-rs-mobile/
├── Cargo.toml              # [package] ytm-rs (desktop) + [workspace]
├── src/                    # desktop egui app (tetap)
├── crates/
│   ├── ytm-core/           # Rust headless: InnerTube, search, resolver, lyrics
│   │   ├── Cargo.toml      # features: tls-native | tls-rustls, keyring, web-player, lyrics-direct
│   │   └── src/{lib,innertube,ytmapi,ytm,model,locale,session,proxy,vault,resolver,lyrics,lyrics_cache,i18n_hook,time}.rs
│   └── ytm-ffi/            # UniFFI bridge, crate-type = ["cdylib", "lib"]
│       ├── Cargo.toml      # ytm-core { default-features = false, features = ["tls-rustls"] }
│       └── src/lib.rs
├── android/                # Gradle project (bukan anggota Cargo workspace)
│   ├── app/                # Jetpack Compose UI
│   ├── playback/           # MediaSessionService + ExoPlayer
│   └── core-bindings/      # Kotlin hasil uniffi-bindgen + jniLibs/
├── server/  lyrics-server/ # di-`exclude` dari workspace
└── vendor/                 # patch desktop (tetap)
```

Root `Cargo.toml` (sketsa):

```toml
[workspace]
members = [".", "crates/ytm-core", "crates/ytm-ffi"]
exclude = ["server", "server/smoke", "lyrics-server", "android"]

# [patch.crates-io] dan [profile.*] WAJIB tetap di root (Cargo mengabaikannya di member).

[dependencies]
ytm-core = { path = "crates/ytm-core", features = ["tls-native", "keyring", "web-player", "lyrics-direct"] }
```

### 3.2 Diagram komponen

```mermaid
flowchart LR
    subgraph Android["android/ (Kotlin)"]
        UI["Compose UI: Search, Player, Lyrics"]
        VM["ViewModels + Coroutines"]
        SVC["PlaybackService (MediaSessionService)"]
        EXO["ExoPlayer: Progressive / HLS"]
        MS["MediaSession: notification, lockscreen, Bluetooth AVRCP"]
        UI --> VM
        VM -->|MediaController| SVC
        SVC --> EXO
        SVC --> MS
    end
    subgraph FFI["crates/ytm-ffi (UniFFI)"]
        API["YtmClient: suspend fun search, resolveStream, lyrics, radio"]
    end
    subgraph Core["crates/ytm-core (Rust, tokio + reqwest/rustls)"]
        YTM["ytm.rs: search, radio, lyrics YTM"]
        RES["resolver.rs: visionOS, HLS, iOS Producer"]
        IT["innertube.rs"]
        YAPI["ytmapi.rs"]
        LYR["lyrics.rs + lyrics_cache.rs"]
        YTM --> YAPI
        RES --> IT
        RES --> YAPI
    end
    subgraph Desktop["src/ (desktop, tetap)"]
        BE["backend.rs"]
        AUD["audio.rs + stream.rs (rodio)"]
        EGUI["ui/* (egui)"]
        EGUI --> BE --> AUD
    end
    VM --> API
    SVC -->|resolve URL| API
    API --> YTM
    API --> RES
    API --> LYR
    BE --> YTM
    BE --> RES
    BE --> LYR
    EXO -->|HTTPS + User-Agent dari core| GV[("googlevideo")]
```

### 3.3 Tanggung jawab

| Layer      | Tanggung jawab                                                                                                                                                                          | Tidak melakukan                                     |
| ---------- | --------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- | --------------------------------------------------- |
| `ytm-core` | HTTP ke InnerTube, parsing, pemilihan sumber stream dan fallback-nya, lirik dan parser-nya, cache lirik di disk, typed errors                                                           | UI, audio, threading platform, string terlokalisasi |
| `ytm-ffi`  | Satu runtime tokio global, konversi tipe core ke record FFI, `async_runtime = "tokio"`, error enum FFI                                                                                  | Logika bisnis                                       |
| `android/` | UI Compose, queue playback (Media3 timeline), background service, notifikasi/lockscreen/Bluetooth lewat `MediaSession`, sinkronisasi lirik ke posisi player, lokalisasi (`strings.xml`) | Parsing YouTube                                     |

### 3.4 Sketsa API FFI (UniFFI proc-macro)

```rust
#[derive(uniffi::Record)]
pub struct CoreConfig { data_dir: String, cache_dir: String, hl: String, gl: String, time_zone: String }

#[derive(uniffi::Record)]
pub struct Track { id: String, title: String, artists: Vec<String>, album: Option<String>,
                   duration_s: Option<u32>, thumbnail: Option<String>, explicit: bool }

#[derive(uniffi::Enum)]
pub enum StreamKind { Progressive, Hls }

#[derive(uniffi::Record)]
pub struct StreamInfo { url: String, kind: StreamKind, mime_type: String, user_agent: String,
                        duration_ms: u64, content_length: Option<u64>, loudness_db: Option<f32>,
                        expires_at_unix: Option<u64> }   // dibaca dari query `expire=`

#[derive(uniffi::Record)]
pub struct LyricLine { start_ms: i32, dur_ms: i32, text: String, words: Vec<LyricWord>, instrumental: bool }

#[derive(uniffi::Error)]
pub enum CoreError { Network { msg: String }, Unplayable { status: String, reason: String },
                     NotFound, RateLimited, Parse { msg: String } }

#[derive(uniffi::Object)]
pub struct YtmClient { /* Arc<ytm_core::Client> */ }

#[uniffi::export(async_runtime = "tokio")]
impl YtmClient {
    #[uniffi::constructor] pub fn new(cfg: CoreConfig) -> Result<Arc<Self>, CoreError>;
    pub async fn search_songs(&self, query: String) -> Result<Vec<Track>, CoreError>;
    pub async fn suggestions(&self, input: String) -> Result<Vec<String>, CoreError>;       // Phase 2
    pub async fn resolve_stream(&self, video_id: String) -> Result<StreamInfo, CoreError>;
    pub async fn lyrics(&self, track: Track) -> Result<Vec<LyricsSource>, CoreError>;      // Phase 2
    pub async fn radio(&self, video_id: String, limit: u32) -> Result<Vec<Track>, CoreError>; // Phase 2
}
```

Prinsip:

- **Core mengembalikan URL, bukan byte audio.** ExoPlayer yang men-download dan men-decode (AAC, atau Opus/WebM lewat MediaCodec). Seluruh `stream.rs`, `hls.rs`, `audio.rs`, dan `rodio` tidak masuk APK.
- `StreamInfo.user_agent` **wajib** dipakai ExoPlayer. URL googlevideo terikat ke client/UA dan IP yang me-resolve-nya. Desktop sudah melakukan hal yang sama lewat `ResolvedStream.user_agent`.
- Urutan resolver untuk Android (anonim): visionOS file (Opus 251, lalu AAC 140/139), kemudian visionOS **HLS** (media playlist itag 234, langsung ke `HlsMediaSource`), kemudian iOS Producer (AAC, untuk lagu Made for Kids). Jalur WebMusic, yt-dlp, dan RSS feed butuh login, jadi dikunci di balik feature desktop.

### 3.5 Alur play

```mermaid
sequenceDiagram
    participant U as Compose UI
    participant C as MediaController
    participant S as PlaybackService
    participant R as ytm-ffi / ytm-core
    participant E as ExoPlayer
    U->>R: searchSongs("query")
    R-->>U: List<Track>
    U->>C: setMediaItems(tracks, startIndex)
    C->>S: onAddMediaItems
    S->>R: resolveStream(videoId)
    R-->>S: StreamInfo(url, kind, userAgent)
    S->>E: MediaItem(url, mime m3u8 bila HLS) + header User-Agent
    E-->>S: playing (notifikasi + lockscreen otomatis lewat MediaSession)
    Note over S,E: Item berikutnya di-resolve lazily menjelang transisi. HTTP 403 atau URL expired memicu re-resolve, replaceMediaItem, lalu seek ke posisi terakhir.
```

---

## 4. Rencana refactoring

**Strategi:** pindahkan modul ke `ytm-core`, lalu di `src/main.rs` ganti `mod innertube;` dengan `use ytm_core::innertube;`. Path `crate::innertube::…` di seluruh desktop tetap valid, sehingga diff di luar modul yang dipindah minimal. Pindahkan dari daun ke akar, satu langkah per PR, dan setiap langkah harus lulus `cargo clippy --locked --all-targets -- -D warnings`, `cargo test --locked`, dan uji jalankan app desktop.

### 4.1 Urutan langkah

| #             | Langkah                        | File                                                                                                                                                                                          | Perubahan kunci                                                                                                                                                                                                                                                                               | Desktop aman karena                                                                          |
| ------------- | ------------------------------ | --------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- | --------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- | -------------------------------------------------------------------------------------------- |
| 0             | Workspace skeleton             | `Cargo.toml`, `crates/ytm-core/` (kosong)                                                                                                                                                     | `[workspace]`, `exclude = ["server", "server/smoke", "lyrics-server", "android"]`, patch dan profile tetap di root                                                                                                                                                                            | Package root tidak berubah. `cargo build` di root tetap membangun `ytm-rs` saja              |
| 1             | Fondasi core                   | `main.rs` (`unix_ms`, `unix_secs`), `i18n.rs` (macro `tr!`)                                                                                                                                   | `ytm_core::time`, dan hook translator: `ytm_core::i18n::set_translator(fn)`. Macro `tr!` di core memanggil hook (default: id/English). Desktop mendaftarkan implementasi fluent miliknya di startup                                                                                           | `pub use ytm_core::{unix_ms, unix_secs}` di `main.rs`. Panggilan `tr!` desktop tidak berubah |
| 2             | Model & locale                 | `model.rs`, `locale.rs`                                                                                                                                                                       | `Thumb::square_uv` pindah ke desktop sebagai extension trait (`trait ThumbUv` di `art.rs`/`ui`). `content_language_name` tetap di `i18n.rs` desktop                                                                                                                                           | `use ytm_core::model;`                                                                       |
| 3             | InnerTube player               | `innertube.rs`                                                                                                                                                                                | Pindah apa adanya. **Tambah** `hls_audio_playlist_url()` yang mengembalikan URL media playlist itag 234 untuk ExoPlayer. `hls_audio()` yang mem-parse segmen tetap ada untuk desktop                                                                                                          | API lama tidak berubah                                                                       |
| 4             | Vault & proxy                  | `vault.rs`, `proxy.rs`                                                                                                                                                                        | `keyring` jadi optional feature `keyring` (fallback file sudah ada). `Setting::label()` (12× `tr!`) pindah ke desktop                                                                                                                                                                         | Desktop mengaktifkan `keyring`                                                               |
| 5             | Sesi & transport               | `webmusic.rs`, `jsc.rs`, `ytmapi.rs`                                                                                                                                                          | Belah `webmusic.rs`: `session.rs` (struct `Session`, sign, load/save) di core, sedangkan `feed()`/`audio_stream()` + `jsc.rs` masuk feature `web-player` (rquickjs). Time zone `localzone` bisa di-override dari `CoreConfig`                                                                 | Desktop mengaktifkan `web-player`. `use ytm_core::{webmusic, ytmapi, jsc};`                  |
| 6             | Tipe halaman + parser          | `backend.rs` L300–500 (`Collection`, `PlaylistSort`, `ArtistPage`, `ArtistRelease*`, `SearchResults`, `Explore`, `Library`), `ytm.rs`                                                         | Tipe tersebut pindah ke `ytm_core::model::pages`. `Collection::item_count/byline` (`tr!`) pindah ke desktop sebagai extension trait. Lalu `ytm.rs` pindah                                                                                                                                     | `pub use ytm_core::model::pages::*` di `backend.rs`                                          |
| 7             | Lirik                          | `lyrics.rs`, `lyrics_cache.rs`, `turnstile.rs`                                                                                                                                                | `turnstile::obtain` disuntik lewat feature `lyrics-direct` (atau callback). `Provider::name()` (`tr!`) pindah ke desktop                                                                                                                                                                      | Desktop mengaktifkan `lyrics-direct`                                                         |
| 8             | **Resolver** (paling sensitif) | `backend.rs` L3211–3530 + `enum Source`, `refused`, `needs_account`, `not_available`, `bot_check`, `visionos_file_out`, `signed_in_order`, `ResolvedStream`, `stream::Media` (hanya enum URL) | `ytm_core::resolver::Resolver` (state: `refused`, flag `hq`/`visionos_hls`/`backup_stream`, cache Premium). Output berupa data murni. `Backend::resolve` jadi wrapper tipis lalu lanjut ke `stream::download` dan decoder seperti biasa. Port juga test yang ada (`backend.rs` sekitar L4265) | Perilaku identik. Butuh test regresi urutan sumber                                           |
| 9             | FFI                            | `crates/ytm-ffi/`                                                                                                                                                                             | UniFFI proc-macro, runtime tokio di `OnceLock`, mapping error                                                                                                                                                                                                                                 | Tidak menyentuh desktop                                                                      |
| 10            | Android                        | `android/`                                                                                                                                                                                    | Gradle, uniffi-bindgen, `cargo ndk`                                                                                                                                                                                                                                                           | Tidak menyentuh desktop                                                                      |
| 11 (opsional) | Queue                          | `ui/queue.rs`, `ui/shuffle.rs`, `jam::QueueEntry`                                                                                                                                             | Pindah ke `ytm_core::queue` jika ingin shuffle "pintar" desktop di Android                                                                                                                                                                                                                    | `use ytm_core::queue` di `ui/mod.rs`                                                         |

### 4.2 Tetap di desktop (tidak disentuh)

`ui/**`, `audio.rs`, `audio/*`, `stream.rs`, `hls.rs`, `opus.rs`, `m4a.rs`, `video.rs`, `canvas.rs`, `art.rs`, `images.rs`, `shader.rs`, `theme.rs`, `preset.rs`, `renderer.rs`, `backdrop.rs`, `fullscreen.rs`, `bidi.rs`, `cache.rs`, `tray.rs`, `hotkeys.rs`, `media.rs`/`media/*` (souvlaki), `awake.rs`, `discord.rs`, `airplay*`, `chromecast.rs`, `destination.rs`, `downloads.rs`, `playlist_export.rs`, `recognize/*`, `transfer/*`, `login.rs`, `turnstile.rs`, `update.rs`, `autostart.rs`, `notify.rs`, `ytdlp.rs`, `node.rs`, `jam.rs`, `remote.rs`, `deeplink.rs`, `link.rs`, `lastfm.rs`, `listenbrainz.rs`, `scrobble_*`, `appicon.rs`, `dock_icon.rs`, `macos.rs`, `rtss.rs`, `open.rs`, `i18n.rs`, `backend.rs` (sisa orkestrasi).

Kandidat core di masa depan: `translate.rs`, `sponsorblock.rs`.

### 4.3 Feature matrix `ytm-core`

| Feature         | Menarik                                            | Desktop | Android            |
| --------------- | -------------------------------------------------- | ------- | ------------------ |
| `tls-native`    | `reqwest/default-tls` (OpenSSL di Linux)           | ✅      | ❌                 |
| `tls-rustls`    | `reqwest/rustls-tls` (ring + webpki-roots)         | ❌      | ✅                 |
| `keyring`       | `keyring` (per-OS)                                 | ✅      | ❌ (fallback file) |
| `web-player`    | `rquickjs`, `jsc.rs`, player WebMusic/yt-dlp hooks | ✅      | ❌                 |
| `lyrics-direct` | hook Turnstile (wry/tao tetap di desktop)          | ✅      | ❌                 |

---

## 5. Roadmap MVP

### Phase 1: "Cari, lalu putar di background"

| ID   | Deliverable                                                                                                                                     | Kriteria selesai                                                                                                                                                                                                                                            |
| ---- | ----------------------------------------------------------------------------------------------------------------------------------------------- | ----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| P1.1 | Workspace + `ytm-core` dengan `innertube`, `model`, `locale`, `ytmapi` (anonim), `ytm::search_songs` (langkah 0–6)                              | Desktop lulus clippy + test + uji manual (search, play, lirik)                                                                                                                                                                                              |
| P1.2 | `resolver` di core (langkah 8) dengan jalur anonim: visionOS, HLS, iOS Producer                                                                 | Unit test urutan sumber. Desktop memutar lagu biasa, lagu "Made for Kids", dan jaringan yang kena cut-off 1 MiB                                                                                                                                             |
| P1.3 | `ytm-ffi` + build `cargo ndk -t arm64-v8a -t x86_64` + generate Kotlin                                                                          | `.so` arm64 terbangun di CI. Smoke test JVM/instrumented memanggil `searchSongs`                                                                                                                                                                            |
| P1.4 | App Compose: layar Search (debounce), list hasil (thumbnail via Coil), mini player, layar Now Playing                                           | Search ke hasil tampil di bawah 2 detik di Wi-Fi                                                                                                                                                                                                            |
| P1.5 | `PlaybackService : MediaSessionService` + ExoPlayer (progressive + HLS), header UA dari `StreamInfo`, resolve lazy, re-resolve saat 403/expired | Layar mati 30 menit tetap jalan. Notifikasi media dan kontrol lockscreen jalan. Play/pause/next/prev dari headset Bluetooth jalan. Audio focus (pause saat telepon masuk, duck saat notifikasi). Pause saat headset dicabut (`setHandleAudioBecomingNoisy`) |
| P1.6 | Queue sederhana di Media3: tap lagu, lalu queue = hasil pencarian mulai dari lagu itu                                                           | Next/prev dan auto-advance jalan                                                                                                                                                                                                                            |

**Target ukuran:** APK arm64 di bawah 20 MB (`.so` core di bawah 8 MB stripped). Diukur, bukan diasumsikan.

### Phase 2: "Lirik tersinkron + kenyamanan"

| ID   | Deliverable                                                                                                                                                                                                                                    | Kriteria selesai                                                       |
| ---- | ---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- | ---------------------------------------------------------------------- |
| P2.1 | `lyrics` + `lyrics_cache` di core (langkah 7). FFI `lyrics(track)` dengan fallback YTM plain lyrics                                                                                                                                            | Lagu populer dapat lirik line-sync atau word-sync. Cache di `cacheDir` |
| P2.2 | Layar Lyrics: highlight baris aktif (binary search `start_ms` terhadap `player.currentPosition`, polling sekitar 50–100 ms hanya saat layar terlihat), auto-scroll, tap baris untuk seek, highlight per kata bila `Sync::Word`, pilih provider | Drift di bawah 150 ms secara visual. Tidak ada polling saat layar mati |
| P2.3 | Radio / "Up next" via `ytm::radio`, auto-append saat queue hampir habis                                                                                                                                                                        | Musik terus berjalan setelah hasil search habis                        |
| P2.4 | Search suggestions (`ytm::suggestions`)                                                                                                                                                                                                        | —                                                                      |
| P2.5 | Ketahanan: prefetch resolve item berikutnya, retry jaringan saat pindah Wi-Fi/seluler, pesan error dari `CoreError` ke `strings.xml`                                                                                                           | Tidak ada crash saat airplane mode di tengah lagu                      |
| P2.6 | Simpan queue + posisi terakhir (DataStore), normalisasi loudness opsional (`loudness_db` ke `player.volume`)                                                                                                                                   | Restore setelah app dibunuh sistem                                     |

**Ditunda (setelah Phase 2):** login Google/Premium, download offline, Jam, tema, video, port `ui/queue.rs`, Android Auto, widget.

---

## 6. Risiko teknis

### 6.1 Cross-compile `aarch64-linux-android` dengan `cargo-ndk`

| #   | Risiko                                                                                                                                                | Dampak                                                          | Mitigasi                                                                                                                                                                                                                                                                           |
| --- | ----------------------------------------------------------------------------------------------------------------------------------------------------- | --------------------------------------------------------------- | ---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| R1  | **OpenSSL**: `reqwest default-tls` ke native-tls lalu `openssl-sys`. Vendored hanya untuk `target_os = "linux"`, sedangkan Android adalah `"android"` | Build gagal ("Could not find OpenSSL")                          | Core Android pakai `tls-rustls`. Jangan bawa `native-tls` ke graph `ytm-ffi` (cek dengan `cargo tree -p ytm-ffi --target aarch64-linux-android -i openssl-sys`)                                                                                                                    |
| R2  | Provider crypto rustls: `ring` butuh C compiler NDK, `aws-lc-sys` (default reqwest 0.13) butuh CMake + toolchain NDK                                  | Build lambat atau gagal di CI                                   | Tetap reqwest 0.12 + `rustls-tls` (ring). Pin feature eksplisit, jangan upgrade ke 0.13 tanpa menguji                                                                                                                                                                              |
| R3  | Root certificates: `rustls-native-certs` tidak membaca store Android                                                                                  | TLS handshake gagal                                             | `webpki-roots` (bundled) untuk MVP. Opsi berikutnya `rustls-platform-verifier` (butuh init JNI + Context)                                                                                                                                                                          |
| R4  | Dependency C/C++ ikut terbawa (`rquickjs-sys`, `liblzma-sys`, `openh264`, `rusty-opus`, `alsa-sys`, `gtk`, `dbus`)                                    | Error bindgen/sysroot, butuh `libc++_shared.so`                 | Feature gating (§4.3). Guard di CI: `cargo tree -p ytm-ffi --target aarch64-linux-android` tidak boleh mengandung crate tersebut                                                                                                                                                   |
| R5  | Feature unification di workspace: desktop mengaktifkan `tls-native` dan fitur lain di crate bersama                                                   | Fitur desktop "bocor" bila build gabungan                       | Build Android selalu `-p ytm-ffi --target aarch64-linux-android`. Cargo hanya menyatukan feature dari paket yang dipilih di command line, jadi feature desktop tidak ikut. Jangan pernah build Android dengan `--workspace`. Verifikasi dengan `cargo tree -e features -p ytm-ffi` |
| R6  | `[patch.crates-io]` dan `[profile.*]` hanya berlaku di root workspace                                                                                 | Patch vendor (winit/epaint/souvlaki) hilang bila salah tempat   | Biarkan di root `Cargo.toml` (package desktop tetap di root)                                                                                                                                                                                                                       |
| R7  | `server/`, `server/smoke/`, `lyrics-server/` berada di bawah root workspace                                                                           | Cargo error "believes it's in a workspace" saat build crate itu | `exclude` eksplisit                                                                                                                                                                                                                                                                |
| R8  | `Cargo.lock` + `--locked` di CI                                                                                                                       | CI desktop gagal karena lock berubah                            | Lock diperbarui dengan sengaja di PR workspace. `cargo clippy/test` root hanya menguji package root, jadi tambahkan `--workspace` atau job khusus untuk `ytm-core`                                                                                                                 |
| R9  | API yang tidak tersedia atau berbeda di Android: `directories::ProjectDirs` (tidak ada HOME), `localzone`, `sys-locale`, env proxy                    | Path atau time zone salah                                       | Semua lewat `CoreConfig` dari Kotlin (`filesDir`, `cacheDir`, `TimeZone.getDefault().id`, `Locale`). Default `proxy::Setting::Off`                                                                                                                                                 |
| R10 | Halaman memori 16 KB (wajib untuk app baru di Play yang target Android 15+)                                                                           | `.so` ditolak atau crash di device 16 KB                        | NDK r28+ (default 16 KB) atau `-C link-arg=-Wl,-z,max-page-size=16384`. Cek dengan `llvm-readelf -l`                                                                                                                                                                               |
| R11 | Toolchain: edition 2024 + let-chains butuh Rust ≥ 1.88. `rustup target add aarch64-linux-android x86_64-linux-android`                                | —                                                               | Pin `rust-toolchain.toml`, NDK r27/r28, `cargo-ndk` terbaru                                                                                                                                                                                                                        |
| R12 | `lto = "fat"` + `codegen-units = 1` × 2–3 ABI                                                                                                         | Build Android lama (menit per ABI)                              | Profile `release-android` (`inherits = "release"`, `lto = "thin"`) untuk iterasi. Fat LTO hanya untuk rilis                                                                                                                                                                        |
| R13 | UniFFI + JNA di Kotlin                                                                                                                                | Crash R8/ProGuard, overhead JNA                                 | Keep-rules `com.sun.jna.**` dan paket binding. Panggilan FFI kasar (per request, bukan per frame)                                                                                                                                                                                  |
| R14 | Runtime tokio di cdylib                                                                                                                               | Deadlock atau runtime ganda                                     | Satu `Runtime` multi-thread di `OnceLock` + `#[uniffi::export(async_runtime = "tokio")]`. Jangan `block_on` dari thread tokio                                                                                                                                                      |
| R15 | Panic melintasi FFI                                                                                                                                   | Abort proses                                                    | `panic = "unwind"` sudah ada. UniFFI mengubah panic menjadi exception. Jangan pakai `panic = "abort"` di profile Android                                                                                                                                                           |

### 6.2 Playback & YouTube

| #   | Risiko                                                                                                                                                                                                                                                | Mitigasi                                                                                                                                      |
| --- | ----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- | --------------------------------------------------------------------------------------------------------------------------------------------- |
| R16 | **Cut-off 1 MiB / throttling**: sebagian jaringan memotong URL file visionOS di 1 MiB (komentar di `innertube.rs`). Desktop menghindarinya dengan range request 256 KiB paralel (`stream.rs`), sedangkan ExoPlayer default memakai satu range terbuka | Resolver di Android mendahulukan HLS (itag 234) saat terdeteksi, atau DataSource custom yang memecah ke range ≤ 1 MiB. Spike di P1.5          |
| R17 | URL terikat IP + UA dan expired (`expire=`, sekitar 6 jam). Perpindahan Wi-Fi ke seluler memicu 403                                                                                                                                                   | Header UA dari `StreamInfo`, resolve lazy, re-resolve saat `onPlayerError` HTTP 403, lalu seek kembali (sama seperti `MAX_REFRESHES` desktop) |
| R18 | Client InnerTube (visionOS/iOS Producer) di-hardcode dan bisa diblok YouTube kapan saja                                                                                                                                                               | Core dipakai bersama, jadi perbaikan berlaku untuk desktop dan mobile sekaligus. Versi client ditaruh di satu tempat                          |
| R19 | Opus/WebM di device lama                                                                                                                                                                                                                              | AAC 140 sebagai fallback (`Want::Aac`). Android minSdk 24+                                                                                    |
| R20 | Ukuran: `fluent-templates` + 3 MB locales bila i18n ikut ke core                                                                                                                                                                                      | Hook translator (langkah 1). Lokalisasi Android lewat `strings.xml`                                                                           |
| R21 | Non-teknis: ToS YouTube, Play Store kemungkinan menolak. GPL-3.0 menular ke app Android                                                                                                                                                               | Distribusi via GitHub Releases/F-Droid. Seluruh kode Android GPL-3.0                                                                          |

---

## 7. Keputusan yang perlu dikonfirmasi

1. **Tempat package desktop:** tetap di root (direkomendasikan, paling aman untuk skrip/CI/packaging) atau dipindah ke `crates/ytm-rs-desktop/`.
2. **i18n di core:** hook translator (direkomendasikan, ringan) atau typed errors penuh tanpa `tr!` sama sekali di core.
3. **Queue Android:** Media3 timeline sebagai sumber kebenaran (direkomendasikan untuk MVP) atau port `ui/queue.rs` ke core sejak awal.
4. **Arah upstream:** apakah refactor ini akan diajukan ke upstream `grapedjuice/ytm-rs`? Jika ya, ikuti CONTRIBUTING: buka issue dulu (perubahan besar dan dependency baru), satu PR per langkah §4.1, maksimal dua PR terbuka.
5. **ABI:** `arm64-v8a` + `x86_64` (emulator) saja, atau ikut `armeabi-v7a`.
