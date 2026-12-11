<div align="center">
  <h1>ytm-rs-mobile</h1>
  <p><b>Fast, lightweight, native YouTube Music Android client powered by Rust.</b></p>
  <p>
    Built on top of <a href="https://github.com/grapedjuice/ytm-rs">ytm-rs</a>'s Rust core &bull; Jetpack Compose UI &bull; Media3 ExoPlayer &bull; Synced Karaoke Lyrics
  </p>

  <p>
    <a href="https://github.com/THERIZKY/ytm-rs-mobile/releases">
      <img src="https://img.shields.io/github/v/release/THERIZKY/ytm-rs-mobile?style=flat-square&color=ff0000" alt="Latest Release">
    </a>
    <img src="https://img.shields.io/badge/Android-8.0%2B-3DDC84?style=flat-square&logo=android&logoColor=white" alt="Android 8.0+">
    <img src="https://img.shields.io/badge/Rust-Core-orange?style=flat-square&logo=rust" alt="Rust Core">
    <img src="https://img.shields.io/github/license/THERIZKY/ytm-rs-mobile?style=flat-square" alt="License">
  </p>
</div>

---

## Screenshots

<p align="center">
  <img src="docs/screenshots/Search.jpg" width="30%" alt="Search Screen" />
  <img src="docs/screenshots/PLAYER.jpg" width="30%" alt="Now Playing" />
  <img src="docs/screenshots/Lyrics.jpg" width="30%" alt="Synced Lyrics" />
</p>

## Features

- **Rust-Powered Core (`ytm-core`):** Fast InnerTube API networking, search, stream extraction, and lyrics fetching compiled natively to ARM64 via UniFFI.
- **Native Android Playback:** Powered by Media3 (ExoPlayer) for low battery usage, background playback, lockscreen controls, and Bluetooth media support.
- **Synced Karaoke Lyrics:** Real-time synced lyrics with dynamic album-art ambient background.
- **YouTube Music-Inspired UI:** Pure AMOLED dark mode with dynamic color extraction and local search history.
- **Rich Search & Browse:** Top Results, Top Songs, Artists, Albums, and Playlists.

## Installation

1. Download the latest `.apk` from the [**Releases**](https://github.com/THERIZKY/ytm-rs-mobile/releases) page.
2. Open the `.apk` file on your Android device (Android 8.0+ / `arm64-v8a`).
3. Allow installation from unknown sources if prompted.

## Building from Source

### Prerequisites

- Rust (`rustup target add aarch64-linux-android`) + `cargo-ndk`
- Android NDK & Android SDK (API 34/35)
- JDK 17+

### Build Steps

```bash
# 1. Build Rust FFI library (.so) & generate Kotlin bindings
./scripts/build-android.sh

# 2. Build Android APK
cd android
./gradlew assembleDebug
```

The output APK will be at `android/app/build/outputs/apk/debug/app-debug.apk`.

## Credits & License

- Core InnerTube & lyrics engine forked from [**grapedjuice/ytm-rs**](https://github.com/grapedjuice/ytm-rs).
- Licensed under the [**GPL-3.0**](LICENSE) license.
