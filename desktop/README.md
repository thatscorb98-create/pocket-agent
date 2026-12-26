# Rook for Windows (desktop 0.10.1)

Rook 0.10.1 for Windows 10 and 11 x64. Same look, free models, tools and behaviour as the Rook Android app, the same shared memory as the phone, Save as skill with a long-press menu, laptop control, and agent delegation between bots. Plain JavaScript Electron app, no build step.

All desktop code is in this `desktop/` folder. One workflow, `.github/workflows/desktop.yml`, builds and releases it. No Android file is changed.

## Install (for Corbin)

1. Open the desktop 0.6.0 release: <https://github.com/thatscorb98-create/pocket-agent/releases/tag/desktop-v0.6.0>
   Direct installer link: <https://github.com/thatscorb98-create/pocket-agent/releases/download/desktop-v0.6.0/Rook-Setup-0.6.0.exe>
2. Download **`Rook-Setup-0.6.0.exe`** and run it. Choose the folder if you want, then Next and Install. Rook adds a Desktop shortcut and a Start menu shortcut.
   - Or download **`Rook-0.6.0-win.zip`**, unzip it anywhere, and run `Rook.exe` (portable: nothing is installed).
3. Open **Rook**. The model keys and the shared-memory key are baked into the build. There is no key setup.
4. In **Settings** tap **Sign in to GitHub** once if the laptop is not signed in. The browser opens `github.com/login/device`; enter the code shown in Settings. No token typing. If GitHub is already connected on the phone, this is the only step needed on the laptop.

Windows may show "Windows protected your PC" because the installer is not code-signed. Click **More info** then **Run anyway**.

## What is in 0.14.0

- Triggers tab: start a run without typing.
- GitHub trigger: pick a repository, then start a run when an issue opens, a pull request opens, or a commit lands on a branch. Uses the GitHub connection in Settings.
- Webhook trigger: Rook shows a private link and token once, with Copy. Any service that calls the link starts the run and passes in the posted text. Turn it off or make a new link at any time.
- Any trigger can start a saved instruction or any saved workflow.
- Recent trigger events show real times, what fired and what it started.
- Abliterated mode shows triggers off and reads or writes nothing.

## What is in 0.13.0

- **Dashboard tab**: the same Local Reach Workshop dashboard as the phone, using the same saved workspace and shared calculation. Short summary row, Money, Funnel, Runs, Work, Money over time chart in a two-column desktop layout, Refresh button and tap-through detail card with real items and links. Abliterated shows it as off and reads nothing.
- **Honest data**: zeros stay until real data exists; unknown numbers show a dash with one line; no estimated dollar figures. New runs save their length and status for the average run length.
- **Version**: 0.13.0 (tag `desktop-v0.13.0`).

## What is in 0.10.1

- **Automatic model fallback**: when a model returns 503 or 429, times out, sends an empty reply or cannot connect, Rook retries it once, then switches to the next model (chosen first, then Gemini, then NVIDIA, then Kitani) and continues the same task. A failed provider is skipped for the rest of the turn, so it cannot loop. One plain step line says it switched and why. If every model fails, one plain line gives the reason. Abliterated mode stays on its own endpoint only.
- **Readable steps**: every tool call is a plain row such as "Opening page: insa.com menu", with the model's short thinking above it and a short result line after. The tool name and raw JSON are hidden by default. A closed **Details** toggle shows the raw call for debugging.
- **Update check on return**: checks on app ready, window focus and activate/second-instance, throttled (10 minutes, or 30 seconds away). Never interrupts a running job or a download. **Skip** hides that version. No update card in Abliterated mode.
- **What's new card**: one-time card after an update, with bundled offline notes for the installed version and a Close button. Not shown again for the same version, never in Abliterated mode.
- **Version**: 0.10.1 (tag `desktop-v0.10.1`).

## What was in 0.6.0

