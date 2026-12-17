# Testing Guide — ytm-rs-android (`feat/android-stage3`)

Install the latest debug APK onto your connected device:
```powershell
adb install -r "android\app\build\outputs\apk\debug\app-debug.apk"
```

---

## Task A: Foreground `MediaSessionService`
**Status:** Built & verified via ADB on `2511FPC34I` (Android 16) — `PlaybackService` promoted to foreground (`types=0x00000002`, `mediaPlayback`), channel `ytm_rs_playback`, 3 notification actions, `MediaSession` metadata + playback state transitions verified. Lock-screen hardware / headphone unplug checks require hands-on verification.

**Steps to test on your phone:**
1. Open the app fresh; if prompted on Android 13+, grant **Notifications** permission (or verify the in-app `"Allow notifications..."` banner opens the prompt / Settings when denied).
2. Search for any song (e.g. `never gonna give you up`) and tap a track.
3. Verify audio plays and a persistent media notification appears with title, artist, artwork, seek bar, **Previous**, **Play/Pause**, and **Next**.
4. Press Home and lock the screen; confirm playback continues smoothly for 30–60 seconds with the screen off.
5. Test lock-screen & notification controls: **Pause/Play**, **Seek**, **Next** (next search result), **Previous** (seeks to `0:00` if `> 3s`, else previous result), and tapping the notification card to return to `MainActivity`.
6. Plug/connect headphones and unplug/disconnect them during playback -> playback must pause automatically (`ACTION_AUDIO_BECOMING_NOISY`).
7. Start audio in another app (or receive a call) -> `YT Music` must pause/duck for audio focus.
8. Swipe the app away from Recents while paused (notification disappears cleanly) and again while playing (audio continues in background).

---

## Task B: Library and Playlists
**Status:** Built (`cargo check -p ytm-rs`, `cargo check -p ytm-core -p ytm-android-bindings`, `cargo-ndk arm64-v8a`, UniFFI Kotlin bindings, and `assembleDebug` succeeded); not yet device-tested on UI taps. Note: `cargo test -p ytm-core` currently fails in pre-existing upstream unit tests (`src/testdata/` files and desktop `Thumb::wide_uv_for` / `StreamInfo::downloaded` references).

**Steps to test on your phone:**
1. Open the bottom navigation bar and tap **Home** -> verify the temporary placeholder screen appears with quick **Search** / **Library** buttons.
2. While signed out, tap **Library** -> verify the `"Sign in to access your library"` CTA appears; tap **Sign in** and complete Google WebView login (or verify already-signed-in state persists if previously signed in).
3. Once signed in, open **Library** and check all 4 tabs: **Playlists**, **Liked**, **Albums**, **Artists**. Verify loading indicators and lists appear (and **Retry** works if offline).
4. Tap **Liked**: verify liked songs load, tap **Load more** if present to paginate, tap **Play** / **Shuffle** to play, and test removing a like via the track `⋮` menu (`Remove like`) or toggling the heart icon in the mini-player bar.
5. On **Playlists**, tap **+ New playlist**, create a test playlist, open it, add a track via `⋮ -> Add to playlist` from Search or Liked, rename it via the pencil icon (`Edit`), remove a track via `⋮ -> Remove from playlist`, and finally delete the test playlist via the trash icon (`Delete`).
6. On **Albums** and **Artists**, open an album (`Play` / `Shuffle` / `Favorite` save toggle) and an artist (`Subscribe` / `Subscribed` toggle, **Top songs**, **Albums/Singles** release cards).

---

## Task C: Queue
**Status:** Built (`cargo check -p ytm-rs`, `cargo check -p ytm-core -p ytm-android-bindings`, and `assembleDebug` succeeded); not yet device-tested on queue UI taps.

**Steps to test on your phone:**
1. Open a playlist, album, or **Liked** and tap **Play** (or **Shuffle**).
2. Tap the **Queue** button (or mini-player title/artwork area) to open the **Up Next** sheet.
3. Verify the queued tracks list highlights the currently playing track cleanly.
4. From Search or any track `⋮` menu, test **Play next** and **Add to queue**, then open **Up Next** and confirm the track was inserted right after current vs at the end.
5. Tap **Move up** / **Move down** (`↑`/`↓`) arrows, tap **Remove** (`×`), tap another queued row to jump directly (verifying lazy `ytmrs://track/<id>` stream resolution plays it smoothly), and test **Next** / **Previous** both in the mini-player and notification/lock-screen.
6. Test **Shuffle** toggle and **Repeat** cycle (**Off → All → One → Off**), plus **Clear upcoming**.

---

## Task D: Home feed
**Status:** Built (`cargo check -p ytm-rs`, `cargo check -p ytm-core -p ytm-android-bindings`, `cargo-ndk arm64-v8a`, UniFFI Kotlin bindings, and `assembleDebug` succeeded); not yet device-tested on Home UI taps.

