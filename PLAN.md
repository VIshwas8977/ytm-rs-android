# ytm-rs Android Port Implementation Plan

**Source:** `grapedjuice/ytm-rs` v0.4.2 (GPL-3.0-only, Rust 2024 edition)  
**Target:** Native Android APK (Kotlin, Jetpack Compose, Material 3, Media3 ExoPlayer) backed by a headless Rust library (`ytm-core`) exposed via UniFFI (`ytm-android-bindings`).  
**Constraint:** Keep the desktop `ytm-rs` application building and working throughout without deleting desktop code.

---

## 1. Environment Verification

- **Rust:** `rustc 1.97.1`, `cargo 1.97.1`
- **Installed Rust Android targets:** `aarch64-linux-android`, `armv7-linux-androideabi`, `x86_64-linux-android`
- **Cargo NDK:** `cargo-ndk v4.1.2`
- **JDK:** Microsoft JDK 21 (`21.0.9.10`)
- **Android SDK:** `C:\Users\ytbsv\AppData\Local\Android\Sdk` (Platforms `android-36`, `android-37.0`, `android-37.2`; Build-Tools `36.0.0`, `37.0.0`; NDK `29.0.14206865`)
- **Gradle:** `gradle-9.5.0` cached in Gradle wrapper dists (`~/.gradle/wrapper/dists/gradle-9.5.0-bin/...`)

---

## 2. Module Audit (`src/` & `Cargo.toml`)

### A. Portable Core Modules → `ytm-core`

| Module | Role | Adjustments Needed for `ytm-core` |
| :--- | :--- | :--- |
| `src/i18n.rs` + `locales/` | Fluent localization (`tr!` macro) | Move `locales()` generation to `ytm-core/build.rs`; `#[macro_export] macro_rules! tr`. |
| `src/locale.rs` | Language/country codes (`Locale`, `ENGLISH`) | Pure Rust, portable as-is. |
| `src/model.rs` | `Track`, `Card`, `Shelf`, `Thumb`, `Link`, `Target`, `Chip` | Gate `Thumb::square_uv`, `wide_uv_for`, `wide_uv` (`egui::Rect`) behind `feature = "egui-types"`. |
| `src/vault.rs` | Secret storage | Keep `keyring` + `windows` DPAPI behind desktop `cfg`/features; Android uses app-private storage (Stage 3 adds Android Keystore bridge). |
| `src/proxy.rs` | Proxy config & bot-check detection | Gate Windows registry / system proxy checks behind `cfg(all(windows, feature = "desktop"))` or `cfg(windows)` only when `windows` dep is present. |
| `src/innertube.rs` | `VISIONOS`, `IOS_PRODUCER`, `ANDROID_VR` InnerTube calls & HLS audio parser | Pure `reqwest` + `serde_json` + `base64`; portable as-is. |
| `src/jsc.rs` + `assets/ejs/` | Embedded QuickJS (`rquickjs`) + `yt-dlp/ejs` `sig`/`n` solver | Pure Rust + C (`rquickjs`); verify NDK clang cross-compilation in Stage 1. |
| `src/webmusic.rs` | Signed-in `WEB_REMIX` player, `SAPISIDHASH`, `RotateCookies`, RSS podcasts | Pure `reqwest` + `sha1`; portable as-is. |
| `src/ytmapi.rs` | `WEB_REMIX` transport, `visitorData` scraping, session cookie updates | Pure `reqwest` + `localzone`; verify `localzone` on Android NDK. |
| `src/ytm.rs` | Home, search, album, playlist, artist, radio, library, ratings parsers | Move `Collection`, `PlaylistSort`, `ArtistPage`, `ArtistRelease*`, `LIKE_GAP` out of `backend.rs` into `ytm-core` (`model.rs`/`ytm.rs`); gate or decouple `link::page` / desktop-only refs. |
| `src/lyrics.rs` & `src/lyrics_cache.rs` | Better Lyrics SSE proxy, Unison, LRCLib, NetEase, YTM plain, TTML/LRC/QRC parsers | Gate `turnstile` (desktop WebView JWT flow) behind `#[cfg(feature = "turnstile")]`; gate `cache::write_atomic` or move `write_atomic` helper to `ytm-core`. |
| `src/hls.rs` | HLS playlist parsing (`media_playlist`, `safari_playlist`) | Gate Symphonia `HlsSource` & `transport` behind `feature = "desktop-audio"`. |
| `src/quality.rs` | `Codec`, `Origin`, `StreamInfo`, `kbps` | Gate `StreamInfo::downloaded` (`crate::opus`) behind `feature = "desktop-codecs"`. |
| `src/stream.rs` | `Media`, `probe_feed`, parallel block HTTP buffer | Gate `TrackDecoder`, `rodio`, `mp3`, `opus`, `downloads`, `sources`, `video` behind `feature = "desktop-audio"`. |

### B. Deferred Portable / Semi-Portable Modules (Later Stages)

- `src/jam.rs` (Listen Together WebSocket relay — portable once `tokio-tungstenite` uses `rustls` on Android).
- `src/downloads.rs`, `src/m4a.rs`, `src/mp3.rs`, `src/opus.rs`, `src/audio_cache.rs`, `src/cache.rs`, `src/translate.rs`, `src/heatmap.rs`, `src/sponsorblock.rs`, `src/lastfm.rs`, `src/listenbrainz.rs`, `src/transfer/`, `src/sources.rs`.

### C. Desktop-Only Modules (Excluded from Android, Preserved in Desktop `ytm-rs`)

