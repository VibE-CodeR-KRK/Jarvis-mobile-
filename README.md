# PALM

**The Power of AI in Your Palm** — a private, offline-first Android AI assistant built with Kotlin, Jetpack Compose, Room SQLite, and `llama.cpp`.

**Official Website:** [https://palm-site-tau.vercel.app/](https://palm-site-tau.vercel.app/)

Primary reference device: **Xiaomi Mi 10T (Snapdragon 865, 8 GB physical RAM, Android 12)**.

---

## Features That Work Today

- **Offline chat on the on-device model:** Run curated GGUF models (**Fast**, **Balanced**, **Smart**) or import a local `.gguf` file via native `llama.cpp` JNI bindings, with physical-RAM safety checks, in-chat model switching, and memory across chats.
- **Optional online chat:** Connect your own OpenAI-compatible API key (for example, NVIDIA NIM or Gemini) stored in Android Keystore. Offline-only mode stays on by default.
- **Automatic web search (opt-in):** Uses DuckDuckGo only when a question needs current information, and only when **Web search (opt-in)** is enabled in Settings, offline-only mode is off, and the active provider allows search.
- **Device clock answers:** Answers date and time questions directly from the device clock on both offline and online routes.
- **PDF and text attachments:** Attach TXT, Markdown, CSV, code, PDF, and DOCX files, plus offline text recognition from attached images, with chunked FTS4 retrieval and section summaries.
- **Export:** Export conversations to Markdown or JSON, and export replies or conversations to PDF.
- **Read replies aloud:** Speaks replies with the phone's built-in Android Text-to-Speech by default, with optional Google Cloud online voice off by default.

## Not in the App

- Wake word detection
- Offline voice downloads
- Image generation
- Voice input on phones without an on-device Android speech recognizer (the app shows a notice)

---

## Requirements

- **Runtime:** Android 7.0+ (`minSdk 24`, `targetSdk 36`); 8 GB physical RAM recommended for local 1.5B–3B GGUF models.
- **Build toolchain:** Temurin JDK 21, Android SDK `platforms;android-36.1`, Build-Tools `36.0.0`.
- **Native `llama.cpp` build:** Android NDK `27.2.12479018` (`r27c`), CMake `3.22.1+`, and `ggml-org/llama.cpp` at tag `b5400`.

## Build From Source

Standard APK and unit tests:

```bash
./gradlew --no-daemon :app:testDebugUnitTest
./gradlew --no-daemon :app:assembleDebug
```

Full ARM64 APK with native `llama.cpp` inference:

```bash
git clone --depth 1 --branch b5400 https://github.com/ggml-org/llama.cpp third_party/llama.cpp
./gradlew --no-daemon :app:assembleDebug -PenableNativeLlama=true
```

---

## Privacy (What Leaves the Phone and When)

- **Default offline:** Offline-only mode is on by default. Chats, saved memories, models, and attachments stay in app-private storage (`allowBackup="false"`, cleartext HTTP disabled).
- **Model downloads:** Under offline-only mode, downloading a model asks **Allow this download?** for that single transfer only, uses HTTPS with SHA-256 verification, and sends no chat or user data.
- **Online chat:** Sends only the current prompt, bounded recent turns, optional user-approved memories, and attached text over HTTPS when you choose an online model. `SensitiveDataGuard` screens out secrets, API keys, payment cards, and government IDs, and saved keys remain in Android Keystore.
- **Web search:** Sends only a short search query to DuckDuckGo when opt-in search is active and the prompt passes the secret screen.
- **Online voice:** Sends sanitized reply text to Google Cloud Text-to-Speech over HTTPS only if you explicitly enable online TTS and save an `online_tts` API key.

---

## Compatibility Invariants

Keep these unchanged so existing installs upgrade in place without losing data or breaking signatures:

- `applicationId`: `com.aistudio.jarvismobile.qrxkvn` and `namespace`: `com.example`
- Room database `jarvis_local.db` (version `3`, schemas `2.json` and `3.json`, `MIGRATION_1_2`, `MIGRATION_2_3`)
- Native library name `libjarvis_llama.so` and JNI signatures
- Storage paths (`filesDir/models/`, `filesDir/attachments/`), `MemoryRepository` preference keys, and `signingConfigs` in `app/build.gradle.kts`

---

## Known Limitations

- **Voice input unavailable on the Xiaomi Mi 10T:** Android's on-device speech recognizer is missing on this ROM, so the app disables the mic and shows a notice instead of falling back to cloud speech-to-text.
- **Online voice needs a Google Cloud key with billing:** Google Cloud Text-to-Speech is off by default and requires your own billed key.
- **Search freshness:** Web search relies on DuckDuckGo and results may not always be current or complete.
- **Native library flag:** Building without `-PenableNativeLlama=true` and NDK `r27c` omits `libjarvis_llama.so`; the app reports that local inference is unavailable rather than faking replies.

---

## License

Apache License 2.0 (see `LICENSE` and `THIRD_PARTY_LICENSES.md`).
