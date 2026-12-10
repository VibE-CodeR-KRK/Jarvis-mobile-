# JARVIS Mobile

Local-first, offline-capable Android AI assistant built with Kotlin, Jetpack Compose, Material 3, Room SQLite (FTS4), and native `llama.cpp` JNI bindings, designed with **Xiaomi Mi 10T (Snapdragon 865, 8 GB physical LPDDR5 RAM, Android 12 MIUI)** as the primary hardware target.

## Architectural Status

| Subsystem | Implementation Status | Notes |
| --- | --- | --- |
| **Core Architecture & Telemetry (P0)** | Implemented | `JarvisApplication`, `MemoryPressureObserver` (`ComponentCallbacks2.onTrimMemory`), live `HardwareTelemetryProvider` (`ActivityManager.MemoryInfo` physical RAM only, `PowerManager` thermal status, `BatteryManager` temperature, `StatFs`), `allowBackup="false"`, backup exclusions for DB/models/prefs. |
| **Model Storage & Downloads (P1)** | Implemented | App-private `filesDir/models/` storage, `InstalledModelEntity`, `ResumableModelDownloader` (`OkHttp` `Range` resume, HTTPS-only + redirect-downgrade protection, GGUF header & architecture validation, exact byte & SHA-256 verification), `ModelDownloadService` (`dataSync` foreground service), Android SAF `OpenDocument` `.gguf` import using the same GGUF validation rules, `StatFs` 1 GiB safety margin preflight, cancel & delete. |
| **llama.cpp Native Runtime (P3)** | Kotlin + JNI + CMake Implemented; NDK Build Pending in Container | `GgufHeaderReader`, `LlamaCppBridge`, `LlamaCppInferenceRuntime`, `RuntimeManager` (cancellation, idle auto-unload, physical RAM limit, thermal throttling), `app/src/main/cpp/CMakeLists.txt`, `llama_jni.cpp`. Missing `libjarvis_llama.so` is surfaced explicitly with zero simulated fallback. |
| **LiteRT-LM Backend (P2)** | Deferred | Kept isolated behind `LocalInferenceRuntime` (`RuntimeBackend.LITERT_LM`). `.task`/`.tflite` models are blocked cleanly until P2. |
| **Local Memory & Audits (P4)** | Implemented | Room v2 (`jarvis_local.db`, exported schema `app/schemas/.../2.json`, `MIGRATION_1_2`) with `messages_fts` and `memory_facts_fts` FTS4 virtual tables, query sanitization, relevant fact retrieval, and persistent `AgentAuditEntity` logs. |
| **Offline Voice (P5)** | Implemented (OS-dependent) | Runtime `RECORD_AUDIO` request, Android 12+ `SpeechRecognizer.createOnDeviceSpeechRecognizer` fallback-checked, and `TextToSpeech` voice selection constrained strictly to non-network (`!isNetworkConnectionRequired`) voices. Wake-word detection is not bundled. |
| **Screen Intelligence (P6)** | Implemented (Device consent required) | `MediaProjectionManager` per-session OS consent, `ScreenCaptureService` (`FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION`), single-frame `ImageReader` capture with 5s timeout + error recovery, `FLAG_SECURE` zero-luma detection, and immediate `VirtualDisplay`/projection teardown. |
| **Android Agent & Accessibility (P7)** | Implemented (User settings opt-in) | `JarvisAccessibilityService` (`BIND_ACCESSIBILITY_SERVICE`), `isPassword` node filtering, protected system/permission/installer/MIUI security package exclusions, `<queries>` launcher intent resolution, and confirmation gate (`requireAgentConfirmation`) before launching external apps. |

## Hardware Constraints (Xiaomi Mi 10T)

