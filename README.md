# Pocket Agent

Corbin's personal mobile agent for Android. It is a chat app with an agent loop: the model plans, calls tools, sees the results, and keeps going until the job is done.

Built and signed in the cloud by GitHub Actions. No desktop needed.

## Install

1. Open the latest release: <https://github.com/thatscorb98-create/pocket-agent/releases/latest>
2. Download `pocket-agent.apk`.
3. On the phone, allow "Install unknown apps" for the browser or file app you use, then open the APK.
4. Open **Pocket**.

## Add your model keys (on the phone only)

1. Tap **Settings** in the app.
2. Pick **Google Gemini** or **NVIDIA**.
3. Paste the API key. Change the model name only if you want another one.
4. Tap **Save**.

Keys are stored only in the app's private storage on the phone. They are never in this repo. `*.jks`, `local.properties` and `keystore.properties` are git-ignored.

Default models:

- Gemini: `gemini-2.5-flash` (free tier)
- NVIDIA: `meta/llama-3.3-70b-instruct` (free endpoints; change in Settings if needed)

## What is in this version (0.1.0)

- One chat screen: cream cards, navy outlines, your messages on the right, Pocket's on the left, compact live step list while the agent works.
- Real model calls to Gemini or NVIDIA (text) with the key from the phone's Settings screen.
- Agent loop: the model can ask for a tool, the app runs it, the result goes back to the model, and the loop ends when the model gives its final answer. Step cap is set in Settings (default 8).
- One working tool: `open_url`. It opens a page in the app's own browser, returns the page title and visible text to the model, and leaves the browser open so you can watch. Press **Back to chat** when you want to return.

## Not built yet

- Tool layer: read/write files, clipboard, notifications, wait, screenshots + vision, ask-the-user (password, SSN, submit approval), and form filling in the browser.
- Vision model calls (screenshots).
- Form-filling tools (click, type, select) in the in-app browser.
- The SSI / SSDI / SNAP run.

## Build in the cloud

Every push to `main` runs `.github/workflows/android.yml`. It builds `app-release.apk`, uploads it as the `pocket-agent-apk` artifact, and attaches it to release `v0.1.0` as `pocket-agent.apk`.

Signing: the workflow uses repo secrets when they are set. Without secrets it uses a fallback CI key that is cached in GitHub Actions cache. If that cache is evicted, the next APK has a new key and will not install over the old app; uninstall first.

Optional repo secrets for a permanent signing key:

- `KEYSTORE_BASE64`: base64 of the `.jks` file
- `KEYSTORE_PASSWORD`
- `KEY_ALIAS` (default `pocket`)
- `KEY_PASSWORD` (default same as store password)

## Build locally

Needs JDK 17 and Android SDK 35 with build-tools 35.0.0.

```bash
gradle assembleRelease --no-daemon
```

Set `KEYSTORE_FILE`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD` to sign with your own key. Otherwise the release build uses the debug key.
