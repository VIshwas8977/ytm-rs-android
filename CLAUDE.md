# CLAUDE.md — ytm-rs-android

Android port of [grapedjuice/ytm-rs](https://github.com/grapedjuice/ytm-rs) (v0.4.2, `GPL-3.0-only`).

## Architecture

Cargo workspace at repo root (`edition = "2024"`):
- `ytm-core/` — Headless Rust library crate (`ytmapi`, `ytm`, `innertube`, `webmusic`, `jsc`, `hls`, `lyrics`, `lyrics_cache`, `model`, `proxy`, `quality`, `stream`, `vault`, `fs_cache`, `locale`, `i18n`, plus `client::YtmClient`). Uses `rustls-tls` and `rquickjs` bindgen on `target_os = "android"`.
- `ytm-android-bindings/` — UniFFI `cdylib` (`YtmBridge` + `uniffi-bindgen` binary) owning a Tokio runtime, `Arc<YtmClient>`, and a 10-minute background `maintain_session` (`RotateCookies`) loop.
- `.` (`ytm-rs`) — Desktop egui/eframe client depending on `ytm-core`. Must keep building at all times.
- `android/` — Android Studio Gradle project (`com.grapedjuice.ytmrs`, `minSdk = 26`, `compileSdk = 36`, `targetSdk = 36`): Kotlin, Jetpack Compose, Material 3, Media3 ExoPlayer + `OkHttpDataSource`, Coil, UniFFI.

## Build & Verification Commands (Windows PowerShell)

### 1. Rust checks (desktop & core)
```powershell
cargo check -p ytm-rs
cargo test -p ytm-core
```

### 2. Android native `.so` (`arm64-v8a`)
Root `Cargo.toml` sets `[profile.release] lto = "fat"` and `strip = true`. On rustc 1.97.1, `lto = "fat"` triggers an LTO stub error for `aarch64-linux-android` `cdylib`, so override it via env var:
```powershell
$env:ANDROID_HOME = "$env:LOCALAPPDATA\Android\Sdk"
$env:ANDROID_NDK_HOME = "$env:LOCALAPPDATA\Android\Sdk\ndk\29.0.14206865"
$bin = "$env:ANDROID_NDK_HOME\toolchains\llvm\prebuilt\windows-x86_64\bin"
$env:PATH = "$bin;$env:PATH"
$env:LIBCLANG_PATH = $bin
$env:BINDGEN_EXTRA_CLANG_ARGS_aarch64_linux_android = "--sysroot=$($env:ANDROID_NDK_HOME -replace '\\','/')/toolchains/llvm/prebuilt/windows-x86_64/sysroot"
$env:CARGO_PROFILE_RELEASE_LTO = "false"
cargo ndk -t arm64-v8a -o android/app/src/main/jniLibs build --release -p ytm-android-bindings
```

### 3. UniFFI Kotlin bindings
Because release `strip = true` strips `UNIFFI_META` from the `.so`, generate Kotlin bindings from the unstripped host debug `.dll`:
```powershell
cargo build -p ytm-android-bindings
.\target\debug\uniffi-bindgen.exe generate --library target/debug/ytm_android_bindings.dll --language kotlin --out-dir android/app/src/main/java
```

### 4. Android Debug APK
Memory limits in `android/gradle.properties` avoid JVM C2 OOM on this host; keep `--no-daemon --max-workers=1`:
```powershell
cd android
.\gradlew.bat assembleDebug --no-daemon --max-workers=1
```
Output: `android/app/build/outputs/apk/debug/app-debug.apk`.

## Project Rules
- **Reuse `ytm-core`:** Add coarse, async-friendly facade methods on `YtmClient` backed by existing `ytm`, `innertube`, `hls`, `lyrics`, and `lyrics_cache` logic rather than reimplementing YouTube Music parsing in Kotlin.
- **Keep desktop green:** Run `cargo check -p ytm-rs` and `cargo test -p ytm-core` after every Rust edit.
- **FFI safety:** Never use `.unwrap()` in `ytm-android-bindings` or let panics cross FFI. Never name a `YtmError` variant field `message` (collides with Kotlin `Throwable.message`).
- **No secrets:** Never log, print, or commit cookies, `SAPISID`, or auth tokens.
- **Git workflow:** Work on a feature branch (not `main`), commit after each verified task, and never start the next task before the current one builds cleanly.
- **License:** Respect `GPL-3.0-only` and credit `grapedjuice/ytm-rs`.