- **Real pictures and edits (piece 15)**: `make_image` generates a picture from Corbin's words or edits an existing picture (`source` names a picture in Rook's folder). Same unified tool as the phone. Pollinations Free API Classic is live and keyless, model `sana`, 768x768 max; size/style words like `wide`, `portrait`, `4:3` and `small` are honoured. Edits rewrite the instruction and source picture into one prompt with the baked Normal vision model, then generate with `sana` (true img2img is not available with baked keys). Failing steps are named (`source picture`, `image generation`, `image edit`) and errors never leave a text stand-in.
- **Chat and Memory**: real image thumbnail in file cards, click opens a full-size lightbox, saved to Rook's folder under Documents, Memory shows Rook files and shared synced file records. `rook:fileDataUrl` serves safe base64 previews only for images inside Rook's folders.
- **Tests**: `test/tools.test.js` covers edit wiring, size words, failing-step errors and no file on failure.

## What was in 0.5.0

- **Save as skill (piece 14)** (`src/lib/skills.js`, `src/lib/memory.js`): long press a finished reply (pointer hold ~520 ms or right-click) to open a small menu over it: **Save as skill**, **Copy**, **Delete**. Error replies and Abliterated replies get only **Copy** and **Delete**. Save as skill opens one short bottom sheet with Name filled from the job and Steps filled from the turn's tool steps or the reply, both editable, and one **Save** button; `whenToUse` is stored empty in the existing `skills` store and synced with the phone.
- **Rook offer**: when a Normal turn is a worked repeatable method (two or more completed steps or three or more ordered lines and the model signals it), a green line appears under the reply: `Save this as a skill?` with **Save** and **No**. Never for chat, a question or a failed turn; at most once per turn. Abliterated never offers or saves and leaves store hashes unchanged.
- **Tests**: `test/skills.test.js` (7 tests) covers the menu, prefilled sheet draft and validation, offer rule, `OFFER_SKILL:` parser, Abliterated store hash block, normal save shape, and skill sync both ways through the shared `skills` store. Full suite plus existing sync/control/delegation tests.

## What was in 0.4.0

- **Agent delegation (piece 13)** (`src/lib/delegation.js`, `src/lib/tools.js`): same rules as the phone. `delegate_to_bot` (bot name or id, plain task, optional text and file names) and `join_delegations`. The target bot runs in its own bot chat with its own memory and tools; only the task and result cross. At most 3 handed-out pieces at once, depth cap 2 (loops refused), 60 s timeout per piece and 65 s join timeout.
- **Hand-off lines and bot chat**: the caller chat shows `→ <bot> took: <task> · running/done/timed out`; tap it to open that bot's chat. `rook:botChat` IPC and a bot chat view show the target's synced `bot_messages`. Memory shows a Hand-offs section. Hand-off lines are saved with the chat.
- **Sync**: hand-offs are reserved `dlg-` records inside the existing `tasks` kind, shared with the phone. Desktop mirror skips `ctl-` and `dlg-` in user tasks.
- **Abliterated**: never delegates, never accepts, never sees a hand-off; local/remote hashes, request count and control state unchanged.
- **Laptop control**: a handed-out piece can send a control order; it still shows the approval card on the laptop and requires Corbin's approval.
- **Tests**: `test/delegation.test.js` (9 tests) covers cap, depth, timeout, join, Abliterated block and store round trip. Full suite plus the existing sync/control tests.
- Everything from 0.3.0 (laptop control, shared memory, GitHub sign-in) stays.

## What was in 0.3.0

- **Laptop control from the phone (OFF by default)** (`src/lib/control.js`, `src/lib/control-log.js`):
  - Settings has one switch: **Let Rook control this laptop**. It starts OFF. When OFF, phone orders do nothing and the phone row shows Control: OFF.
  - Orders, results, Stop and laptop status travel as reserved `ctl-` records inside the existing `tasks` kind of the same encrypted sync store. No new kind and no change to crypto.
  - Every order shows an approval card on this laptop first, with the exact command, full file path, URL or app. **Approve** runs it once; **Deny** sends denied back to the phone and nothing runs. Denials are never retried silently.
  - Only six actions are allowed: list folder, read a file, write a file, run a terminal command, open an app, open a URL. Registry, admin, uninstall and any other action are refused before approval.
  - Commands run one at a time, have a 60 second timeout, and output is capped at 4,000 characters before it goes to the phone.
  - A red **STOP** button is in Settings (and in the phone Laptop screen). Stop kills the running command, blocks pending approvals, and refuses new orders until the switch is turned off and on again.
  - Activity log in Settings: time, what was asked, what ran, the result and who approved it. Kept as JSON Lines in `%APPDATA%\Rook\control\activity.log`; the last 200 lines are kept.
  - **Abliterated** never controls the laptop: it never sends, reads, runs or logs. Any approval card is closed and a running command is killed when you switch to Abliterated; no control state, store or log is read or written.
  - The phone Laptop screen shows one row: laptop name, Connected/Disconnected, Control ON/OFF (stopped), last action and result, plus buttons for the six actions and a red STOP.
