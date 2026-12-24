<div align="center">
  <img src="assets/icon/icon.png" alt="ytm-rs Android icon" width="96">
  <h1>ytm-rs Android</h1>
  <p><strong>Native Android YouTube Music client powered by Rust <code>ytm-core</code>, UniFFI, Jetpack Compose, and Media3 ExoPlayer.</strong></p>

  <p>
    <a href="https://github.com/VIshwas8977/ytm-rs-android/releases/latest/download/app-release.apk"><img src="https://img.shields.io/github/v/release/VIshwas8977/ytm-rs-android?style=flat-square&color=ff4e45&label=Download%20APK" alt="Download latest Android APK"></a>
    <img src="https://img.shields.io/badge/platform-Android%208%2B%20(arm64--v8a)-333?style=flat-square" alt="Android 8+ arm64-v8a">
    <a href="LICENSE"><img src="https://img.shields.io/github/license/VIshwas8977/ytm-rs-android?style=flat-square&color=333" alt="License: GPL-3.0"></a>
  </p>

  <p>
    <a href="https://github.com/VIshwas8977/ytm-rs-android/releases/latest/download/app-release.apk"><strong>Direct Download APK (v0.4.2-android.30)</strong></a> ·
    <a href="CHANGELOG.md">Changelog</a> ·
    <a href="https://github.com/VIshwas8977/ytm-rs-android/releases/latest">Release Notes</a> ·
    <a href="#screenshots">Screenshots</a> ·
    <a href="#features">Features</a> ·
    <a href="#building-from-source">Build from Source</a>
  </p>
</div>

---

## Releases (Android APK)

Prebuilt R8-minified release APKs (`arm64-v8a`, Android 8.0+ / API 26+):

### Latest: [`v0.4.2-android.30`](https://github.com/VIshwas8977/ytm-rs-android/releases/tag/v0.4.2-android.30)
- **Direct APK Asset:** [`app-release.apk`](https://github.com/VIshwas8977/ytm-rs-android/releases/download/v0.4.2-android.30/app-release.apk)
- **Highlights:** Hold & drag to reorder songs in the queue (both normal mode and Jam sessions), faster song loading & next-track prefetching using the parallel download engine, and a built-in Playlist Importer in Settings (Spotify, Apple Music, YouTube Music, and CSV/text). See [CHANGELOG.md](CHANGELOG.md) for full release history.

> **Install note:** Tap the direct `.apk` asset link above and open it on your Android (`arm64-v8a`) phone. Future versions prompt automatically on cold boot (or check manually in **Settings → App updates**).

## Screenshots

<div align="center">
  <table>
    <tr>
      <td align="center"><strong>3D CD Deck Home</strong><br><img src="docs/screenshots/home-cd-deck.jpg" alt="3D CD Deck Home" width="210"></td>
      <td align="center"><strong>Now Playing (Ambilight)</strong><br><img src="docs/screenshots/now-playing-ambilight.jpg" alt="Now Playing Ambilight" width="210"></td>
      <td align="center"><strong>Synced Lyrics</strong><br><img src="docs/screenshots/synced-lyrics.jpg" alt="Synced Lyrics" width="210"></td>
      <td align="center"><strong>Empty CD Deck</strong><br><img src="docs/screenshots/home-cd-deck-empty.jpg" alt="Empty CD Deck" width="210"></td>
    </tr>
    <tr>
      <td align="center"><strong>Jam Room</strong><br><img src="docs/screenshots/jam-room.jpg" alt="Jam Listen-Together Room" width="210"></td>
      <td align="center"><strong>Jam E2E Chat</strong><br><img src="docs/screenshots/jam-chat.jpg" alt="Jam End-to-End Encrypted Chat" width="210"></td>
      <td align="center"><strong>Privacy & Cache</strong><br><img src="docs/screenshots/settings-privacy.jpg" alt="Privacy and Telemetry Settings" width="210"></td>
      <td align="center"><strong>Audio & Playback</strong><br><img src="docs/screenshots/settings-audio.jpg" alt="Audio and Playback Settings" width="210"></td>
    </tr>
    <tr>
      <td align="center"><strong>Downloads & Storage</strong><br><img src="docs/screenshots/settings-downloads.jpg" alt="Downloads and Storage Settings" width="210"></td>
      <td align="center"><strong>Lyrics & Appearance</strong><br><img src="docs/screenshots/settings-appearance.jpg" alt="Lyrics and Appearance Settings" width="210"></td>
      <td></td>
      <td></td>
    </tr>
  </table>
</div>

## Features

- **Home 3D CD Carousel (or YTM Recommendations):** Smoked Acrylic 3D CD-case shelf for your selected playlists with 120Hz spring physics, bottom scrubber, add/reorder management, and a bottom-left Play button — toggleable in Settings to YouTube Music's Speed Dial / Song Mixes / recommendations feed.
- **Instant Search & Navigation:** Live type-ahead query suggestions and direct song/album/artist matches before hitting Search, fresh Search state when returning, and clickable artist names on Now Playing.
- **Offline Downloads:** Download single songs (saved under `<Destination>/<Artist>/`) or full playlists (saved under `<Destination>/<Playlist>/`) with parallel byte-range downloads, embedded title/artist/album/cover metadata tags, resumable queue persistence, and automatic `iOS Producer` / HLS itag 234 fallbacks.
- **Library & YouTube Music Menus:** Offline-cached Playlists, Liked Songs, Albums, Artists, and **Downloads** (`Artists` / `Playlists` / `Songs`), plus YouTube Music–style Song & Playlist three-dot bottom sheets.
- **120Hz Synced Lyrics & Playback:** Foreground `MediaSessionService`, 200 MB disk audio chunk cache + HLS fallback, cached dynamic song-reactive gradients, Apple Music–style word/character-synced lyrics with **non-English translations & Japanese/Korean romanization**, Google WebView sign-in, and zero-telemetry Settings with scrubbed diagnostics export.

## Project Structure

- `ytm-core/` — Headless Rust core library (`ytmapi`, `ytm`, `innertube`, `webmusic`, QuickJS/`yt-dlp/ejs` solver, `lyrics`, `hls`, `lofty` tagging).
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

# 3. Build Android Release APK (R8-minified)
cd android && ./gradlew assembleRelease
```

## License

Licensed under [GPL-3.0-only](LICENSE).