- **Physical RAM Only:** `HardwareTelemetryProvider` and `LocalModelSpec.evaluateRamFit` evaluate `ActivityManager.MemoryInfo.availMem` and `totalMem` strictly—virtual RAM / MIUI Memory Extension swap is never counted toward model RAM headroom.
- **Configurable RAM Cap:** `maxModelRamMb` defaults to `3800 MB` (tunable in Settings) with a `600 MB` runtime safety margin so 1.5B–3B `Q4_K_M` GGUF models run safely while 7B models are blocked before `mmap` exhaustion or LMK kills.
- **CPU Baseline First:** `app/build.gradle.kts` configures `arm64-v8a` with `-march=armv8.2-a+dotprod+fp16` (`GGML_OPENMP=OFF`, `GGML_LLAMAFILE=OFF`) as a reproducible CPU baseline before any Adreno 650 OpenCL/Vulkan GPU benchmarking.

## Native `llama.cpp` Toolchain & Build Instructions

`app/src/main/cpp/llama_jni.cpp` targets the `ggml-org/llama.cpp` C API at tag **`b5400`** (`llama_model_get_vocab`, `llama_tokenize`, `llama_kv_self_clear`, `llama_sampler_chain_init`, `llama_sampler_reset`, `llama_n_ctx`).
*(Note: `llama.cpp` revisions >= `b5700` replaced `llama_kv_self_clear(ctx)` with `llama_memory_clear(llama_get_memory(ctx), true)`; checkout `b5400` cleanly to match `llama_jni.cpp`.)*

Required local toolchain:
- **Android NDK:** `r27c` (`27.2.12479018`) or compatible NDK r27+ (`ANDROID_STL=c++_shared`)
- **CMake:** `3.22.1` or `3.31.x` (matches `cmake_minimum_required(VERSION 3.22.1)`)

Exact commands to clone/pin `llama.cpp`, build the native-enabled `arm64-v8a` APK, and install on the Mi 10T:

```bash
git submodule add https://github.com/ggml-org/llama.cpp third_party/llama.cpp
git -C third_party/llama.cpp fetch --tags
git -C third_party/llama.cpp checkout b5400
./gradlew :app:assembleDebug -PenableNativeLlama=true
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

## Security & Privacy Summary

- `android:allowBackup="false"`, `android:usesCleartextTraffic="false"`, and exclusion rules in `backup_rules.xml` / `data_extraction_rules.xml`.
- Production downloads reject all non-HTTPS URLs (including `http://127.0.0.1` and `http://localhost` unless explicitly opted in for JVM tests) and block HTTP redirects off HTTPS.
- `Offline-Only Mode` defaults to `true` and cancels any active background/foreground downloads immediately when enabled.
- All downloaded and SAF-imported weights stay inside canonicalized app-private `filesDir/models/` paths, stage in `.part` files, and require valid GGUF magic, `tensorCount > 0`, supported `llama.cpp` architecture, exact byte size match, and SHA-256 verification before promotion or loading.
- `JarvisAccessibilityService` omits `canPerformGestures`, ignores `isPassword` nodes, and refuses inspection/clicks in OS permission controllers, package installers, `SystemUI`, MIUI security/guard packages, and Google Play Services.
- `ScreenCaptureService` acquires OS consent per request, runs as `mediaProjection` foreground service, tears down `VirtualDisplay` + `ImageReader` + `MediaProjection` immediately after one frame (or 5s timeout), and never writes frames to disk.

## Testing

Pure-JVM unit tests (RAM budget, GGUF binary header & architecture validation, `LlamaCppInferenceRuntime` load/stream/UTF-8/cancel/thermal/trim lifecycle with a fake JNI bridge, `ResumableModelDownloader` against a local `127.0.0.1` HTTP `Range` server, and Room FTS4 query sanitization/repositories):

```bash
./gradlew :app:testDebugUnitTest \
  --tests "com.example.ExampleUnitTest" \
  --tests "com.example.JarvisArchitectureTest" \
  --tests "com.example.GgufHeaderReaderTest" \
  --tests "com.example.LlamaCppRuntimeAndLifecycleTest" \
  --tests "com.example.ResumableModelDownloaderTest"
```

*(Note: `ExampleRobolectricTest` requires network/Maven access or pre-cached Robolectric Android SDK 36 jars.)*

