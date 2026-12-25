# Changelog

All notable Android releases of **ytm-rs Android**.

## v0.4.2-android.33
- **Links & sharing:** Added `DeepLinkRouter` / `YtmLinkParser` and Android intent filters (`ACTION_VIEW` and `ACTION_SEND` `text/plain`) to open `music.youtube.com`, `youtube.com`, and `youtu.be` song, album (`MPREb_` / `OLAK5uy_`), playlist, and artist links directly in the app, including links shared from other apps.
- **Listening history (device-only):** Added `ListeningHistoryStore` (`listening_history.json`) and **Library → History** with **Recently Played**, **Top Songs**, **Top Artists**, and a **Monthly Recap** card (skipped in Incognito mode), plus **Clear history**.
- **Home screen widget & app shortcuts:** Added `NowPlayingWidgetProvider` (cover art, title, artist, previous/play-pause/next controls) and static launcher app shortcuts for **Liked Songs** and **Downloads**.
- **Collapsible Settings UI:** Converted every Settings category into a clean, YouTube Music–style collapsible dropdown card with snappy expand/collapse animations.
- **Backup & restore:** Export and import settings, Home 3D CD deck, and listening history as JSON (`BackupRestoreManager`) without ever including cookies or login tokens.
- **Optional ListenBrainz scrobbling:** Off by default, paused in Incognito, token stored locally and never included in backups or logs, with `playing_now`, `single` scrobbling, and token validation.
- **Light theme, Material You & responsive layout:** Added `Dark` / `Light` / `System` theme selector, Android 12+ Material You dynamic color, and a left-hand `NavigationRail` on tablet and landscape widths (`screenWidthDp >= 600`).
- **Accessibility & CI:** Added string resources, TalkBack labels, large-font ellipsis guards, unit tests (`YtmLinkParserTest`, `ListeningHistoryTest`, `BackupRestoreTest`, `ListenBrainzTest`, `JamProtocolTest`, `LyricsRomanizerTest`, `PlaylistImporterTest`), and `.github/workflows/android-ci.yml`.
- **Clean single-player playback:** Removed experimental AutoMix and Crossfade for reliable gapless/standard playback.

## v0.4.2-android.29
- **Fixed Jam chat bubble alignment glitch:** your own messages now use a stable per-session `chatClientId` and explicit `isMine` flag (plus duplicate-ID guard), so your messages always stay right-aligned with ruby gradient + double checkmarks even if the Jam WebSocket reconnects or assigns a new `youId`.
- **Polished Jam & Chat UI:** responsive sheet height (`fillMaxHeight(0.68f)` + `imePadding`), compact header with live green connection dot + close button, sleek **Room | Chat** segmented control, snug `IntrinsicSize.Max` WhatsApp-style bubbles with grouped consecutive messages, colored initial avatars for friends, pulsing 3-dot typing indicator bubble, floating scroll-to-bottom chevron button, and cleaner borderless composer.

## v0.4.2-android.28
- **Ephemeral E2E-encrypted Jam chat (WhatsApp-style, RAM-only):**
  - Added **Room / Chat** tabs inside the Jam sheet with a live unread message badge on both the Chat tab and the top-bar Jam icon.
  - Messages, replies, reactions, and typing indicators are **AES-256-GCM encrypted** using a room-code-derived key (sent over an opaque SHA-256 topic with `Cache: no`).
  - **Zero storage:** never written to SharedPreferences, SQLite, files, or logs; automatically purged from RAM **1 hour** after sending and wiped instantly when leaving/ending Jam or closing the app.
  - WhatsApp-style bubbles (yours right, friends left with colored names), timestamps + tick, **Reply** (long-press or tap), **Emoji quick-reactions** (`❤️`, `🔥`, `😂`, `👍`, `😮`, `🎵`), and live **typing indicator**.
