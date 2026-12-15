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
