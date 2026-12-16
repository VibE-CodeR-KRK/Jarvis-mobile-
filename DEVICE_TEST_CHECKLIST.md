# PALM V4 Device Test Checklist

**Target Device:** Xiaomi Mi 10T  
**Android Version:** Android 12 (MIUI)  
**Test Date:** 2026-12-15  

---

## Part 1 — Online Chat Bug Fixes & Features

### 1. Attached Files in Online Payload
- [ ] **Steps:** Attach a text file (`.txt` or `.md`) to chat, switch online mode ON, and ask a question referencing the file.
- [ ] **Expected Result:** File content is included in the online payload (subject to size cap and secret check), and the online model answers using the file context.
- [ ] **Pass / Fail:** [ ] Pass  [ ] Fail

### 2. Strict Secret Screening
- [ ] **Steps:** Type `"my key is sk-test123"` in online mode and tap send.
- [ ] **Expected Result:** Message is blocked before sending over HTTPS, with a clear warning notice shown.
- [ ] **Pass / Fail:** [ ] Pass  [ ] Fail

### 3. Streaming Pin & Input Lock
- [ ] **Steps:** Send a prompt in online chat and watch the streaming reply.
- [ ] **Expected Result:** View stays pinned to the bottom during streaming, and send/attach inputs are disabled until generation finishes.
- [ ] **Pass / Fail:** [ ] Pass  [ ] Fail

### 4. Web Search & Source Links
- [ ] **Steps:** Ask a current-events question with web search enabled.
- [ ] **Expected Result:** Search runs automatically (Web chip active), source links appear under the reply, and no invented sources are presented. If search fails, a clear error is shown.
- [ ] **Pass / Fail:** [ ] Pass  [ ] Fail

### 5. Unified Speech Speed
- [ ] **Steps:** Open Voice settings and check speech rate / speak aloud controls.
- [ ] **Expected Result:** Uses a unified WPM or percentage scale clearly labeled for both online and local voice engines.
- [ ] **Pass / Fail:** [ ] Pass  [ ] Fail

---

## Part 2 — Local Chat Regression

### 6. Local Model Chat
- [ ] **Steps:** Load an offline GGUF model, send prompts with/without attachments and web search.
- [ ] **Expected Result:** Local chat functions correctly with offline streaming, attachments, local memory, and web search context.
- [ ] **Pass / Fail:** [ ] Pass  [ ] Fail

---

## Part 3 — Providers, Model Picker, Image Gen, Export & Voice

### 7. Grouped Model Picker
- [ ] **Steps:** Tap the model chip at the top of Chat.
- [ ] **Expected Result:** Opens `Select Model` dialog listing Local (Offline) models and Online providers (OpenAI, Groq, OpenRouter, custom). Each entry shows good-for description, speed tag, offline/online status, and key requirement.
- [ ] **Pass / Fail:** [ ] Pass  [ ] Fail

### 8. Multiple Providers & Keystore Masking
- [ ] **Steps:** In `Select Model`, tap `+ Provider`, enter name, HTTPS base URL, comma-separated models, and an API key. Save, then reopen edit for that provider.
- [ ] **Expected Result:** Provider persists across app restarts. Reopening shows only a masked key hint (`sk-...1234`), never the full key. Key deletion removes it from Keystore.
- [ ] **Pass / Fail:** [ ] Pass  [ ] Fail

### 9. Automatic Fallback (401 / 402 / 429 / Offline)
- [ ] **Steps:** Configure two providers (first with invalid key or disable Wi-Fi). Send a message in online mode.
- [ ] **Expected Result:** Falls back to the next configured provider with a key, or to the loaded local model if available, displaying a notice naming which provider/model was used.
- [ ] **Pass / Fail:** [ ] Pass  [ ] Fail

### 10. Separate Image Generation Provider in Chat
- [ ] **Steps:** In Chat, tap the `Image` chip, expand settings (gear icon), enter a separate HTTPS URL, model, and API key, save, and submit a prompt.
- [ ] **Expected Result:** Image config uses its own Keystore slot (`image_generation`), separate from chat. Chat keys are not sent to a different image host.
- [ ] **Pass / Fail:** [ ] Pass  [ ] Fail

### 11. Assistant Persona Presets
- [ ] **Steps:** Tap the `Persona` chip in Chat, pick a preset (e.g., Concise & Direct) or Custom instructions, apply, and send a message.
- [ ] **Expected Result:** Selected persona instructions are included in the system message for replies.
- [ ] **Pass / Fail:** [ ] Pass  [ ] Fail

### 12. Chat Export (PDF, Markdown, JSON)
- [ ] **Steps:** In a chat with messages, tap the export chip and choose `Share Markdown (.md)` or `Share JSON (.json)`.
- [ ] **Expected Result:** Opens Android share sheet with properly formatted `.md` or `.json` file containing messages and source notes.
- [ ] **Pass / Fail:** [ ] Pass  [ ] Fail

### 13. Speech Speed Percentage & Wake-Word Consent
- [ ] **Steps:** Open Voice screen. Adjust the `Speech speed` slider (50%–200%) and tap `Speak Offline`. Toggle `Wake-Word Detection` ON.
- [ ] **Expected Result:** Slider updates label (`100% (50%–200%)`) and applies to TTS playback rate. Wake-word toggle shows an explicit opt-in consent dialog before checking microphone permission or noting unavailable on-device STT.
- [ ] **Pass / Fail:** [ ] Pass  [ ] Fail

