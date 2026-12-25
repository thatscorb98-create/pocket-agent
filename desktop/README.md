# Rook for Windows (desktop 0.2.0)

Rook 0.2.0 for Windows 10 and 11 x64. Same look, free models, tools and behaviour as the Rook Android app, and now the same shared memory as the phone. Plain JavaScript Electron app, no build step.

All desktop code is in this `desktop/` folder. One workflow, `.github/workflows/desktop.yml`, builds and releases it. No Android file is changed.

## Install (for Corbin)

1. Open the desktop 0.2.0 release: <https://github.com/thatscorb98-create/pocket-agent/releases/tag/desktop-v0.2.0>
   Direct installer link: <https://github.com/thatscorb98-create/pocket-agent/releases/download/desktop-v0.2.0/Rook-Setup-0.2.0.exe>
2. Download **`Rook-Setup-0.2.0.exe`** and run it. Choose the folder if you want, then Next and Install. Rook adds a Desktop shortcut and a Start menu shortcut.
   - Or download **`Rook-0.2.0-win-x64.zip`**, unzip it anywhere, and run `Rook.exe` (portable: nothing is installed).
3. Open **Rook**. The model keys and the shared-memory key are baked into the build. There is no key setup.
4. In **Settings** tap **Sign in to GitHub** once if the laptop is not signed in. The browser opens `github.com/login/device`; enter the code shown in Settings. No token typing. If GitHub is already connected on the phone, this is the only step needed on the laptop.

Windows may show "Windows protected your PC" because the installer is not code-signed. Click **More info** then **Run anyway**.

## What is in 0.2.0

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
- Existing tests: memory shape, tools, Abliterated, keys, agent, models, smoke.

## Build the Windows artifacts

The workflow runs on `windows-latest` on a push to `main` (when `desktop/` changes) or by manual dispatch. To build locally on Windows:

```powershell
cd desktop
npm ci
npm run dist
```

Output in `desktop\dist\`: `Rook-Setup-0.2.0.exe` (NSIS installer, x64) and `Rook-0.2.0-win-x64.zip` (portable zip).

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

## What is not in 0.2.0

- Laptop control (terminal, apps) is not built; it comes after this.
- Named bot switching on the laptop is not built yet; the synced bots are stored and shown in Memory.
- The desktop does not edit skills or bots; it stores, shows and re-shares the phone's records.
