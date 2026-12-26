# Rook piece 23 proof (v1.22.0 / desktop 0.8.0)

Date: 2026-12-25
Backup branch: `backup-before-piece23` at `7d1f221c1e08da43170d42dd77abfbd63750a23e`.
Final main: `307fffbbffc03b7f530d05ed4c4f20bc572a7a50` (temporary piece 23 workflows removed).

## What was built

### Windows update button
- On start and on **Check for updates**, desktop reads the public GitHub releases API with no key:
  `https://api.github.com/repos/thatscorb98-create/pocket-agent/releases?per_page=30`.
- Picks the newest published `desktop-v*` release and its `Rook-Setup-x.y.z.exe` asset; compares semver with the running version.
- Shows a card in the app's own look: `Rook 0.8.0 is ready`, the download size, and buttons **Update**, **Later**, **Skip**.
- **Update** downloads to `%APPDATA%\Rook\updates\Rook-Setup-x.y.z.exe` with percent progress. A failed download shows one plain line and the old app stays open.
- On Windows the downloaded installer runs silently over the old install (`start "" /wait "<setup>" /S`), then starts Rook again. No browser and no manual download.
- If a turn or job is running when **Update** is pressed, the card says "A job is running. Rook will update when the job finishes." and starts the update after the turn finishes.
- **Later** hides the card for this session. **Skip** remembers that version in `%APPDATA%\Rook\update-skip.json` until a newer version appears. Nothing installs without pressing Update.

### Phone update button
- On start, Android reads the same public releases API, picks the newest `v*` release with an APK, and compares semver with `BuildConfig.VERSION_NAME`.
- Card says `Rook 1.22.0 is ready`, shows the size, and has one **Update** button.
- Update downloads the APK into the app cache (`cache/updates/Rook-x.y.z.apk`) with progress, then opens the Android system installer through `androidx.core.content.FileProvider` (`${applicationId}.files`) with mime type `application/vnd.android.package-archive`, `FLAG_GRANT_READ_URI_PERMISSION`, and `REQUEST_INSTALL_PACKAGES` declared in the manifest. User taps Install once.
- If the phone has not allowed installs from Rook yet, the first Update opens the system "install unknown apps" page and says so in one line; the next Update opens the installer. Download failures show one plain line.

### Local Abliterated model on Windows
- Abliterated Settings now has a **Local model** box: Base URL (default `http://127.0.0.1:11434/v1`), Model name, and **Test**.
- Test sends one tiny OpenAI-compatible chat message through the real model client and reports `Test passed. Local model replied: "..."` or the error text.
- A passed Test saves the settings in `%APPDATA%\Rook\local-model.json` and makes Abliterated route to the local model instead of Kitani.
- Empty fields or a failed Test leave Abliterated on Kitani and show the one plain line `Local model is off. Abliterated stays on Kitani.`
- Model errors now keep provider/local error text (HTTP error body up to 500 chars and network cause detail).
- Help line shown exactly: `Run ollama, then pull an abliterated model, for example \`ollama pull huihui_ai/qwen3-abliterated:8b\`.`
- Abliterated memory rules still hold with the local model: the memory service is incognito, chat is in memory only, and temp files are wiped on leaving the mode and on quit. The local-model file holds only the URL, model name and last Test result; no chat, memory or files.

### Where data lives on Windows (survives install-over)
- App install (per-user NSIS default): `%LOCALAPPDATA%\Programs\Rook`.
- Memory, chats, facts, tasks, bots, skills and file records: `%APPDATA%\Rook\memory.json`.
- Shared encrypted copy on disk: `%APPDATA%\Rook\sync` (remote private repo `pocket-agent-sync`).
- Documents Rook makes: `C:\Users\<user>\Documents\Rook`.
- Temporary Abliterated files: `%APPDATA%\Rook\incognito_files` (wiped on leaving Abliterated / quit).
- Update download and local-model settings: `%APPDATA%\Rook\updates`, `%APPDATA%\Rook\local-model.json`.
- Android keeps chats, memory and skills in the app's own data directory; the same package id `com.corbin.pocketagent` and signing key mean install-over keeps them.

## What was proved