- **UI & Rendering:** `src/ui/*`, `src/shader.rs`, `src/backdrop.rs`, `src/renderer.rs`, `src/theme.rs`, `src/themes_site.rs`, `src/preset.rs`, `src/canvas.rs`, `src/art.rs`, `src/images.rs`, `src/bidi.rs`, `src/occluded.rs`, `src/appicon.rs`, `vendor/{epaint,souvlaki,winit}`.
- **Desktop Windowing / WebView / OS Integration:** `src/login.rs` (`tao`+`wry`), `src/turnstile.rs` (`tao`+`wry`), `src/tray.rs` (`tray-icon`+`gtk`), `src/hotkeys.rs` (`global-hotkey`), `src/media.rs` (`souvlaki`), `src/media/thumbbar.rs`, `src/discord.rs` (`discord-rich-presence`), `src/autostart.rs`, `src/awake.rs`, `src/notify.rs`, `src/open.rs`, `src/deeplink.rs`, `src/fullscreen.rs`, `src/macos.rs`, `src/dock_icon.rs`, `src/rtss.rs`, `src/update.rs`, `src/playlist_export.rs` (`rfd`).
- **Desktop Audio Output / Hardware / ML Binaries:** `src/audio.rs` & `src/audio/*` (`rodio`/`cpal`), `src/video.rs` (`openh264`), `src/ytdlp.rs` + `src/node.rs`, `src/sing/*` (`ort`), `src/recognize/*` (`cpal` loopback), `src/chromecast.rs`, `src/airplay.rs` & `src/airplay/*`, `src/destination.rs`, `src/remote.rs`, `src/hook.rs`.
- **Desktop Orchestrator:** `src/backend.rs` (remains in desktop `ytm-rs`, consuming `ytm_core` types and functions), `src/main.rs`.

---

## 3. Workspace Architecture

```
ytm-rs/
├── Cargo.toml                 # Workspace root + desktop [package] name = "ytm-rs" + [patch.crates-io]
├── PLAN.md                    # This plan
├── src/                       # Desktop app (re-exports ytm_core modules so desktop code compiles intact)
├── ytm-core/                  # New headless crate (rlib)
│   ├── Cargo.toml             # default-tls on desktop, rustls-tls on Android; optional egui-types/desktop-audio
│   ├── build.rs               # Embeds ../locales/*.ftl
│   └── src/
│       ├── lib.rs             # Re-exports portable modules + unix_ms/unix_secs + YtmClient facade
│       └── client.rs          # Coarse-grained async API: search, resolve_stream, set_auth_cookies, get_lyrics
├── ytm-android-bindings/      # UniFFI cdylib + rlib crate
│   ├── Cargo.toml             # uniffi, ytm-core (rustls), tokio, android_logger
│   └── src/lib.rs             # UniFFI interface: YtmBridge (search, resolve_stream, set_auth_cookies)
└── android/                   # Native Android Gradle project (Kotlin + Jetpack Compose + Material 3 + Media3)
    ├── LICENSE                # GPL-3.0
    ├── build.gradle.kts
    ├── settings.gradle.kts
    └── app/
        ├── build.gradle.kts
        └── src/main/
            ├── AndroidManifest.xml
            ├── jniLibs/arm64-v8a/libytm_android_bindings.so
            └── java/com/grapedjuice/ytmrs/...
```

---

## 4. Execution Stages

### Stage 1 — Core Extraction
1. Configure root `Cargo.toml` as a Cargo workspace keeping `[package] name = "ytm-rs"` and `[patch.crates-io]`.
2. Create `ytm-core` crate with `i18n`, `locale`, `model`, `vault`, `proxy`, `innertube`, `jsc`, `webmusic`, `ytmapi`, `ytm`, `lyrics`, `lyrics_cache`, `quality`, `hls`, `stream`, `client`.
3. Use `rustls-tls` on Android (`target_os = "android"` / `rustls` feature) and preserve desktop TLS (`default-tls`) + `egui-types` + `desktop-audio` features for desktop `ytm-rs`.
4. Re-export `ytm_core` modules in `src/main.rs` so desktop `ytm-rs` compiles without breaking changes.
5. Verify:
   - `cargo ndk -t arm64-v8a -p ytm-core build --release` succeeds.
   - `cargo check -p ytm-rs` succeeds.

### Stage 2 — Minimal Playback Android App
1. Create `ytm-android-bindings` using `uniffi` exposing:
   - `search(query: String) -> Result<Vec<TrackItem>, YtmError>`
   - `resolve_stream(video_id: String) -> Result<ResolvedStreamInfo, YtmError>` (`url`, `mime_type`, `user_agent`, `headers`, `expiry_secs`, `is_hls`, `duration_ms`, `bitrate_bps`)
   - `set_auth_cookies(cookie_string: String) -> Result<(), YtmError>`
2. Build `.so` via `cargo ndk -t arm64-v8a -p ytm-android-bindings build --release` and copy to `android/app/src/main/jniLibs/arm64-v8a/libytm_android_bindings.so`.
3. Generate Kotlin UniFFI bindings into `android/app/src/main/java/`.
4. Scaffold `android/` Gradle project (minSdk 26, Compose, Material 3, Media3 ExoPlayer + HLS, Coil) with a single-screen search + results list + tap-to-play player bar.
5. Build debug APK with Gradle `assembleDebug` and verify output APK path.

### Stage 3 (Proposed Next)
- Foreground `MediaSessionService` (background playback, lock screen/notification controls, Android Auto, audio focus).
- Android `WebView` Google sign-in + `CookieManager` cookie extraction + `RotateCookies` persistence in Android Keystore / EncryptedSharedPreferences.
- Home feed, Library, Queue management, and synced Karaoke Lyrics UI.
