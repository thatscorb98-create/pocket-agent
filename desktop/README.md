# Rook for Windows (desktop)

Rook 0.1.0 for Windows 10 and 11 x64. Same look, same free models and same behaviour as the Rook Android app, built on top of it. It is a plain JavaScript Electron app with no build step.

All desktop code is in this `desktop/` folder. One new workflow, `.github/workflows/desktop.yml`, builds and releases it. No Android file is changed.

## Install (for Corbin)

1. Open the latest desktop release: <https://github.com/thatscorb98-create/pocket-agent/releases/tag/desktop-v0.1.0>
2. Download **`Rook-Setup-0.1.0.exe`** (the NSIS installer) and run it. Choose the folder if you want, then Next and Install. Rook adds a Desktop shortcut and a Start menu shortcut.
   - Or download **`Rook-0.1.0-win-x64.zip`**, unzip it anywhere, and run `Rook.exe` (portable: nothing is installed).
3. Open **Rook**. The free model keys are baked into the build. There is no key setup.

Windows may show "Windows protected your PC" because the installer is not code-signed. Click **More info** then **Run anyway**.

## What is in 0.1.0

- **Chat screen** with the same look as the phone: dark black-blue **Normal** and dark red, no pink, **Abliterated**, same 24dp line icons, layered cards, bubbles, spacing. Streaming replies, **Copy** and **Retry**, and a **Normal / Abliterated** switch at the top.
- **Same models and routing as Android** (`src/lib/endpoints.js`, `src/lib/models.js`):
  - Normal: Gemini `gemini-3.5-flash-lite` first (`https://generativelanguage.googleapis.com/v1beta`), then NVIDIA `qwen/qwen4-35b-a3b` (`https://integrate.api.nvidia.com/v1`).
  - Abliterated: Kitani `qwen/qwen4-35b-a3b-abliterated` (`https://api.kitani.ai/v1`). It never falls back to the normal model.
  - Images: free Pollinations image API (`https://image.pollinations.ai/prompt/`, 768x768, no key, one image per 45 s).
  - The system prompt and Abliterated rules are copied from `Agent.kt`, with one added block that lists the desktop tools and says phone-only tools are not on the computer.
- **Abliterated mode**: saves nothing to memory, writes files only to a temp folder, and deletes those temp files when you leave the mode or close the app. Same as the phone.
- **Computer tools** (all in one module, `src/lib/tools.js`): `remember`, `recall`, `list_files`, `read_file`, `write_file`, `make_file` (md, txt, csv), `make_image`, `open_file`, `open_url` (fetch page text). `read_file` reads text, md, csv, xlsx, pdf, docx and images. Every made file shows a card; click it to open it with the default Windows app. Laptop control (terminal, apps) is not built; it can be added later in `tools.js`.
- **Memory** in `%APPDATA%\Rook\memory.json` with the same record shape as the phone's SQLite v4 database (bots, facts, tasks, messages, notes, skills; Rook is bot id 1). A **Memory** screen shows real facts and open tasks, or says plainly they are empty.
- **Settings**: no setup fields. Shows which keys are present (never the key itself), the models, where data lives, and one **Check connection** button that makes a real short model call for the current mode and shows the reply.
- One Rook identity for now. Named bots come in a later desktop update.

## Where Rook keeps things

| What | Where |
| --- | --- |
| Memory and chat history | `%APPDATA%\Rook\memory.json` |
| Files Rook makes | `Documents\Rook\` |
| Abliterated temp files (deleted on exit) | `%APPDATA%\Rook\incognito_files\` |

## Keys

Keys come from environment variables at build time: `GOOGLE_GEMINI_API_KEY`, `NVIDIA_API_KEY`, `KITANI_API_KEY`. They are never committed.

- CI: `.github/workflows/desktop.yml` writes `desktop/src/lib/keys.generated.js` from the repo secrets right before tests and packaging. That file is in `.gitignore`.
- Local: set the same environment variables before `npm start`. Environment variables win over `keys.generated.js`.
- Keys are never logged and only go to their own provider.

## Run from source (development)

Needs Node.js 20 or later.

```powershell
cd desktop
npm ci
$env:GOOGLE_GEMINI_API_KEY="..."   # optional locally, needed for Normal replies
$env:KITANI_API_KEY="..."          # optional locally, needed for Abliterated replies
npm start
```

## Tests

```powershell
cd desktop
npm test            # unit tests (node --test); smoke tests skip when no keys are set
npm run smoke       # real model call through the same code path; needs keys in the environment
```

What the tests cover: memory store shape and persistence (`memory.test.js`), tool routing and file rules (`tools.test.js`), Abliterated no-save and temp-file wipe (`abliterated.test.js`), key loading and endpoint routing (`keys.test.js`), agent loop and reply parsing (`agent.test.js`), streaming HTTP request shape against a local server (`models.test.js`), and a real model reply via the app code path (`smoke.test.js`, runs in CI with the repo secrets).

## Build the Windows artifacts

The workflow runs on `windows-latest` on a push to `main` (when `desktop/` changes) or by manual dispatch. To build locally on Windows:

```powershell
cd desktop
npm ci
npm run dist
```

Output in `desktop\dist\`: `Rook-Setup-0.1.0.exe` (NSIS installer, x64) and `Rook-0.1.0-win-x64.zip` (portable zip).

## How this maps to the phone app

| Phone (`app/src/main/java/com/corbin/pocketagent/`) | Desktop (`desktop/src/lib/`) |
| --- | --- |
| `Agent.kt` (`AgentPrompt`, `Agent.run`, `parseReply`) | `prompt.js`, `agent.js` |
| `Endpoints.kt`, `ModelClient.kt`, `ImageGen.kt`, `Settings.kt` (`BuiltInKeys`) | `endpoints.js`, `models.js`, `keys.js`, `tools.js` (`fetchImage`) |
| `Memory.kt`, `MemoryDb.kt` | `memory.js` |
| `FileStore.kt` | `files.js`, `readers.js` |
| `Tools.kt` | `tools.js` |
| `Palette.kt` | `src/renderer/styles.css` |

## What the phone sync piece must touch

When the later sync piece shares memory and chat history with the phone:

- **Phone DB**: `MemoryDb.kt` is at schema v4 (tables `bots`, `facts`, `tasks`, `messages`, `notes`, `skills`). A sync layer needs a stable per-row id/uuid and updated-at/device columns, or it should exchange whole rows keyed by the existing integer ids plus a device/origin marker to avoid id collisions.
- **Desktop store**: `%APPDATA%\Rook\memory.json` has `schema: 4`, `bots` (Rook id 1), `facts {id, botId, text, source, learnedAt}`, `tasks {id, botId, text, status, done, updatedAt}`, `messages {id, botId, role, content, createdAt}`, `notes {id, text, createdAt}`, `skills`. Field names match the SQLite columns in camelCase. A sync step can map 1:1 and merge on id + createdAt.
- **Settings sync**: the desktop has no phone Gmail/Calendar/SMS/photo-vision/scheduled jobs/bots screens yet; the sync piece only needs to carry memory and chat now.
- **Secrets**: model keys stay build-time only; do not put keys in the synced file.
