# CLAUDE.md — ytm-rs-android

Android port of [grapedjuice/ytm-rs](https://github.com/grapedjuice/ytm-rs) (`GPL-3.0-only`).

## Architecture

Cargo workspace at repo root (`edition = "2024"`):
- `ytm-core/` — Headless Rust library crate (`ytmapi`, `ytm`, `innertube`, `webmusic`, `jsc`, `hls`, `lyrics`, `lyrics_cache`, `model`, `proxy`, `quality`, `stream`, `vault`, `fs_cache`, `locale`, `i18n`, plus `client::YtmClient`). Uses `rustls-tls` and `rquickjs` bindgen on `target_os = "android"`.
- `ytm-android-bindings/` — UniFFI `cdylib` (`YtmBridge` + `uniffi-bindgen` binary) owning a Tokio runtime, `Arc<YtmClient>`, and a 10-minute background `maintain_session` (`RotateCookies`) loop.
- `android/` — Android Studio Gradle project (`com.grapedjuice.ytmrs`, `minSdk = 26`, `compileSdk = 36`, `targetSdk = 36`): Kotlin, Jetpack Compose, Material 3, Media3 ExoPlayer + `OkHttpDataSource` + `DefaultDataSource`, Coil, UniFFI.
- `assets/ejs/` & `locales/` — Solver JS and localization `.ftl` files embedded by `ytm-core`.

## Build & Verification Commands (Windows PowerShell)

### 1. Rust checks
```powershell
cargo check -p ytm-core
cargo check -p ytm-android-bindings
```

### 2. Android native `.so` (`arm64-v8a`)
```powershell
$env:ANDROID_HOME = "$env:LOCALAPPDATA\Android\Sdk"
$env:ANDROID_NDK_HOME = "$env:LOCALAPPDATA\Android\Sdk\ndk\29.0.14206865"
$bin = "$env:ANDROID_NDK_HOME\toolchains\llvm\prebuilt\windows-x86_64\bin"
$env:PATH = "$bin;$env:PATH"
$env:LIBCLANG_PATH = $bin
$env:BINDGEN_EXTRA_CLANG_ARGS_aarch64_linux_android = "--sysroot=$($env:ANDROID_NDK_HOME -replace '\\','/')/toolchains/llvm/prebuilt/windows-x86_64/sysroot"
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
- **FFI safety:** Never use `.unwrap()` in `ytm-android-bindings` or let panics cross FFI. Never name a `YtmError` variant field `message` (collides with Kotlin `Throwable.message`).
- **No secrets:** Never log, print, or commit cookies, `SAPISID`, or auth tokens.
- **License:** Respect `GPL-3.0-only` and credit `grapedjuice/ytm-rs`.
