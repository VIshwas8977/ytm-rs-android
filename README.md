<div align="center">
  <img src="assets/icon/icon.png" alt="ytm-rs Android icon" width="96">
  <h1>ytm-rs Android</h1>
  <p><strong>Native Android YouTube Music client powered by Rust <code>ytm-core</code>, UniFFI, Jetpack Compose, and Media3 ExoPlayer.</strong></p>

  <p>
    <a href="https://github.com/VIshwas8977/ytm-rs-android/releases/latest"><img src="https://img.shields.io/github/v/release/VIshwas8977/ytm-rs-android?style=flat-square&color=ff4e45&label=Android%20Release" alt="Latest Android release"></a>
    <a href="https://github.com/VIshwas8977/ytm-rs-android/releases"><img src="https://img.shields.io/github/downloads/VIshwas8977/ytm-rs-android/total?style=flat-square&color=ff4e45&label=APK%20Downloads" alt="Android APK downloads"></a>
    <img src="https://img.shields.io/badge/platform-Android%208%2B%20(arm64--v8a)-333?style=flat-square" alt="Android 8+ arm64-v8a">
    <a href="LICENSE"><img src="https://img.shields.io/github/license/VIshwas8977/ytm-rs-android?style=flat-square&color=333" alt="License: GPL-3.0"></a>
    <a href="https://github.com/grapedjuice/ytm-rs"><img src="https://img.shields.io/badge/upstream-grapedjuice%2Fytm--rs-24292f?style=flat-square" alt="Original Desktop App"></a>
  </p>

  <p>
    <a href="https://github.com/VIshwas8977/ytm-rs-android/releases/latest"><strong>Download Latest APK (v0.4.2-android.7)</strong></a> ·
    <a href="#releases-android-apk">Releases</a> ·
    <a href="#features">Features</a> ·
    <a href="#building-from-source">Build from Source</a> ·
    <a href="#original-desktop-app-grapedjuiceytm-rs">Original Desktop App</a>
  </p>
</div>

---

## Releases (Android APK)

Prebuilt Android APKs (`arm64-v8a`, Android 8.0+ / API 26+) are available on the [**GitHub Releases page**](https://github.com/VIshwas8977/ytm-rs-android/releases/latest):

| Version | Highlights | Direct Download |
| --- | --- | --- |
| [**v0.4.2-android.7**](https://github.com/VIshwas8977/ytm-rs-android/releases/tag/v0.4.2-android.7) *(Latest)* | Offline downloads (dedicated Artist & Playlist folders, seekable `.m4a` AAC / FLAC if available), Library **Downloads** (`Artists` / `Playlists` / `Songs`), Settings download destination & format picker, Home CD Play button, 120Hz 3D carousel physics, YTM three-dot Song & Playlist menus | [`ytm-rs-v0.4.2-android.7-arm64-debug.apk`](https://github.com/VIshwas8977/ytm-rs-android/releases/download/v0.4.2-android.7/ytm-rs-v0.4.2-android.7-arm64-debug.apk) |

> **Install note:** Download the `.apk` from [Releases](https://github.com/VIshwas8977/ytm-rs-android/releases/latest) and open it on your Android (`arm64-v8a`) phone.

## Features

- **Home 3D CD Carousel:** Smoked Acrylic 3D CD-case shelf for your selected playlists with 120Hz spring physics, bottom scrubber, add/reorder management, and a bottom-left Play button.
- **Offline Downloads:** Download single songs (saved under `<Destination>/<Artist>/`) or full playlists (saved under `<Destination>/<Playlist>/`) in FLAC when available or lossless-remuxed `.m4a` (AAC). Downloaded playlists play offline automatically and fall back to streaming when not downloaded.
- **Library & YouTube Music Menus:** Playlists, Liked Songs, Albums, Artists, and **Downloads** (`Artists` / `Playlists` / `Songs`), plus YouTube Music–style Song & Playlist three-dot bottom sheets (credits, mix radio, sorting, Speed dial pins, queue actions).
- **120Hz Synced Lyrics & Playback:** Foreground `MediaSessionService` with notification and lock-screen controls, dynamic song-reactive background gradients, high-res artwork, Apple Music–style word/character-synced lyrics, Google WebView sign-in, and zero-telemetry Settings.

## Project Structure

- `ytm-core/` — Headless Rust core library (`ytmapi`, `ytm`, `innertube`, `webmusic`, QuickJS/`yt-dlp/ejs` solver, `lyrics`, `hls`).
- `ytm-android-bindings/` — UniFFI Rust crate compiled to `libytm_android_bindings.so` (`arm64-v8a`).
- `android/` — Native Kotlin, Jetpack Compose, Material 3, and Media3 ExoPlayer Android project (`minSdk 26`, `compileSdk 36`).
- `assets/ejs/` & `locales/` — Embedded EJS solver scripts and fluent localization assets required by `ytm-core`.

## Building from Source

Requirements: Rust with `aarch64-linux-android` target, `cargo-ndk`, JDK 17/21, Android SDK, and NDK `29.0.14206865`. See [CLAUDE.md](CLAUDE.md) for the exact Windows PowerShell build commands.

```sh
# 1. Regenerate UniFFI Kotlin bindings (if Rust API changed)
cargo build -p ytm-android-bindings
target/debug/uniffi-bindgen generate --library target/debug/ytm_android_bindings.dll --language kotlin --out-dir android/app/src/main/java

# 2. Build arm64-v8a Rust native library
cargo ndk -t arm64-v8a -o android/app/src/main/jniLibs build --release -p ytm-android-bindings

# 3. Build Android Debug APK
cd android && ./gradlew assembleDebug
```

## Original Desktop App ([grapedjuice/ytm-rs](https://github.com/grapedjuice/ytm-rs))

This project is an Android port forked from the original native Rust desktop application [**grapedjuice/ytm-rs**](https://github.com/grapedjuice/ytm-rs):

- **Original Desktop Repository:** [https://github.com/grapedjuice/ytm-rs](https://github.com/grapedjuice/ytm-rs)
- **Desktop Releases (Windows / macOS / Linux):** [https://github.com/grapedjuice/ytm-rs/releases/latest](https://github.com/grapedjuice/ytm-rs/releases/latest)
- **Desktop Website:** [https://grapedjuice.github.io/ytm-rs/](https://grapedjuice.github.io/ytm-rs/)

## License

Licensed under [GPL-3.0-only](LICENSE), following upstream `grapedjuice/ytm-rs`.
