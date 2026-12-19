<div align="center">
  <img src="assets/icon/icon.png" alt="ytm-rs Android icon" width="96">
  <h1>ytm-rs Android</h1>
  <p><strong>Native Android YouTube Music client powered by Rust <code>ytm-core</code>, UniFFI, Jetpack Compose, and Media3 ExoPlayer.</strong></p>

  <p>
    <a href="https://github.com/VIshwas8977/ytm-rs-android/releases/download/v0.4.2-android.18/ytm-rs-v0.4.2-android.18-arm64-debug.apk"><img src="https://img.shields.io/github/v/release/VIshwas8977/ytm-rs-android?style=flat-square&color=ff4e45&label=Download%20APK" alt="Download latest Android APK"></a>
    <img src="https://img.shields.io/badge/platform-Android%208%2B%20(arm64--v8a)-333?style=flat-square" alt="Android 8+ arm64-v8a">
    <a href="LICENSE"><img src="https://img.shields.io/github/license/VIshwas8977/ytm-rs-android?style=flat-square&color=333" alt="License: GPL-3.0"></a>
  </p>

  <p>
    <a href="https://github.com/VIshwas8977/ytm-rs-android/releases/download/v0.4.2-android.18/ytm-rs-v0.4.2-android.18-arm64-debug.apk"><strong>Direct Download APK (v0.4.2-android.18)</strong></a> ·
    <a href="https://github.com/VIshwas8977/ytm-rs-android/releases/latest">Release Notes</a> ·
    <a href="#features">Features</a> ·
    <a href="#building-from-source">Build from Source</a>
  </p>
</div>

---

## Releases (Android APK)

Prebuilt Android APKs (`arm64-v8a`, Android 8.0+ / API 26+):

### Latest: [`v0.4.2-android.18`](https://github.com/VIshwas8977/ytm-rs-android/releases/tag/v0.4.2-android.18)
- **Direct APK Asset:** [`ytm-rs-v0.4.2-android.18-arm64-debug.apk`](https://github.com/VIshwas8977/ytm-rs-android/releases/download/v0.4.2-android.18/ytm-rs-v0.4.2-android.18-arm64-debug.apk)
- **Highlights:** Resets Search query, suggestions, and results when switching away from the Search tab, automatic silent **update check on every cold boot** with an in-app **Update now** prompt & progress bar, direct APK asset links in README, live type-ahead YouTube Music search suggestions, clickable artist name on Now Playing, Settings toggle between the 3D CD carousel and YTM recommendations Home, HLS playback/download fallbacks, strict chunk validation, emoji/SAF-safe offline downloads, and the v12 CD carousel crash fix.

> **Install note:** Tap the direct `.apk` asset link above and open it on your Android (`arm64-v8a`) phone. Future versions prompt automatically on cold boot (or check manually in **Settings → App updates**).

## Features

- **Home 3D CD Carousel (or YTM Recommendations):** Smoked Acrylic 3D CD-case shelf for your selected playlists with 120Hz spring physics, bottom scrubber, add/reorder management, and a bottom-left Play button — toggleable in Settings to YouTube Music's Speed Dial / Song Mixes / recommendations feed.
- **Instant Search & Navigation:** Live type-ahead query suggestions and direct song/album/artist matches before hitting Search, plus clickable artist names on Now Playing.
- **Offline Downloads:** Download single songs (saved under `<Destination>/<Artist>/`) or full playlists (saved under `<Destination>/<Playlist>/`) with parallel byte-range downloads and automatic `iOS Producer` / HLS itag 234 fallbacks. Downloaded playlists play offline automatically and fall back to streaming when not downloaded.
- **Library & YouTube Music Menus:** Playlists, Liked Songs, Albums, Artists, and **Downloads** (`Artists` / `Playlists` / `Songs`), plus YouTube Music–style Song & Playlist three-dot bottom sheets (credits, mix radio, sorting, Speed dial pins, queue actions).
- **120Hz Synced Lyrics & Playback:** Foreground `MediaSessionService` with notification and lock-screen controls, chunked `&range=` streaming with HLS fallback, dynamic song-reactive background gradients, high-res artwork, Apple Music–style word/character-synced lyrics, Google WebView sign-in, and zero-telemetry Settings.

## Project Structure

- `ytm-core/` — Headless Rust core library (`ytmapi`, `ytm`, `innertube`, `webmusic`, QuickJS/`yt-dlp/ejs` solver, `lyrics`, `hls`).
- `ytm-android-bindings/` — UniFFI Rust crate compiled to `libytm_android_bindings.so` (`arm64-v8a`).
- `android/` — Native Kotlin, Jetpack Compose, Material 3, and Media3 ExoPlayer Android project (`minSdk 26`, `compileSdk 36`).
- `assets/ejs/` & `locales/` — Embedded EJS solver scripts and fluent localization assets required by `ytm-core`.

## Building from Source

Requirements: Rust with `aarch64-linux-android` target, `cargo-ndk`, JDK 17/21, Android SDK, and NDK `29.0.14206865`.

```sh
# 1. Regenerate UniFFI Kotlin bindings (if Rust API changed)
cargo build -p ytm-android-bindings
target/debug/uniffi-bindgen generate --library target/debug/ytm_android_bindings.dll --language kotlin --out-dir android/app/src/main/java

# 2. Build arm64-v8a Rust native library
cargo ndk -t arm64-v8a -o android/app/src/main/jniLibs build --release -p ytm-android-bindings

# 3. Build Android Debug APK
cd android && ./gradlew assembleDebug
```

## License

Licensed under [GPL-3.0-only](LICENSE).
