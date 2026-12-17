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
