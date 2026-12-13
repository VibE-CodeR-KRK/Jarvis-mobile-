# PALM

**The Power of AI in Your Palm** — a private, offline-first Android AI assistant built with Kotlin, Jetpack Compose, Material 3, Room SQLite (FTS4), and native `llama.cpp` JNI bindings.

**Official Website:** [https://palm-site-tau.vercel.app/](https://palm-site-tau.vercel.app/)

Primary reference device: **Xiaomi Mi 10T (Snapdragon 865, 8 GB physical LPDDR5 RAM, Android 12 MIUI)**.

> **Migration Note:** PALM evolved directly from `JARVIS Mobile`. To preserve in-place upgrades, existing local databases, and native ABI compatibility, the internal `applicationId`, `namespace`, Room database name/schema, native library name, JNI signatures, storage path, and signing configuration are intentionally preserved (see [Compatibility Invariants](#compatibility-invariants)).

---

## PALM in Action

PALM brings private, offline-first AI to Android, with local model support, chat, memory and agent capabilities.

---

## Feature & Release Status (PALM V1)

| Capability | Status | Details |
| --- | --- | --- |
| **Core Architecture & Telemetry** | **Implemented** | `JarvisApplication`, `MemoryPressureObserver` (`onTrimMemory`), live `HardwareTelemetryProvider` (`ActivityManager.MemoryInfo` physical RAM only, `PowerManager` thermal status, `BatteryManager` temperature, `StatFs`), `allowBackup="false"`, backup exclusions. |
| **Model Storage & Verified Downloads** | **Implemented** | App-private `filesDir/models/`, `ResumableModelDownloader` (`OkHttp` HTTP `Range` resume, HTTPS-only + redirect-downgrade protection, GGUF header/architecture validation, exact byte + SHA-256 verification), `ModelDownloadService` (`dataSync`), SAF `OpenDocument` `.gguf` import, `StatFs` 1 GiB safety margin preflight. |
| **Local Chat & Room Persistence** | **Implemented** | Room v2 (`jarvis_local.db`, exported schema `2.json`, `MIGRATION_1_2`) with FTS4 search, individual thread deletion, and full local wipe. |
| **Offline Voice (STT / TTS)** | **Implemented (OS-dependent)** | Runtime `RECORD_AUDIO`, Android 12+ `SpeechRecognizer.createOnDeviceSpeechRecognizer`, and offline-only `TextToSpeech` (`!isNetworkConnectionRequired`). Cloud STT fallback is blocked. Wake-word detection is not bundled. |
| **Screen Understanding (View-Only)** | **Implemented (Per-session consent)** | Single-frame Android `MediaProjection` via `ScreenCaptureService` (`FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION`) with explicit consent, visible active notification **with Stop action**, in-app **Stop Sharing** button, `FLAG_SECURE` blank-frame detection, and immediate projection/bitmap teardown. No taps, swipes, typing, or uploads. |
| **`llama.cpp` Native Runtime** | **Experimental (NDK build required)** | Kotlin + JNI + CMake (`app/src/main/cpp/llama_jni.cpp`, `CMakeLists.txt`) targeting `ggml-org/llama.cpp` at tag `b5400`. When `libjarvis_llama.so` is absent, PALM reports it honestly with zero simulated fallback. |
| **Light & Dark Themes + Adaptive Icon** | **Implemented** | Deep charcoal/navy foundation (`#0B1117` / `#111822` / `#16202C`) with restrained teal-green accent (`#2DB5A3` dark / `#0F766E` light), matching light palette, custom palm-and-AI-core adaptive launcher icon and 5-density mipmaps. |
| **Online Search** | **Planned (Opt-in only)** | Not implemented in V1. Offline-only mode defaults to `true`. |
| **PDF / Document Selection Q&A** | **Planned** | Not implemented in V1. Future scope will be strictly limited to user-selected documents with zero broad storage permissions. |
| **Persistent AI Memory Auto-Injection** | **Deferred** | Defaults `OFF` in Chat (`injectMemoryContext = false`) until full inspect, edit, export, and delete controls are finalized. Existing local notes remain on-device in Room. |
| **LiteRT-LM Backend (`.task` / `.tflite`)** | **Deferred** | Isolated behind `LocalInferenceRuntime` (`RuntimeBackend.LITERT_LM`). `.task` models are blocked cleanly until a future release. |
| **Accessibility-Based Device Control** | **Removed / Deferred Post-V1** | `BIND_ACCESSIBILITY_SERVICE` removed from `AndroidManifest.xml`, `jarvis_accessibility_config.xml` deleted, `clickNodeByText` removed, and UI controls removed. V1 performs zero automated taps, swipes, typing, or silent UI scraping. |

---

## Supported Model Catalogue

PALM enriches catalog entries with architecture, license, source model-card link, and device compatibility notes via a Kotlin domain overlay keyed by model ID (no Room schema migration required). **No fabricated URLs, checksums, or pre-installed flags are shipped**—users provide a verified HTTPS URL + 64-char SHA-256 checksum or import a local `.gguf` via Android SAF.

| Model | Arch | Format | Quant | Disk Size | Est. RAM | License | Source | Mi 10T (8 GB) Fit |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| Qwen 2.5 1.5B Instruct | `qwen2` | GGUF | `Q4_K_M` | ~1.05 GB | ~1.45 GB | Apache-2.0 | [Model Card](https://huggingface.co/Qwen/Qwen2.5-1.5B-Instruct) | Recommended V1 baseline |
| Qwen 2.5 3B Instruct | `qwen2` | GGUF | `Q4_K_M` | ~1.98 GB | ~2.55 GB | Qwen Research | [Model Card](https://huggingface.co/Qwen/Qwen2.5-3B-Instruct) | Compatible (close heavy apps) |
| Phi-3.5 Mini Instruct | `phi3` | GGUF | `Q4_K_M` | ~2.39 GB | ~3.10 GB | MIT | [Model Card](https://huggingface.co/microsoft/Phi-3.5-mini-instruct) | Tight (keep `n_ctx <= 4096`) |
| Gemma 2 2B IT | `gemma2` | `.task` | `INT4` | ~1.45 GB | ~1.95 GB | Gemma Terms | [Model Card](https://huggingface.co/google/gemma-2-2b-it) | Deferred (`LiteRT-LM`) |
| Qwen 2.5 7B Instruct | `qwen2` | GGUF | `Q4_K_M` | ~4.68 GB | ~5.85 GB | Apache-2.0 | [Model Card](https://huggingface.co/Qwen/Qwen2.5-7B-Instruct) | Exceeds 3.8 GB RAM cap |

*Physical RAM only:* `HardwareTelemetryProvider` and `LocalModelSpec.evaluateRamFit` strictly read `ActivityManager.MemoryInfo.availMem` and `totalMem`. Virtual RAM / MIUI Memory Extension swap is never counted as physical headroom.

---

## Compatibility Invariants

Do **not** alter the following when updating PALM releases so existing users can upgrade in place without losing data or breaking signatures:

- `applicationId`: `com.aistudio.jarvismobile.qrxkvn`
- `namespace`: `com.example`
- Room database name & version: `jarvis_local.db` (version `2`, exported schema preserved)
- Native library & JNI bindings: `libjarvis_llama.so`
- Model storage path: `filesDir/models/`
- Preference keys inside `MemoryRepository`
- Existing `signingConfigs` in `app/build.gradle.kts` (do not create a new signing key)

---

## Native `llama.cpp` Build Instructions

`app/src/main/cpp/llama_jni.cpp` targets **`ggml-org/llama.cpp` @ tag `b5400`** (`llama_model_get_vocab`, `llama_tokenize`, `llama_kv_self_clear`, `llama_sampler_chain_init`, `llama_sampler_reset`, `llama_n_ctx`).

Required toolchain:
- **Android NDK:** `r27c` (`27.2.12479018`) or compatible NDK r27+ (`ANDROID_STL=c++_shared`)
- **CMake:** `3.22.1+`
- **JDK:** **Temurin JDK 21** (required for Robolectric 4.16.1 + Android SDK 36 tests)

```bash
git submodule add https://github.com/ggml-org/llama.cpp third_party/llama.cpp
git -C third_party/llama.cpp fetch --tags
git -C third_party/llama.cpp checkout b5400
./gradlew :app:assembleDebug -PenableNativeLlama=true
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

---

## GitHub Actions CI Status (`mobile-build`)

Upstream `mobile-build` already configures both fixes in `.github/workflows/android-native-apk.yml`:
- **Commit `20ed2bf`:** Sets `temurin` **Java 21** (required by Robolectric 4.16.1 for `@Config(sdk = [36])`; SDK 36 throws `UnsupportedOperationException` at `DefaultSdkProvider.java:170` on JDK 17).
- **Commit `609475e`:** Adds `if: always()` on the APK upload step so `app-debug.apk` is still uploaded if unit tests fail.

Remaining optional CI updates (not modified by this workspace package):
- Rename artifact labels from `jarvis-mobile-arm64-native-debug` / `jarvis-mobile-debug` to `palm-arm64-native-debug` / `palm-debug` once validated.
- Consider storing a stable debug keystore in GitHub Actions secrets instead of regenerating an ephemeral keystore on every CI run (so testers can update in place without uninstalling).

---

## Security & Privacy Summary

- `android:allowBackup="false"`, `android:usesCleartextTraffic="false"`, and backup exclusions.
- Offline-Only Mode defaults to `true`; enabling it immediately cancels active transfers.
- Downloads enforce HTTPS-only URLs, block HTTP downgrade redirects, stage into `.part` files, and verify GGUF headers, exact byte size, and SHA-256 checksums before promotion.
- Zero `BIND_ACCESSIBILITY_SERVICE` permission in V1; screen capture is strictly view-only per-session `MediaProjection` with Stop controls and immediate bitmap disposal.
- No conversations, files, or screen frames are uploaded without explicit future opt-in user action.

---

## Testing

```bash
./gradlew :app:testDebugUnitTest \
  --tests "com.example.ExampleUnitTest" \
  --tests "com.example.JarvisArchitectureTest" \
  --tests "com.example.GgufHeaderReaderTest" \
  --tests "com.example.LlamaCppRuntimeAndLifecycleTest" \
  --tests "com.example.ResumableModelDownloaderTest"
```

With JDK 21 and Maven access (or cached Robolectric Android SDK 36 jars):

```bash
./gradlew :app:testDebugUnitTest --tests "com.example.ExampleRobolectricTest"
```

---

## Phase F Proposal: Repository Rename (Not Performed)

After validating the `mobile-build` CI build, native `libjarvis_llama.so` packaging, and physical device testing on the Xiaomi Mi 10T, consider renaming the GitHub repository from `Jarvis-mobile-` to `PALM` (GitHub automatically redirects old repository URLs, and update submodule/badge URLs in docs afterwards). Do **not** change `applicationId` or signing keys.