- **Shared memory with the phone** (`src/lib/sync.js`, `src/lib/sync-service.js`):
  - Same private GitHub repo `pocket-agent-sync` (created from inside the app on first sync if it is missing), same seven kinds (`chats`, `messages`, `memory`, `bots`, `skills`, `tasks`, `files`), same plain JSON local files (`%APPDATA%\Rook\sync\{kind}.json`), same encrypted remote files (`store/{kind}.json.enc`).
  - Same AES-GCM encryption with the baked build key (`ROOK_SYNC_KEY`, stable fallback `rook-sync-key-v1-4f8a2c91d7b35e60`), format `R1:<base64 iv+ciphertext+tag>`, key = SHA-256 of the build key. Same `updatedAt` last-write-wins, tombstones kept, union merge, 409/422 conflict retry.
  - Desktop `%APPDATA%\Rook\memory.json` rows are mirrored to and from the shared records, like `SyncDbMirror.kt` on the phone. Existing local chats, facts, tasks, bots and skills push on first sync; phone chats, facts, bots and skills pull into the laptop.
  - On open: pull. In front: pull every 60 s while the window has focus. After each finished Normal turn and after a saved or deleted memory/bot/skill: push after a 400 ms debounce. Failures retry quietly after 15 s with no toast.
  - **Abliterated** pulls, pushes and writes nothing to the store (also blocks an in-flight pass). **No GitHub token**: the laptop still chats locally and Settings shows one quiet line: `Not signed in to GitHub. Chats stay on this laptop.`
- **GitHub sign-in** (`src/lib/github.js`): the same one-tap device flow as `GitHubConnector.kt` (same public client ID, scope `repo workflow`, GitHub device endpoints). Settings shows the signed-in account in the status line: `Last sync: Dec 25, 08:21 · Signed in as @corbin`, plus **Sync now**.
- **Screens**: Memory now shows Facts (with Delete), Open tasks, Chats, Bots and Skills from the shared store. Settings has a Sync card with the status line, **Sync now** and **Sign in to GitHub** when no token. Normal dark black-blue iMessage look and dark red Abliterated look (no pink) are unchanged from 0.1.0.
- Everything from 0.1.0 stays: chat, streaming, Copy/Retry, Normal/Abliterated switch, same models and routing, computer tools, files, Abliterated temp wipe.

## Where Rook keeps things

| What | Where |
| --- | --- |
| Memory and chat history (desktop rows) | `%APPDATA%\Rook\memory.json` |
| Shared sync store (plain JSON, one file per kind, plus ids/prefs) | `%APPDATA%\Rook\sync\` |
| Laptop control state and activity log (last 200 lines) | `%APPDATA%\Rook\control\` |
| GitHub token and login (this laptop only) | `%APPDATA%\Rook\github.json` |
| Files Rook makes | `Documents\Rook\` |
| Abliterated temp files (deleted on exit) | `%APPDATA%\Rook\incognito_files\` |

## Keys

Keys come from environment variables at build time: `GOOGLE_GEMINI_API_KEY`, `NVIDIA_API_KEY`, `KITANI_API_KEY`, `ROOK_SYNC_KEY`. They are never committed.

- CI: `.github/workflows/desktop.yml` writes `desktop/src/lib/keys.generated.js` from the repo secrets right before tests and packaging. That file is in `.gitignore`.
- If `ROOK_SYNC_KEY` is not set, both the phone and the desktop use the same stable fallback key, so they still read each other's store.
- Local: set the same environment variables before `npm start`. Environment variables win over `keys.generated.js`.
- Keys are never logged and only go to their own provider. The sync key is never shown on screen.

## Run from source (development)

Needs Node.js 20 or later.

```powershell
cd desktop
npm ci
$env:GOOGLE_GEMINI_API_KEY="..."   # optional locally, needed for Normal replies
$env:KITANI_API_KEY="..."          # optional locally, needed for Abliterated replies
npm start
```

For a local mock GitHub API (proof only), set `ROOK_GITHUB_API_BASE=http://127.0.0.1:18091`.