### 14. Attachment Isolation (No Repeat of Old Files)
- [ ] **Steps:** Attach File A and send a question. In the next turn, attach File B (without File A) and ask about File B.
- [ ] **Expected Result:** Reply about File B does not repeat or reference File A's text unless File A is attached again.
- [ ] **Pass / Fail:** [ ] Pass  [ ] Fail

### 15. Online TTS (Opt-in HTTPS, Secret Screening & Shared Speed Slider)
- [ ] **Steps:** Open Voice screen, scroll to `Online TTS (Opt-in · HTTPS)`, enter an HTTPS base URL, model (`tts-1`), select a voice chip, enter an API key, save, and enable the switch. Adjust the shared `Speech speed` slider (50%–200%) and tap `Speak Offline` on a normal reply, then test on a reply containing `api_key = sk-test123`, then disable network or delete the key.
- [ ] **Expected Result:** Normal reply speaks via Online TTS at the selected speed using its own Keystore slot (`online_tts`), masked key hint is shown on reopen, secret-like text is blocked with a fallback notice and spoken locally, and offline/error/deleted-key states fall back cleanly to Piper/Android TTS.
- [ ] **Pass / Fail:** [ ] Pass  [ ] Fail

### 16. Per-Provider Web Search Capability Flag
- [ ] **Steps:** Open `Select Model`, edit a provider, toggle `Supports web search` OFF, save, and reopen `Select Model`. Then send a current-events prompt using that provider with Web search enabled.
- [ ] **Expected Result:** The `Search` tag disappears from that provider's models in `Select Model`, and PALM does not attach automatic web search results when using that provider. Toggling it back ON restores the `Search` tag and search behavior.
- [ ] **Pass / Fail:** [ ] Pass  [ ] Fail

### 17. Foreground Wake-Word Service & Notification Stop Action
- [ ] **Steps:** On Voice screen, toggle `Wake-Word Detection` ON and confirm the consent dialog.
- [ ] **Expected Result:** On devices without on-device STT (e.g., Mi 10T / MIUI without offline speech pack), the service refuses to run and stops immediately with a clear status note. On devices with Android 12+ on-device STT and `RECORD_AUDIO` granted, a persistent notification (`PALM Wake-Word Active`) appears with a `Stop` button; tapping `Stop` terminates the service and switches the UI toggle off.
- [ ] **Pass / Fail:** [ ] Pass  [ ] Fail

---

## Part 4 — Runtime Labels, Structure, Tests & Release Readiness

### 18. Piper Voice Not-Bundled Status Label (Verification Item 15)
- [ ] **Steps:** Open Voice screen and inspect the `Offline Voices (Piper / sherpa-onnx)` card.
- [ ] **Expected Result:** Shows that the `sherpa-onnx` AAR is not bundled in this build and Android TTS stays active as fallback. `ReflectiveSherpaOnnxTtsEngine().isRuntimeBundled()` returns `false`.
- [ ] **Pass / Fail:** [ ] Pass  [ ] Fail

### 19. Modularized ViewModel & Chat Screen Regression (Verification Item 16)
- [ ] **Steps:** Open Chat, switch models, attach a file, stream a reply, open Persona/Image/Export menus, and switch tabs.
- [ ] **Expected Result:** Zero behaviour change after extracting `JarvisUiState.kt`, `OnlineChatCoordinator.kt`, `StreamingScrollPolicy.kt`, `ModelPickerBuilder.kt`, `ChatSpacing.kt`, `FirstLaunchSetupCard.kt`, `ChatComposerBar.kt`, `ChatActionChipsRow.kt`, `ChatAttachmentDialogs.kt`, `ChatComponents.kt`, `ChatDialogs.kt`, and `ChatMessageRow.kt`.
- [ ] **Pass / Fail:** [ ] Pass  [ ] Fail

### 20. Unit Test Coverage Check (Verification Item 17)
- [ ] **Steps:** Run `./gradlew testDebugUnitTest --no-daemon`.
- [ ] **Expected Result:** All pure-JVM unit tests pass covering attachments (1), secret screen (2), streaming/composer policy (3), web search (4), speech speed (5), grouped model picker (6), multi-provider Keystore masking (7), HTTP 401/402/429/offline fallback (8), per-provider search flag (9), image key isolation/save/share plans (10), chat export PDF/MD/JSON (12), personas (13), wake word (14), Piper status label (15), and local chat regression (19).
- [ ] **Pass / Fail:** [ ] Pass  [ ] Fail

### 21. Clutter Removal (Verification Item 20)
- [ ] **Steps:** Check `public/assets/aistudio/` in the repository.
- [ ] **Expected Result:** The 8 unreferenced screenshots, 2 `.txt` files, and 1 `.md` file have been removed with no broken references.
- [ ] **Pass / Fail:** [ ] Pass  [ ] Fail

### 22. Release Documentation & README Accuracy (Verification Item 21)
- [ ] **Steps:** Inspect `README.md` and root community files (`LICENSE`, `THIRD_PARTY_LICENSES.md`, `CONTRIBUTING.md`, `SECURITY.md`, `.github/ISSUE_TEMPLATE/`, PR template).
- [ ] **Expected Result:** `README.md` no longer claims Online Search is "Not implemented yet"; community/license files are tracked separately before public release.
- [ ] **Pass / Fail:** [ ] Pass  [ ] Fail

