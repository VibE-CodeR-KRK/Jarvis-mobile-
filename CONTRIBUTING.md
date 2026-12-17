# Contributing to PALM

Thanks for helping improve PALM.

## Build & Test

1. Install Temurin JDK 21 and Android SDK `36.1` (`build-tools;36.0.0`).
2. Run the unit test suite before opening a pull request:
   ```bash
   ./gradlew --no-daemon :app:testDebugUnitTest
   ```
3. Build the debug APK:
   ```bash
   ./gradlew --no-daemon :app:assembleDebug
   ```
4. To include native `llama.cpp` (`libjarvis_llama.so`), install Android NDK `27.2.12479018` and CMake `3.22.1+`, check out `ggml-org/llama.cpp` at tag `b5400` into `third_party/llama.cpp`, and pass `-PenableNativeLlama=true`:
   ```bash
   ./gradlew --no-daemon :app:assembleDebug -PenableNativeLlama=true
   ```

## Protected Areas

Changes to any of the following require a clear written reason in your pull request description, because altering them can break in-place upgrades, native ABI compatibility, or user privacy:

- `app/src/main/cpp/` and `LlamaCppBridge.kt`
- `GgufHeaderReader.kt` and `ResumableModelDownloader.kt`
- Room database name, version, exported schemas (`app/schemas/`), and migrations
- `app/build.gradle.kts`, `gradle/`, `settings.gradle.kts`, and `.github/workflows/`
- `SensitiveDataGuard.kt` and Android Keystore / permission flows
- Compatibility invariants (`applicationId`, `namespace`, `signingConfigs`, storage paths)