### Desktop (real Electron app on Windows CI runner)
Run: `tmp piece23` run `51819672822` on `97c16d5b`, success. The real Electron app from current source was launched on `windows-latest` with CDP; the runner copy of `package.json` temporarily reported `0.7.0` so the real public releases API would show the real `desktop-v0.8.0` release.
- Update card from the real GitHub release: `Rook 0.8.0 is ready`, `Version 0.8.0 · Download size 83.8 MB`, buttons `Update`, `Later`, `Skip` (also `Update`/`Later`/`Skip` worked; pressing Later hid the card).
- Switched the real window to Abliterated mode, opened Settings, filled `http://127.0.0.1:11434/v1` and `huihui_ai/qwen3-abliterated:8b`, pressed Test against a local OpenAI-compatible stub on 127.0.0.1:11434. Result: `Test passed. Local model replied: "OK"`, line `Local model is on. Abliterated uses huihui_ai/qwen3-abliterated:8b instead of Kitani.`, routing line `Abliterated: Local model (huihui_ai/qwen3-abliterated:8b) at http://127.0.0.1:11434/v1`, and `window.rook.memory()` reported `incognito: true, facts: 0`.
- Screenshots: `out/v1220/desktop-update-card.png`, `out/v1220/desktop-local-model-test.png` (copies in `out/v1220/desktop-proof/`; log in `out/v1220/desktop-proof-log.txt`).

### Android (emulator, proof build reporting 1.21.5 against the real v1.22.0 release)
- Card on start: `Rook 1.22.0 is ready`, `Download size 4.7 MB`, one `Update` button. Screenshot: `out/v1220/phone-update-card.png`.
- First Update tap downloaded the real release APK to `cache/updates/Rook-1.22.0.apk` (4,944,189 bytes, same size as release asset) and opened Android's "install unknown apps" settings because the permission was not yet granted (`com.android.settings/.spa.SpaActivity`).
- After allowing installs from Rook, Update opened the system installer: top activity `com.android.packageinstaller/.PackageInstallerActivity` with dialog "Do you want to update this app?" and Cancel / Update. Screenshot: `out/v1220/phone-installer-screen.png`.
- Final release APK verified with aapt: `versionCode='41' versionName='1.22.0'`, `uses-permission: android.permission.REQUEST_INSTALL_PACKAGES`, sha256 matches the release digest below.

### Automated checks
- Desktop focused tests: 26 pass, 0 fail, 2 skipped (smoke tests need real keys): updates, local-model, keys, abliterated, models, smoke.
- Android `compileDebugKotlin` succeeded; CI Android unit tests and release build passed.
- CI:
  - Android build run `51819849131` on `307fffbb`, success.
  - Desktop build run `51818206483` on `4ff63830`, success.
- Release tags:
  - `v1.22.0`: `pocket-agent.apk`, 4,944,189 bytes, sha256 `1ee695be7d41c76c3fa8b56b639fa79d198411a081db3929072b0ac6969b2a7a`.
  - `desktop-v0.8.0`: `Rook-Setup-0.8.0.exe`, 87,907,708 bytes, sha256 `c1d2bd03a3e7474ea0341ae1c1426bc9364257d5e88f73e075210e3bc57b5098`; `Rook-0.8.0-win.zip`, 121,757,466 bytes, sha256 `ded71d696c753e12a2b7a8e646bd3f9fd0810643132c4a8b0134616e22c56eb8`.
  - Source release APK also saved at `out/v1220/pocket-agent-1.22.0.apk` with matching sha256.

## Not verified / limits
- Windows install-over and automatic restart were not executed on a real Windows machine in this run; the app was run on the Windows CI runner for the screenshots, and the installer script/command is covered by unit tests (`start "" /wait "<setup>" /S`, then start Rook). Corbin should confirm one real update from 0.7.0 to 0.8.0 on his laptop.
- Phone install-over was not completed on the emulator: the emulator proof build was a debug build with a different signing key from the release APK, so the system installer opened but would reject the signature at the final Install tap. The real release APK is signed by CI and keeps the same package/signing key; Corbin should tap Install once on his phone to confirm the in-place update keeps chats/memory/skills.
- The local model Test was proved against a local OpenAI-compatible stub, not against a real Ollama/Qwen model on Corbin's laptop. Corbin needs to run `ollama pull huihui_ai/qwen3-abliterated:8b` and press Test on the laptop.
- Installs already on 0.7.0 / 1.21.5 must be updated once by hand to 0.8.0 / 1.22.0 because the old builds do not contain the updater; after that the cards handle future updates.
- Criterion 2 (helper URL choice and search-page timeouts) was not touched; it stays parked on purpose.
