# Progress notes

Newest first. Each entry says what changed, what passed, and what is open.

## 2026-12-24 - Milestone 1: skeleton, chat, model call, agent loop + open_url

Status: BUILT and SIGNED. APK published on release v0.1.0.

Done:

1. Public repo `thatscorb98-create/pocket-agent` created.
2. Android app skeleton: Kotlin, Android Views, minSdk 26, targetSdk 35, compileSdk 35, AGP 8.7.3, Kotlin 2.0.21, Gradle 8.9.
3. Chat screen: cream cards, navy outlines, user right / Pocket left, compact live step list, input + Send.
4. Settings screen on the phone for Gemini / NVIDIA keys (SharedPreferences, private to the app; allowBackup=false).
5. Real model calls: Gemini `generateContent` (x-goog-api-key header) and NVIDIA `chat/completions` (Bearer header).
6. Agent loop with one tool, `open_url`, through the in-app WebView browser.
7. GitHub Actions builds the release APK and attaches it to release v0.1.0.

What passed:

- Local release build with JDK 17 + Android SDK 35: `BUILD SUCCESSFUL`.
- `apksigner verify` on the built APK: verified (APK Signature Scheme v2).
- `aapt2 dump badging`: package com.corbin.pocketagent, versionName 0.1.0, minSdk 26, targetSdk 35, launchable MainActivity.
- Endpoint check without keys: Gemini generateContent URL answers 403 (needs key), NVIDIA chat/completions URL answers 400 "model field is required" (endpoint is live).
- GitHub Actions run 2 (commit 0336c13): all steps success, APK artifact uploaded, APK attached to release v0.1.0.
- Release asset downloaded from the public URL (3,146,207 bytes) and verified with apksigner: signer CN=Pocket CI, cert SHA-256 dfc2e79da5669ca59dfb7993b27d0d624703703841359d7e1995145856012eb9.

Not verified yet (needs a real phone and a real key):

- Installing the APK on Android and opening the chat screen.
- A live model reply in the chat (no API key was available in the workspace).
- The open_url loop end to end on a device.

Known limits:

- Signing: CI uses a fallback key cached in GitHub Actions cache (key `pocket-ci-keystore-v1`) because no repo secrets are set yet. If the cache is evicted, the next build is signed with a new key and will not install over the old app. Add `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD` repo secrets to pin a permanent key.
- CI originally failed at android-actions/setup-android@v3 on the ubuntu-26.04 runner (license prompt). Fixed by calling sdkmanager directly.
- The local test build (out/pocket-agent-v0.1.0.apk, cert 3f1641c7...) is not the published file. The published file is the CI build.
- Chat history for follow-up turns keeps only user + final assistant text. Tool exchanges stay inside one run.

Next:

1. Corbin installs the APK, adds a key in Settings, and tries: "Open example.com and tell me what the page says."
2. Tool layer: read/write files, clipboard, notifications, wait, ask-user, screenshot + vision, browser form filling.
3. SSI / SSDI / SNAP run with approval gates before any submit.
