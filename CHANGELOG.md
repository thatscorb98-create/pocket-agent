# Changelog

All versions of Fixer for Android (`com.corbin.pocketagent`). Newest first.

## 0.6.0 - 2026-12-24

Closes the v0.5.0 unverified list and adds agent-to-agent handoff.

### Web tools proven live on the emulator (390x844, release APK, built-in keys)
- Long page: Gutenberg Moby Dick text (`pg2701.txt`, 333,187 px): `scroll {"direction":"down"}` returned `Scrolled down. Page position 1446 of 333187 px.` and again `2892 of 333187 px.`; `describe_screen` returned URL/title/text; `wait_for {"text":"Call me Ishmael"}` returned `Found text "Call me Ishmael" on the page.`; `go_back` returned `Went back. Page: https://example.com/ (Example Domain).`
- Sign-in persistence: job 1 signed in on `the-internet.herokuapp.com/login` (`tomsmith`), clicked Login and read `/secure` ("You logged into a secure area!"). Job 2 opened `/secure` with no login and read "Logged in as tomsmith".
- Browser keyboard: job opened `httpbin.org/forms/post`; tapping the Customer name field opened the AOSP keyboard (`mInputShown=true`, `mIsInputViewShown=true`). URL bar stays at the top `[24,82][551,118]` and the form is visible above the keyboard; nothing is hidden behind it.
- Incognito: Abliterated web job on a debug build with a local OpenAI-compatible mock endpoint. Logs: `incognito browser: cookies refused, storage/cache/form data off`; httpbin `/cookies` returned `{"cookies": {}}`; `remember` returned `Not saved: incognito mode writes nothing to memory.`; `write_file` went to the temporary incognito folder. Leaving the mode wiped the temporary folder (directory gone), the documents folder held only `profileInstalled`, `fixer_memory.db` had facts 0 / tasks 0 / messages 0 / notes 0, and the WebView Cookies table had 0 rows; wipe log `httpbin cookie after=null`. Fixed a real gap found by this test: switching back to Normal now wipes the incognito temp folder and browser session at once, not only when the app closes.
- `upload_file(path, field)`: sets a file written by `write_file` on a file input (works for hidden inputs too, by building a `File` and `DataTransfer` in page JS, then firing input/change). Live job on `the-internet.herokuapp.com/upload`: `upload_file {"path":"resume.txt","field":"file-upload"}` returned `Set resume.txt (22 bytes) on name="file" id="file-upload" type=file.`; after `click Upload`, `read_page` showed `File Uploaded! resume.txt`. That run fell back from Gemini HTTP 503 (high demand) to NVIDIA `qwen/qwen4-35b-a3b` HTTP 200 and finished.

### Agent team: handoff between agents
- New tools: `spawn_agent(name, brief)` starts a named helper with its own chat loop, inbox and tools; `send_message(agent, text)` and `read_inbox(wait_ms)` pass messages both ways; `main` is the main agent.
- A helper shares the model, web tools, memory and file tools. When it finishes, its result arrives in the main inbox. The chat shows one short line per helper (`helper <name>: <brief>` then `helper <name> done: <line>` or `failed: <line>`), not the helper transcript.
- Abliterated helpers stay in memory only: no facts, tasks, messages, notes or lasting files.
- Guardrails: depth max 2 levels (main -> helper -> sub-helper); helper step cap 6; helper time cap 90 s; helper exception, step cap or time cap marks the helper task `failed` with a plain reason, sends "Carry on without it" to main, and main continues.
- `ModelClient` now uses cancellable OkHttp calls so the time cap can stop a stuck model call; `BrowserBridge` serializes browser commands with a mutex when helpers share one browser.
- Live job "check example.com and httpbin.org/html, tell me the title of each": main called `spawn_agent helper_example`, `spawn_agent helper_httpbin`, `read_inbox` twice; helpers each called `open_url`; `MSG helper_example -> main` and `MSG helper_httpbin -> main` logged; final answer listed "Example Domain" and "https://httpbin.org/html".
- Live dead-helper proof (debug build + scripted mock endpoint): helper `capped` hit its step cap -> chat line `helper capped failed: hit its step cap of 6 steps before finishing`, helper task row `failed` with that reason, main inbox got "Carry on without it", main task `done`, final reply carried on.
- Live helper failure on a bad domain: helper2 got `net::ERR_NAME_NOT_RESOLVED`, reported it, main still gave the example.com title and the failure reason.

### Regression checks on the emulator (release APK, real keys)
- Live answer: "Say hello to Corbin in one short line." -> Gemini `gemini-3.5-flash-lite` HTTP 200, 4044 ms, answer "Hello, Corbin! I'm Fixer, ready to help you get things done."
- httpbin form job submitted; `/post` showed `custname: Corbin` and `comments: Fixer regression`.
- Memory: "Remember that my favorite editor is Neovim." saved fact "Favorite editor: Neovim"; separate job "What is my favorite editor?" answered "Your favorite editor is Neovim." (one Gemini call, 4577 ms).
- Tasks after restart: `am force-stop` + reopen showed "1 task still open: Remember that my favorite editor is Ne..." with Continue and restored chat.
- Files/share/notify/ask: `write_file` + `share_file` opened the Android share sheet (`ChooserActivityLauncher`); `notify` posted "Fixer test / Notify works." on channel `fixer`; `ask` card took "green" and answered "Your favorite color is green."
- Normal dark black-blue screenshot and Abliterated dark red screenshot at 390x844; Fixer title, insets and keyboard verified.

### Tests, build and audit
- 57 unit tests pass (new: `TeamTest` 7; `WebToolsTest` now 8 with upload tests): AgentParserTest 7, EndpointsTest 6, MemoryTest 10, PalettesTest 2, SessionStoreTest 5, TeamTest 7, ToolsTest 12, WebToolsTest 8.
- GitHub Actions "Android build" run 51535792072 green on commit `0b88844` (main after sync): tag `v0.6.0`, release asset attached.
- Release APK from the public link: 3,228,223 bytes, SHA-256 `4617958bf1b096c409298616bc637b0028abe020855bd3222882038453385220`; package `com.corbin.pocketagent`, versionCode 6, versionName 0.6.0, label "Fixer".
- Signing cert SHA-256 `dfc2e79da5669ca59dfb7993b27d0d624703703841359d7e1995145856012eb9` (same as v0.5.0). Both built-in keys present and match v0.5.0; repo snapshot secret scan clean; `usesCleartextTraffic=false`; mock URL absent from release APK.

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