**Steps to test on your phone:**
1. Tap the **Home** bottom navigation tab.
2. Verify personalized shelves load (e.g. **Quick picks** song rows and horizontal card shelves like **Listen again**, **Mixed for you**, **Recommended albums**, etc.).
3. Tap one of the filter chips at the top (e.g. Energize / Focus / Workout / Relax) -> verify the shelves update; tap the selected chip again to clear the filter.
4. Scroll to the bottom of Home and tap **Load more** if shown -> verify additional shelves append cleanly.
5. Tap a song row (or **Play all** on Quick picks) to play/queue songs, and tap a playlist/album/artist card to open its detail view.

---

## Task E: Synced lyrics
**Status:** Built (`cargo check -p ytm-rs`, `cargo check -p ytm-core -p ytm-android-bindings`, `cargo-ndk arm64-v8a`, UniFFI Kotlin bindings, and `assembleDebug` succeeded); not yet device-tested on lyrics UI taps.

**Steps to test on your phone:**
1. Play any popular song with lyrics (e.g. `never gonna give you up` or `bohemian rhapsody`).
2. Tap the **Lyrics** note icon in the mini-player bar.
3. Verify lyrics load and display source chips at the top when multiple providers exist (e.g. **Better Lyrics**, **Unison**, **LRCLib**, **YouTube Music**).
4. During playback, confirm the active line highlights and auto-scrolls smoothly with playback position (and word-by-word highlight appears for word-synced sources).
5. Tap any synced line to verify playback seeks directly to that line's timestamp, and switch between source chips (including plain/unsynced fallback).

---

## Task F: HLS `.m3u8` fallback
**Status:** Skipped (not started — omitted per user instruction).

---

## Task G: Additional ABIs (`armeabi-v7a`, `x86_64`)
**Status:** Skipped (omitted per user instruction — build remains `arm64-v8a`).

---

## UI Rework (YouTube Music Mobile + ytm-rs Aesthetic)
**Status:** Built (`cargo check -p ytm-rs`, `cargo check -p ytm-core -p ytm-android-bindings`, `cargo-ndk arm64-v8a`, UniFFI bindings, and `assembleDebug` passed).

**What changed & what to check on your phone:**
1. Launches on **Home** by default with deep teal-to-AMOLED dark atmospheric backdrop, red Music badge + `"Music"` header, and frosted glass mood chips (`Podcasts`, `Romance`, `Workout`, ...).
2. **Speed dial / Listen again** (`is_speed_dial`): 3×3 square tile pager with bottom-scrim titles (`>`) and page dots below.
3. **Song mixes / Quick picks**: horizontal swipeable 4-row track columns with formatted play counts (`453M plays`) and `⋮` menus.
4. **Bottom navigation**: reordered to **Home | Search | Library**, with translucent glass pills for Library sub-tabs and a rounded search bar.
5. **Slim Mini-Player + Expanded Now Playing**: top `2.dp` red progress hairline, Prev / Play-Pause / Next, and tapping the mini-player expands the full-screen **Now Playing** overlay with big artwork, seek slider, big white circle Play/Pause, Shuffle/Repeat, Like, Add to playlist, **Up next**, and **Lyrics** triggers.

---

## Privacy Hardening & Settings Page (YouTube Music + Apple Music)
**Status:** Built (`cargo check -p ytm-rs`, `cargo check -p ytm-core -p ytm-android-bindings`, `cargo-ndk arm64-v8a`, UniFFI bindings, and `assembleDebug` passed).

**Privacy guarantees verified in code:**
- `android:allowBackup="false"` in `AndroidManifest.xml` (no Google Auto Backup of local cookies/caches).
- Zero analytics, crashlytics, ad, or telemetry SDKs; `ytm::report_watchtime` is unused; search queries and video IDs removed from `logcat` info logs.
- **Private listening (Incognito)** disables sending account cookies on search, Home, and stream resolution; **External synced lyrics** toggle restricts lyrics solely to YouTube Music when off.

**Steps to test on your phone:**
1. Tap the **Settings** gear icon in the top bar (next to Search / your avatar).
2. Verify the **Privacy & Telemetry** card: toggle **Private listening (Incognito)**, **External synced lyrics**, and **Clear local caches**.
3. Under **Audio & Playback**, toggle **Sound Check** (Apple Music loudness balancing), switch **Audio codec preference** (`Auto` / `Opus` / `AAC`), test **Skip silence**, **Playback speed** (`0.75x` – `1.5x`), and **Show music videos on Home**.
4. Under **Lyrics & Appearance**, toggle **Lyrics focus blur**, **Word-by-word karaoke sync**, **Lyrics text size**, and **Pure AMOLED black canvas**, then open **Lyrics** on a playing track to preview live.
