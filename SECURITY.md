# Security Policy

## Reporting a Vulnerability

Please do **not** open a public GitHub issue for security vulnerabilities.

Report vulnerabilities privately through GitHub's **Private Vulnerability Reporting** (Security → Advisories → Report a vulnerability) on `VibE-CodeR-KRK/Jarvis-mobile-`. Include steps to reproduce, the affected version, and the potential impact.

## Scope

In scope:
- The PALM Android application (`app/src/main/`)
- Secret handling and screening (`SensitiveDataGuard`, Android Keystore storage)
- HTTPS enforcement, redirect checks, and SHA-256 verification in `ResumableModelDownloader`
- Attachment, PDF, DOCX, and OCR parsing (path traversal, zip bombs, XXE, untrusted-prompt isolation)
- Native `llama.cpp` JNI bindings (`app/src/main/cpp/`)
- Web search and online API payload/URL handling

Out of scope:
- Vulnerabilities in upstream third-party model weights or external API providers
- User-supplied API keys or third-party endpoints configured by the user
