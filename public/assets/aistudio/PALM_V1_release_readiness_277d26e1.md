# PALM V1 release readiness

**Verdict: not ready to release.** On the code reviewed, models fail to load with default settings and a long prompt crashes the app.

**Scope.** GitHub `main` at `f092485`, 13 December 2026. The working-tree patch and untracked archive were not attached, so your later work, including W1–W6, is not reviewed. Re-check every finding against your local copy. This report replaces the earlier "PALM V1 audit of main".

## Evidence

| Label | Meaning |
| --- | --- |
| Reproduced | Ran your unmodified `llama_jni.cpp` against llama.cpp `b5400` on a Linux x86 host with a tiny random-weight model. Not an Android build |
| Confirmed | Follows directly from the code or build config; not run |
| Suspected | Depends on device or platform behaviour; needs the phone |

## Architecture

| Layer | What it does |
| --- | --- |
| UI | One activity; Compose navigation with five tabs and five sub-screens; no onboarding screen |
| State | One `JarvisViewModel` combines database, telemetry, runtime, capture and voice flows into `JarvisUiState` |
| Wiring | `JarvisApplication` builds every repository and controller by hand |
| Data | Room v2 with FTS4 for chats and memories, plus preferences, installed models and agent audits; migration 1 to 2 |
| Models | Import by file picker or HTTPS download with resume, GGUF header check and SHA-256, into app-private storage |
| Inference | `RuntimeManager` to `LlamaCppInferenceRuntime` to `LlamaCppBridge` to `llama_jni.cpp`; CPU only, one native thread executor, up to 4 compute threads |
| Screen and agent | Single-frame `MediaProjection`, accessibility node reading, app launch behind an approval dialog |

**Chat call path:** `sendPrompt`, then memory lookup, `formatPrompt`, `nativeStartCompletion`, token bytes back into a flow, then Room. Only the current message is sent; earlier turns are not.

## The four reported bugs

| Bug | Verdict | Root cause | Minimal fix | Regression risk |
| --- | --- | --- | --- | --- |
| Q8\_0 load fails | Reproduced, also for Q4\_0; FP16 loads | `nativeLoadModel` never sets `flash_attn` | Turn it on for quantized KV types | Output and speed differ under flash attention; test each architecture you ship |
| Over 256 tokens fails | Reproduced: 200 characters works, 300 aborts at `llama-context.cpp:887` | `nativeStartCompletion` decodes the whole prompt in one batch | Decode in `llama_n_batch` chunks | Cancel is now checked between chunks |
| Screen question sends metadata only | Confirmed | `formatPrompt` adds source app and summary, never the node labels | Add capped, delimited labels | Screen text is untrusted and can carry instructions |
| Malformed URL crashes | Confirmed; not run | `Request.Builder().url()` throws outside any matching catch | Validate with `toHttpUrlOrNull`, catch in the repository | Low |

With the two native fixes applied to a scratch copy, all three KV types loaded and a 2,000-character prompt decoded. A prompt longer than the context still returns a clean error.

**Workaround caution.** Selecting `FP16` avoids the load failure, but the KV cache is not counted in the RAM limit. By my estimate from published model shapes, at 4096 context it is about 0.1 GB for Qwen 1.5B and 3B, and about 1.5 GB for Phi-3.5 Mini. Do not use `FP16` with Phi on the Mi 10T.

## Findings

### Critical

| ID | Finding | Location | Evidence |
| --- | --- | --- | --- |
| C1 | Quantized KV cache blocks every model load | `llama_jni.cpp` `nativeLoadModel` | Reproduced |
| C2 | Long prompt kills the process | `llama_jni.cpp` `nativeStartCompletion` | Reproduced |

### High

| ID | Finding | Location | Evidence |
| --- | --- | --- | --- |
| H1 | Malformed URL crashes | `ModelStorageRepository.checkPreflight`, `executeForegroundDownload` | Confirmed |
| H2 | Screen text never reaches the model | `LlamaCppInferenceRuntime.formatPrompt` | Confirmed |
| H3 | Idle unload never fires while on screen; the 3 s telemetry tick resets it | `RuntimeManager.updatePolicy` | Confirmed |
| H4 | ARM dot-product flags reach C++ only, so llama.cpp's C kernels are built without them; speed cost unmeasured | `app/build.gradle.kts` `externalNativeBuild` | Confirmed |
| H5 | Snapshot probably reads JARVIS or the consent dialog, not the app you meant | `ScreenIntelligenceController.onCapturedFrame` | Suspected |

### Medium