## Tests and shared fixtures

```powershell
cd desktop
npm test            # unit tests (node --test); smoke tests skip when no keys are set
npm run smoke       # real model call through the same code path; needs keys in the environment
```

`test/sync.test.js` covers:
- **Phone fixture -> desktop**: `test/fixtures/phone-store/` was written by the Rook phone v1.11.0 app on the Android emulator through its real `Sync.kt` path (including a memory delete tombstone and a live fact). Desktop decrypts every kind, matches the phone canonical bytes, reads the records back, and pulls them into desktop memory (chats, facts, bots, tasks; tombstones stay).
- **Desktop -> phone**: `test/fixtures/desktop-store/` was written by the desktop v0.2.0 code path (encrypted, all seven kinds). The phone `Sync.kt` code decrypted and read it during development (temporary phone test, not committed because the phone app is not changed in this piece).
- Two desktop instances against one remote: chat appears on the other, memory appears on the other, delete removes it via tombstone, both-write keeps both.
- Failed push keeps local data whole and quiet retry pushes after the network returns; 409 conflict retry keeps the other record; Abliterated leaves local sync hashes, remote file hashes, request count and memory unchanged; no-token local chat writes no sync files; device flow and private repo creation.
- LWW, tombstones and no-loss merge rules.
- Laptop control (`test/control.test.js`): activity log writer/reader keeps the last 200 lines and skips damaged lines; approve runs once with exact command or full path; deny runs nothing and is not retried; default switch OFF does nothing; unsupported actions refused; commands one at a time; timeout ends a long command; output cap; Stop kills the command and refuses new orders until switch off/on; Stop from the phone; Abliterated leaves store and log hashes unchanged.
- Existing tests: memory shape, tools, Abliterated, keys, agent, models, smoke.

## Build the Windows artifacts

The workflow runs on `windows-latest` on a push to `main` (when `desktop/` changes) or by manual dispatch. To build locally on Windows:

```powershell
cd desktop
npm ci
npm run dist
```

Output in `desktop\dist\`: `Rook-Setup-0.6.0.exe` (NSIS installer, x64) and `Rook-0.6.0-win.zip` (portable zip).

## How this maps to the phone app

| Phone (`app/src/main/java/com/corbin/pocketagent/`) | Desktop (`desktop/src/lib/`) |
| --- | --- |
| `Agent.kt` (`AgentPrompt`, `Agent.run`, `parseReply`) | `prompt.js`, `agent.js` |
| `Endpoints.kt`, `ModelClient.kt`, `ImageGen.kt`, `Settings.kt` (`BuiltInKeys`) | `endpoints.js`, `models.js`, `keys.js`, `tools.js` (`fetchImage`) |
| `Memory.kt`, `MemoryDb.kt` | `memory.js` |
| `Sync.kt` (rules, crypto, store, remote, engine, mirror, manager) | `sync.js`, `sync-service.js` |
| `GitHubConnector.kt` (device flow, token store) | `github.js` |
| `FileStore.kt` | `files.js`, `readers.js` |
| `Tools.kt` | `tools.js` |
| `Palette.kt` | `src/renderer/styles.css` |

## What is not in 0.6.0

- Named bot switching outside a hand-off is not built yet; the synced bots are stored and shown in Memory, and a hand-off line opens the target bot chat.
- The desktop saves skills from replies and shows them in Memory; it does not edit bots or edit/delete saved skills.
- Laptop control has no registry, admin or uninstall actions by design.