- **Fixed unexpected host handoff in Jam:** removed conflicting OkHttp binary WebSocket `.pingInterval(25s)` frames (keeping only app-level text `"ping"` matching Cloudflare's auto-response pair) and guarded `joinJam` so opening your own room link focuses the Jam sheet instead of reconnecting and triggering host handoff.

## v0.4.2-android.27
- **Fixed Jam `malformed state` error:** the relay server strictly requires `"by"` to always be a JSON object (`{}`) on every `state` frame; `JamClient.sendState` now always includes `"by"` and `"owner"` and filters/clamps `vid`/`index`/`queue` strictly before sending.
- **Direct in-app Jam invite links:** changed shared invite URLs to `ytmrs://jam?c=CODE` (opens directly into ytm-rs Android and auto-joins the room instead of redirecting to `aerimusic.app`), and added an `aerimusic.app/jam` intent filter so even existing web links open in our app.
- **Full-bleed Ambilight glow:** moved the blurred album-art Ambilight layer from behind the padded cover art box to the **full Now Playing screen** with a smooth vertical readability scrim (eliminates the clipped square rectangle).
- Removed accidentally committed `.kotlin/errors/` log file.

## v0.4.2-android.26
- **Jam (listen together):** added a Jam button right beside the Profile button in the top bar (shows a live green dot when connected).
- Host a room with a generated **6-character alphanumeric code** (`ABCDEFGHJKMNPQRSTUVWXYZ23456789`) and a **shareable invite link** (with Copy code & Share link buttons plus deep-link intent filters for `ytmrs://jam?c=...` and `https://grapedjuice.github.io/ytm-rs/jam/?c=...`).
- Join by typing/pasting a 6-character code, Morphe `JM` code, or invite link.
- Real-time playback, queue, and drift sync (`2.5s` threshold + RTT-filtered clock offset + 4s host tick heartbeat) over the stateless relay (`wss://ytm-rs-jam.grapedjuice.workers.dev`) — zero audio, cookies, or auth tokens leave your device.
- Host toggles for **Guests can control playback** and **Guests can add songs**, live listener list, and End/Leave jam (keeps music playing locally).
- **Privacy-first optimizations:**
  - **Shared `OkHttpClient` pool** (`YtmApplication.sharedHttpClient`) reused across Coil, ExoPlayer, and Jam for fewer threads and faster TLS reuse.
  - **30s RAM back-buffer** (`DefaultLoadControl.setBackBuffer`) so swiping back on the timeline replays straight from memory with zero extra data.
  - **Low-memory cache trimming** (`onTrimMemory` / `onLowMemory`) to trim Coil & audio chunk RAM caches so background playback stays alive longer.
  - **Offline Library Albums & Artists caches** (`library_albums_cache.json`, `library_artists_cache.json`) for instant cold-boot Library & CD deck loading.
  - **Bounded LRU pruning** on the local lyrics translation cache (`150` files max, cleared via **Settings → Clear local caches**).
  - **Short-TTL Search suggestions cache** (`40` queries / `2 min` in memory) to skip duplicate requests when backspacing.
  - **On-device Sleep Timer** (`15m`, `30m`, `45m`, `60m`, `End of song`) in **Settings → Audio & Playback** with a smooth 10-second volume fade-out.
  - **Shared `OkHttpClient` in `LyricsTranslator.kt`** (replaces `HttpURLConnection`).
  - **Compose `@Immutable` annotations** on hot state models (`AppSettings`, `HomeCdPlaylist`, `JamUiState`, `LyricsEnhancements`, `DynamicGradientPalette`).
  - **Cache storage breakdown & selective clear** (`Audio chunks`, `Album artwork`, `Lyrics translations`) in **Settings → Privacy & Caches**.
  - **Battery-friendly Jam heartbeat** (`4s` while playing, `20s` when paused).
  - **Unplayable track auto-skip safeguard** (up to 3 consecutive skips inside a queue after HLS fallback fails).
  - **Low-RAM Gradle defaults** (`kotlin.compiler.execution.strategy=in-process`, `-XX:MaxMetaspaceSize=448m`, `-XX:+UseSerialGC`).
- **Native Ambilight glow toggle** (inspired by `youtube-ambilight`): toggle on/off with **Subtle / Medium / Vivid** intensity under **Settings → Lyrics & Appearance**. Projects real edge-matched blurred album art diffusion behind the **Now Playing** cover art on Android 12+ (`BlurredEdgeTreatment.Unbounded`), with a layered radial-gradient fallback on Android 8–11.

## v0.4.2-android.25
- **Albums in the Home 3D CD carousel:** added **Playlists / Albums** tabs inside the `+` **Add to CD deck** picker sheet so saved albums can be added, reordered, and removed alongside playlists.
- Persists `isAlbum` on `HomeCdPlaylist` (backwards-compatible with existing saved playlists), opens the album page when tapping an album CD case, and plays the album via `bridge.album(id)` when tapping the bottom-left Play button.

## v0.4.2-android.24
- **Persisted sorting across Library & Downloads:**
  - **Library → Playlists:** sort by `Date added / Default`, `Title (A–Z)`, `Title (Z–A)`, `Most tracks`, or `Fewest tracks`.
  - **Library → Albums:** sort by `Date added / Default`, `Title (A–Z)`, `Title (Z–A)`, `Artist (A–Z)`, `Year (Newest)`, or `Year (Oldest)`.
  - **Library → Artists:** sort by `Date added / Default`, `Title (A–Z)`, or `Title (Z–A)`.
  - **Library → Liked & Playlist/Album detail pages:** sort by `Date added (Newest)`, `Date added (Oldest)`, `Title (A–Z)`, `Title (Z–A)`, `Artist (A–Z)`, `Duration (Shortest)`, or `Duration (Longest)` — playback follows the sorted order.
  - **Library → Downloads:** sort `Artists` (`Default`, `A–Z`, `Z–A`, `Most/Fewest tracks`), `Playlists` (`Newest/Oldest`, `A–Z`, `Z–A`, `Most/Fewest tracks`), `Songs` (`Newest/Oldest`, `A–Z`, `Z–A`, `Artist`, `Shortest/Longest duration`), and downloaded artist/playlist detail pages.

## v0.4.2-android.23
- **Real Add Album / Playlist to Library button (replaces broken heart button):**
  - Replaced the ambiguous top-bar heart icon on album/playlist pages with a `LibraryAdd` / `LibraryAddCheck` icon and added a prominent **"Add album to library"** / **"Add playlist to library"** pill button (switching to **"Album in library"** / **"Playlist in library"** when saved) for saving entire albums and community playlists directly to your YouTube Music account (not creating a new playlist).
  - Fixed saving community playlists by stripping `VL` / `MPSP` ID prefixes before calling `bridge.saveCollection(...)`.
  - Fixed saved state so it checks your loaded Library albums/playlists instead of resetting to unsaved every time, shows a loading spinner while saving, reverts cleanly on error, displays instant Toast confirmation/error messages, and refreshes Library immediately on success.
- **Swipe to skip songs:** swipe left/right on the **Mini Player** bar, **Now Playing** cover art, or **Lyrics** overlay header/body to skip to the next/previous track (with smooth slide + spring animation and haptic feedback; lyrics reload automatically for the new track).
- **Swipeable timeline scrubbing (Mini Player, Now Playing & Lyrics):** added a `20.dp` touch target on the Mini Player progress bar and a shared `SwipeSeekTimeline` on Now Playing and Lyrics. Swiping left/right anywhere along the timeline seeks **relatively** (`~5s` per `30dp`) with live `±Xs` preview (and inline timestamp readout in the Mini Player), dragging the thumb scrubs absolutely across the song, and tapping jumps directly to that timestamp.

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
