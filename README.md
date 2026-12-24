# Fixer

Corbin's personal mobile agent for Android. It is a chat app with an agent loop: the model plans, calls tools, sees the results, and keeps going until the job is done.

Built and signed in the cloud by GitHub Actions. No desktop needed.

## Install

1. Open the latest release: <https://github.com/thatscorb98-create/pocket-agent/releases/latest>
2. Download `pocket-agent.apk`.
3. On the phone, allow "Install unknown apps" for the browser or file app you use, then open the APK.
4. Open **Fixer**. Normal mode works right away. No key setup.

The APK contains the built-in model keys, so keep the APK link to yourself.

## The two modes

Switch with the **Normal / Abliterated** buttons at the top of the chat screen. The colours fade from one mode to the other.

### Normal mode

- Dark iMessage feel: deep black-blue background, soft blue sent bubbles, white cards with thin blue-grey borders, white text, hairline dividers, a small electric-blue pill at the top.
- Uses the built-in model. Keys are injected at build time from repo secrets (`GOOGLE_GEMINI_API_KEY`, `NVIDIA_API_KEY`). Gemini goes first (default `gemini-2.5-flash`), then NVIDIA (default `meta/llama-3.3-70b-instruct`).
- If a build has no key, the chat screen says so plainly. It does not fail silently.

### Abliterated mode (incognito)

- Near-black charcoal background, dark red cards with thin red outlines, dark red **Abliterated** pill, soft red glow on active states, **Incognito** badge. Same layout as Normal.
- Uses your own OpenAI-compatible endpoint: base URL, API key, and model id, set in **Settings**. The app calls `<base URL>/chat/completions`.
- If the endpoint is not fully set, the mode stays off and says so. It never falls back to the normal model.
- Nothing from the session is saved. The chat, the steps, the history, facts, tasks and notes stay in memory only and are never written to the memory database. Files written in this mode go to a temporary folder wiped on leaving. They are wiped when you leave the mode or close or leave the app. The in-app browser in this mode turns off cache, cookies, DOM storage, and saved form data (best effort; Android WebView is not a guarantee at the system level).

## Settings screen

- Shows the built-in key status (present or missing, never the key itself).
- Stores the custom endpoint for Abliterated mode. Keys are kept on the phone only.
- Has a button to clear the custom endpoint.

## What is in version 0.4.0

- **Durable memory on the phone** (SQLite in the app's own storage, no sign-in, no account, no cloud): tables `facts`, `tasks`, `messages`, `notes`.
- **Agent memory tools:** `remember(text)` and `recall(query)`. At the start of every Normal-mode turn Fixer gets up to 15 relevant facts plus the open tasks in its system prompt (small, under about 600 tokens).
- **Tasks that survive a restart:** every Normal-mode request is saved as an open task before the model is called, updated as steps run, and marked done or failed at the end. On app open, still-open tasks show as one plain line at the top of the chat ("2 tasks still open: ...") with a Continue button.
- **File tools:** `write_file(name, text)`, `list_files()`, `share_file(name)` (Android share sheet). The Attach button (and the `attach_files` tool) opens a picker for text and image files and sends the file to the model as a message part.
- **Notification tool:** `notify(title, text)` posts on the "Fixer" channel. It asks for permission on first use; if refused, Fixer says so plainly in the chat and carries on.
- **Ask-me tool:** `ask(text)` shows a question card with a text field in the chat. Fixer waits and gets Corbin's answer back as the tool result.
- **Incognito stays clean:** in Abliterated mode none of the tools write to facts, tasks, notes or messages on disk. Files written in that mode go to a temporary folder wiped when the mode ends.
- **"What I remember" screen:** in Settings, lists saved facts newest first, each with a Delete button. No meters, no debug panels.
- Chat history is kept in the messages table (last 40 messages restored on open in Normal mode).
- Version 0.4.0, versionCode 4. Same package id, same signing key as v0.3.0 / v0.2.0.

## What is in version 0.3.0

- Renamed to **Fixer** everywhere you see it (launcher, chat header, task switcher, Settings, browser). Package id and repo stay the same, so it installs over 0.2.0.
- Edge-to-edge layout on every screen: the header sits below the status bar and clock, the input row sits above the nav bar, and nothing is clipped by the display cutout, from small phones to tablets.
- The message box and Send button rise above the open keyboard (adjustResize + keyboard insets), and the chat scrolls to the newest message.
- Cleaner input row: Send has room at the right edge, less wasted header space.
- Built-in model keys, two modes with the colourways above and a colour fade on switch.
- Chat screen, live step list, agent loop, and the `open_url` browser tool.
- Settings screen for the custom endpoint only.
- Unit tests: reply parser, endpoint rules, incognito wipe rules, palette colours.

## Not built yet

- Background tasks: open tasks show on app open and continue when Corbin taps Continue; nothing runs while the app is closed.
- Clipboard, wait, screenshots + vision, form filling in the browser.
- The SSI / SSDI / SNAP run.

## Build in the cloud

Every push to `main` runs `.github/workflows/android.yml`. It:

1. checks that the key secrets are present (never prints values),
2. runs the unit tests,
3. builds `app-release.apk` with the keys injected into `BuildConfig`,
4. uploads `pocket-agent.apk` as the `pocket-agent-apk` artifact and attaches it to the release for the version in `app/build.gradle.kts`.

Repo secrets:

- `GOOGLE_GEMINI_API_KEY`, `NVIDIA_API_KEY`: built-in model keys (required for Normal mode)
- `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`: optional permanent signing key

Signing: without keystore secrets, CI uses a fallback key cached in GitHub Actions cache (`pocket-ci-keystore-v1`). If that cache is evicted, the next APK has a new key and will not install over the old app; uninstall first.

## Build locally

Needs JDK 17 and Android SDK 35 with build-tools 35.0.0.

```bash
GOOGLE_GEMINI_API_KEY=... NVIDIA_API_KEY=... gradle testDebugUnitTest assembleRelease --no-daemon
```

Set `KEYSTORE_FILE`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD` to sign with your own key. Otherwise the release build uses the debug key.