| ID | Finding | Location | Evidence |
| --- | --- | --- | --- |
| M1 | Stop shows "Inference error" and discards the partial reply | `JarvisViewModel.sendPrompt` | Confirmed |
| M2 | Switching models can be refused for RAM; a failed load leaves the old model shown as loaded | `RuntimeManager.loadModel` | Confirmed |
| M3 | First conversation looks selected but shows no messages | `JarvisViewModel.activeMessagesFlow` | Confirmed |
| M4 | No `<queries>` entry for text-to-speech or speech recognition services | `AndroidManifest.xml` | Suspected |
| M5 | "Send to Chat" can send a status message as your prompt | `VoiceScreen`, `OfflineVoiceController` | Confirmed |
| M6 | Wipe database and delete model act with no confirmation | `SettingsScreen`, `ModelManagerScreen` | Confirmed |
| M7 | Notification small icon is the launcher mipmap | both services | Confirmed |
| M8 | Launcher foreground is an opaque JPEG, reused as monochrome | `res/drawable`, `mipmap-anydpi-v26` | Confirmed |
| M9 | Banking, password and Settings screens are readable, despite the "never captures sensitive screens" text | `JarvisAccessibilityService`, `strings.xml` | Confirmed |
| M10 | Capture notification has no Stop action | `ScreenCaptureService` | Confirmed |
| M11 | With confirmation switched off, apps launch without approval | `queueLaunchAppProposal` | Confirmed |
| M12 | App list queried on the main thread on every state update | `JarvisViewModel.uiState` | Confirmed |
| M13 | Gemma and Llama 3 get a plain-text prompt instead of their chat template | `formatPrompt` | Confirmed |
| M14 | Permission text claims clicks that nothing performs | `JarvisSampleCatalog` | Confirmed |

### Low

| ID | Finding | Location | Evidence |
| --- | --- | --- | --- |
| L1 | Emoji reach the model as 6 bytes instead of 4 | `nativeStartCompletion` | Reproduced |
| L2 | Rejected, cancelled or failed custom models cannot be removed; partial files stay | `ModelStorageRepository`, `ModelCatalogCard` | Confirmed |
| L3 | Device-transfer rules miss the database side files | `data_extraction_rules.xml` | Confirmed |
| L4 | `*.jks` is not git-ignored | `.gitignore` | Confirmed |
| L5 | A failed `startActivity` is not caught | `launchApprovedPackage` | Confirmed |
| L6 | Wiped starter memories return on next launch | `MemoryRepository.ensureSeeded` | Confirmed |

Root cause and the proposed fix for each ID are in `PALM-Gemini-prompt.md`.

## W1 to W6 on main

| Item | State on `main` | Check in your copy |
| --- | --- | --- |
| W1 app enumeration | Still present | No dangling `launchableApps` references |
| W2 launch and click paths | Still present; `clickNodeByText` is unused | Old pending entries must not be marked completed without running |
| W3 monochrome icon | Not done (M8) | Alpha-only vector |
| W4 notification icon | Not done (M7) | Both services use it |
| W5 honest screen text | Partly: no vision claim, but H2, H5, M9, M14 | Wording matches behaviour |
| W6 notifications and services | Service types declared correctly; notification permission is requested only from the Permissions screen | Deny, then start a download and a capture |

## Limits and missing features

- **Design limits:** single-turn chat; CPU only; one frame per capture with no OCR or vision; only two apps offered for launch.
- **Missing:** wake word, LiteRT backend, committed Room schema and migration test, onboarding.
- **Privacy:** I saw no analytics or background collection in the code, and a search of git history for common key formats found only a placeholder.

## Plan

1. C1 and C2 (patch ready), then build the native APK and load a real model on the phone.
2. H1 to H4. H5 needs your decision on what a capture should show.
3. Medium items. M9 needs your list of sensitive apps; M11 needs your call on the confirmation switch.
4. Low items, only after the earlier ones are verified.

## Build and test checklist

| Check | Needs | Status |
| --- | --- | --- |
| Gradle compile, unit tests, APK | Android SDK and network | Not run: blocked here |
| Native APK | NDK 27.2, llama.cpp `b5400` in `third_party` | Not run |
| JNI load and decode | Host compiler | Reproduced, fix verified |
| Everything below | Mi 10T | Not run |

A fresh clone needs a `debug.keystore` before it will build. Without `-PenableNativeLlama=true` the APK builds but runs no model.

- [ ] Load Qwen 1.5B with `Q8_0`, `Q4_0` and `FP16`; record tokens per second before and after H4
- [ ] Send a prompt of several paragraphs, then one with emoji
- [ ] Stop mid-reply; switch between two models
- [ ] Leave the app idle past the auto-unload time
- [ ] Download, cancel, resume; try `https://` with Offline-Only off
- [ ] Capture: cancel consent, approve, ask about the screen
- [ ] Accessibility: read a normal app, then a banking app and Settings
- [ ] Approve and deny an app launch
- [ ] Voice input and spoken reply in airplane mode
- [ ] Restart and confirm chats, memories and models remain
