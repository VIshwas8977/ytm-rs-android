# Changelog

All notable Android releases of **ytm-rs Android**.

## v0.4.2-android.22
- **Lyrics translations (lyrics only):** exposes studio English translations from `ytm-core` (TTML / NetEase) and falls back to cookie-free, disk-cached MyMemory translation (`api.mymemory.translated.net`) for Bengali, Japanese, Korean, Hindi, Arabic, Cyrillic, Thai, and other non-Latin scripts. Never translates song titles.
- **Japanese & Korean romanization:** exposes studio romanizations from `ytm-core` and adds an offline deterministic Hangul (Revised Romanization) and Hiragana/Katakana (Hepburn) romanizer in `LyricsTranslator.kt` so Japanese and Korean lyrics can be sung in English letters.
- **Lyrics Settings toggles:** added **"Translate non-English lyrics"** and **"Romanize Japanese & Korean lyrics"** under **Settings → Lyrics & Appearance**.

## v0.4.2-android.21
- **Auto-queue similar songs in Up Next:** playing a single song (e.g. from Search results or live search suggestions) now starts playback immediately and automatically fetches similar YouTube Music Radio songs via `bridge.startMix(track.id, null)` to populate **Up Next**.
- **Dismissable notification permission banner:** added a persisted `X` dismiss button on the `"Allow notifications for lock-screen & background controls"` banner.

## v0.4.2-android.20
- **Fixed Downloads swipe-back bug:** swiping back inside a downloaded playlist or artist now returns to the **Downloads** list instead of closing the app (`BackHandler` in `LibraryScreens.kt`).
- **Built-in Equalizer & Bass Boost** (`EqualizerSheet.kt` + `PlaybackAudioFx` bound to ExoPlayer's `audioSessionId`, accessible from **Settings → Audio & Playback**).
- **Adaptive chunk lookahead:** 3 lookahead blocks on Wi-Fi/unmetered vs 1 on metered cellular (`GooglevideoRangedDataSource.kt`).
- **Lifecycle-aware position polling:** pauses the 350ms position polling loop when backgrounded (`onStop`) or paused.
- **Resume interrupted playlist banner** in **Library → Downloads** wired to `DownloadsStore.hasPendingPlaylistDownload` / `resumePendingPlaylistDownload`.
- **Single-fetch WebP→JPEG cover normalization** for playlist `lofty` metadata tagging.
- **Extracted `LoginDialog.kt`** from `MainActivity.kt` and switched Rust release profile to `opt-level = "s"` (already `strip = true`).

## v0.4.2-android.19
- **R8-minified, resource-shrunk release APK** (`isMinifyEnabled = true`, `isShrinkResources = true`) with full UniFFI/JNA/Media3/OkHttp/Coil ProGuard rules (keeps existing OTA signing key for seamless upgrades).
- **200 MB on-disk LRU audio chunk cache** (`cacheDir/audio_chunks`) + **superseded prefetch cancellation** when skipping tracks rapidly.
- **Cached dynamic song gradient palettes** (`LruCache(128)`) + **shared Coil ImageLoader** (20% RAM + 150 MB disk cache) and **sized thumbnail requests** (`144px` rows / `480px` tiles).
- **Offline Library Playlists cache** (`library_playlists_cache.json`) for instant Library & CD deck picker startup even offline.
- **Opt-in "Restore last song on launch"** toggle in Settings (off by default).
- **Embedded audio metadata & cover art tagging** (`lofty` in `ytm-core`) for downloaded `.m4a` / `.aac` / `.opus` / `.flac` files.
- **Resumable playlist download queue persistence** (`pending_playlist_download.json`).
- **Scrubbed in-app debug log export** in **Settings → Account & About** (strips cookies, `SAPISID`, and signed `googlevideo.com` URLs).
- **Refactored `MainActivity.kt`:** extracted `SearchScreen.kt` and `UpdatePromptDialog.kt`, and resolved the redundant condition warning.

## v0.4.2-android.18
- Cleared Search query, suggestions, and results when switching away from the Search tab.
- Added silent cold-boot update check with an in-app **Update available** dialog.
- Updated `README.md` to link directly to the `.apk` release asset.

## v0.4.2-android.16
- Added live type-ahead YouTube Music search suggestions (`music/get_search_suggestions`).

## v0.4.2-android.15
- Made artist name clickable on Now Playing (with artist search fallback).

## v0.4.2-android.14
- Added Settings toggle to switch Home between 3D CD carousel and YouTube Music recommendations feed.

## v0.4.2-android.13
- Added HLS itag 234 playback & download fallbacks, `iOS Producer` download fallback, strict chunk-length validation, `Range:` header fallback, emoji/SAF-safe folder sanitization, and real error reporting.

## v0.4.2-android.12
- Fixed Home 3D CD carousel `IndexOutOfBoundsException` crash when adding/toggling playlists.