## Xiaomi Mi 10T Physical Device Testing Checklist

1. **Installation & Startup**
   - Install `app-debug.apk` built with `-PenableNativeLlama=true` via `adb install -r`.
   - Launch JARVIS Mobile in Airplane Mode; verify physical RAM reads ~7.5–8.0 GB (`Mi 10T` virtual RAM extension excluded), thermal status renders live, and `libjarvis_llama.so` status reports `Loaded` in System Hub / Settings.
2. **Chat Persistence**
   - Create a conversation, send messages (or check persisted state if no model loaded), force-stop JARVIS from MIUI App Info, relaunch, and verify conversations and messages reload from `jarvis_local.db`.
3. **Model Import (SAF)**
   - Import a valid small GGUF (e.g., `Qwen2.5-1.5B-Instruct-Q4_K_M.gguf`) via Document Picker; confirm progress, GGUF header parsing (`architecture`, `contextWindow`), SHA-256 computation, and final `INSTALLED` state.
   - Try importing a non-GGUF or corrupted `.gguf` file; confirm rejection with no leftover `.part` or `.gguf` file.
4. **Model Loading & Unloading**
   - Load the 1.5B GGUF model; verify RAM bar updates and loaded badge turns active.
   - Try loading a 7B model (~4.8 GB RAM); confirm `InsufficientRam` blocks load cleanly before native `mmap`.
   - Tap Unload and confirm RAM headroom recovers and `activeModel` becomes null.
5. **Inference Streaming**
   - Send a multi-sentence prompt with memory injection enabled; verify progressive token streaming, clean multi-byte UTF-8 punctuation/emojis (no `\uFFFD`), non-zero measured `tok/s` and `TTFT`, and `isSimulated == false`.
6. **Cancellation**
   - Request a long generation (e.g., 250+ tokens) and tap Stop mid-stream; verify native decode aborts promptly (< 1s) without crashing or corrupting the next prompt turn.
7. **Memory Pressure (`onTrimMemory`)**
   - Switch out of JARVIS (Home/Recents -> `TRIM_MEMORY_UI_HIDDEN`): confirm loaded model stays resident.
   - Open heavy apps/camera to force `TRIM_MEMORY_RUNNING_CRITICAL`: return to JARVIS and verify active model unloaded cleanly with runtime notice.
8. **Thermal Throttling**
   - Run repeated generations on battery/charging until skin temperature reaches MIUI `SEVERE` (`PowerManager.THERMAL_STATUS_SEVERE` / `>= 42°C`); confirm pacing notice appears and decode throttles instead of crashing.
9. **Voice Recognition & Offline TTS**
   - Grant `RECORD_AUDIO`, tap Push-to-Talk in Airplane Mode; verify offline `SpeechRecognizer` transcript populates input (or reports missing MIUI offline speech pack honestly).
   - Tap Speak on an assistant reply; verify offline `TextToSpeech` playback uses `!isNetworkConnectionRequired` voice.
10. **MediaProjection (Screen Intelligence)**
    - Request single-frame screen capture, grant OS consent dialog, verify capture summary + resolution appear and foreground notification disappears immediately after 1 frame.
    - Test over a banking/Settings PIN screen (`FLAG_SECURE`): confirm `FLAG_SECURE Blank: Yes (Protected)` is detected.
11. **AccessibilityService**
    - Enable JARVIS Accessibility Service in MIUI Settings; confirm visible node capture works on a benign app (e.g., Notes) and returns empty/blocked on MIUI Security Center, Permission Controller, or password fields.
    - Queue an external app launch with confirmation enabled; verify approval gate prompts before `startActivity`.
12. **MIUI Background Restrictions**
    - Start a large HTTPS GGUF download over Wi-Fi (Offline-Only disabled), switch screens/lock device briefly: verify `ModelDownloadService` foreground notification keeps running, pause/cancel retains `.part` file for HTTP `Range` resume, and enabling Offline-Only immediately aborts active transfers.
