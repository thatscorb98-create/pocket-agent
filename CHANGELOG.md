# Changelog

All versions of Fixer for Android (`com.corbin.pocketagent`). Newest first.

## 0.5.0 - 2026-12-24

Web hands, plus a live model check with the built-in keys.

### Web tools (the in-app browser now does the job)
The agent drives one real WebView through tools, one call at a time:

- `open_url(url)`: opens a page in the in-app browser. Returns URL, title and visible text.
- `read_page()`: returns visible text (cut at 3200 chars), links, form fields with label / name / id / type / value, and buttons.
- `click(target)`: clicks a link or button by visible text, id, name, or a close match. If a new page loads, returns its URL and title.
- `type_into(field, text)`: types into an input or textarea by label, name, id or placeholder using the real value setter and input/change events.
- `scroll(direction)`: `down`, `up`, `top` or `bottom`.
- `wait_for(text)` or `wait_for(ms)`: waits up to 10 seconds for text, or waits 0-10 seconds.
- `go_back()`: goes back in the browser history.
- `describe_screen()`: read_page plus URL and title ("a screenshot in words").
- `open_url(url)` on a domain without a scheme adds `https://`.

Rules: every tool returns a short plain text result; a failure starts with `Error:` and says why; every tool has a timeout (20-35 s for page loads, 10-20 s for commands, 10 s for text waits). The web view sits on its own screen with the same edge-to-edge insets and colours as the rest of the app; it never covers the chat. Page content goes to memory only if the model calls `remember()` itself.

Cookies live in the app's own WebView store so a sign-in can persist in Normal mode. In Abliterated (incognito) mode cookies, cache, DOM storage, database, saved form data and WebStorage are off or cleared when the session ends.

### Built-in models
- Gemini default changed from `gemini-2.5-flash` to `gemini-3.5-flash-lite`. On 2026-12-24 `gemini-2.5-flash` returned HTTP 404: "This model models/gemini-2.5-flash is no longer available to new users. Please update your code to use models/gemini-3.5-flash-lite for the latest features and improvements."
- NVIDIA fallback model changed from `meta/llama-3.3-70b-instruct` to `qwen/qwen4-35b-a3b`. On 2026-12-24 the old model returned HTTP 410 Gone ("reached its end of life on 2026-08-26").
- Normal mode now tries every built-in endpoint in order: Gemini first, then NVIDIA. A failure on one (for example Gemini `MALFORMED_FUNCTION_CALL`) falls through to the next, and the provider used is logged.
- The system prompt now tells the model to reply in plain text JSON and not use native function calling; without that line Gemini 3.5 Flash Lite answered tool tasks with finish reason `MALFORMED_FUNCTION_CALL`.
- Model log line (no secrets): `provider=... model=... http=... ms=... request=...`.

### Agent loop and tools
- Tool results are logged with their first 360 chars (`FixerTool: RESULT: ...`), so a page read is visible in logcat.
- `click` after a page load returns the new URL and title only, so the model calls `read_page` to read the result.
- Step limit raised from 8 to 12. The browser closes when the job finishes, so the chat with the step list is shown.

### Live model proof (release APK, real built-in keys, emulator)
- `Say hello to Corbin in one short line.` with the v0.5.0 release APK: provider `gemini`, model `gemini-3.5-flash-lite`, HTTP 200, 1806 ms, answer "Hello, Corbin!".
- Fallback also shown live: Gemini returned `MALFORMED_FUNCTION_CALL` on one turn, then provider `nvidia`, model `qwen/qwen4-35b-a3b` answered HTTP 200 in 14,806 ms and completed the task.
- Full httpbin form job run from one chat message with the real model (6 tool calls in order: `open_url`, `read_page`, `type_into custname`, `type_into comments`, `click "Submit order"`, `read_page`), final answer showed `"custname": "Corbin"` and `"comments": "Fixer test"` from the returned page.

### Tests and build
- 48 unit tests pass (new: `WebToolsTest` 6 tests; `EndpointsTest` now 6). Release APK built by GitHub Actions, tag `v0.5.0`, versionCode 5, versionName 0.5.0, same signing key as 0.2.0-0.4.0.

## 0.4.0 - 2026-12-24

Memory, tasks, files, notify and ask cards.

- SQLite memory (`fixer_memory.db`): `remember`, `recall`, facts and open tasks injected into the prompt.
- Tasks saved as open before the model call and shown after a restart with a Continue button.
- `write_file`, `list_files`, `share_file` (FileProvider share sheet), Attach button and `attach_files` (text and images).
- `notify(title, text)` on the "Fixer" channel, asks POST_NOTIFICATIONS on first use.
- `ask(text)` question card that waits for Corbin's answer.
- Incognito writes nothing to memory or files; temp files wiped on leaving.
- "What I remember" screen in Settings.

## 0.3.0 - 2026-12-24

- Renamed to Fixer (label, header, settings, browser); package id unchanged.
- Edge-to-edge insets on every screen; input row rises above the keyboard.
- Tidy chat input row.

## 0.2.0 - 2026-12-24

- Built-in model keys injected at build time; Normal mode works with no setup.
- Normal (black-blue) and Abliterated (dark red, incognito) modes with a colour fade.
- Custom OpenAI-compatible endpoint in Settings for Abliterated mode.
- In-app browser in Abliterated mode turns off cache, cookies and storage.

## 0.1.0 - 2026-12-24

- First Android app: chat screen, agent loop, `open_url`, Gemini + NVIDIA calls, GitHub Actions build with a stable CI signing key.
