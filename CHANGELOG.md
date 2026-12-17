# Changelog

## 4.0.0 — first public release

- On-device GGUF chat powered by `llama.cpp` (`b5400`) over JNI with curated model downloads, custom `.gguf` import, SHA-256 verification, physical-RAM checks, and in-chat model switching.
- Optional OpenAI-compatible online chat with Android Keystore key storage, `SensitiveDataGuard` secret screening, and provider fallback.
- Opt-in DuckDuckGo web search for time-sensitive queries (when offline-only mode is off and enabled in Settings and on the provider), plus instant device-clock date/time replies.
- Local memory across chats with user-only extraction, privacy guard, and JSON export.
- Document and image attachments (TXT, Markdown, CSV, code, PDF, DOCX, and offline OCR) with Room FTS4 chunked retrieval and section summaries.
- Conversation and reply export to Markdown, JSON, and PDF.
- Spoken replies using on-device Android Text-to-Speech by default, with optional Google Cloud online voice disabled by default.
