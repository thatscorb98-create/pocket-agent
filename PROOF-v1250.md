# Rook piece 26 proof (phone 1.25.0 / desktop 0.10.1)

Date: 2026-12-26. Backup branch `backup-before-p26-update-fallback` at `030565f36a3f252d1830885cd4cce739e431b2ed` (live main before any edit).

## What shipped

1. Automatic model fallback on phone and desktop: chosen model first, then Gemini, NVIDIA, Kitani. One retry on the same model, then switch. A provider that failed this turn is skipped for the rest of the turn, so it cannot loop. One plain step line says it switched and why. If all fail, one plain line gives the reason. Abliterated stays on its own endpoint only and saves nothing.
2. Readable step rows with the model's own short thinking above and a short result line below. Tool names and raw JSON are hidden by default behind a small **Details** toggle. Readable when a step fails.
3. Update check on open and on return (phone onCreate + onResume when 10 min passed or 30 s away; desktop app ready, focus, activate/second-instance), throttled, never during a turn or download, Skip honoured, no card in Abliterated.
4. One-time **What's new** card after an update, notes bundled offline (plus CHANGELOG parser), Close button, once per version, never in Abliterated. Works for upgrades from a build that did not save a seen version.
5. Version bump: phone 1.25.0 (versionCode 44), desktop 0.10.1 (tags `v1.25.0`, `desktop-v0.10.1`).

## CI and release assets

- Final Android run `51912201439` on commit `8dbeb902b902f9cbd91d5bfcff9a39ff005ac47e` (docs-only proof commit after source `0ceb6b6f`): success. The final downloaded APK was checked: 4,983,557 bytes, sha256 `034aa60211b395da146fb393e846785934eaafd16e4affc34e909eb6772c7f1a`, versionCode 44 versionName 1.25.0, What's new card shown on install-over and not on second launch.
- Android run `51911445618` on commit `0ceb6b6f454f8182e62b843040012826f8f3fbea`: success (unit tests, release APK, release upload).
- Desktop run `51911441152` on commit `a3b036af93b14abaf391c18d07b2c0b196bbca2f`: success (tests, live image smoke, installer + zip, release upload).
- Earlier green runs on the same code before the one-time card fix: Android `51910551641` (`f1c5f09f`), Desktop `51910551617` (`f1c5f09f`). Failed early runs: `51910143155` (Android dispatched on old commit with no changes) and `51910143023` (Desktop upload path before the name-pattern fix).
- Release assets (downloaded 2026-12-26):
  - `v1.25.0/pocket-agent.apk`: 4,983,557 bytes, sha256 `8eea1c2bb3c503e2c054f0cb10bdd16be4f4ac2e2945f9adb104b08460b320ae`, `aapt` versionCode 44 versionName 1.25.0.
  - `desktop-v0.10.1/Rook-Setup-0.10.1.exe`: 87,920,198 bytes, sha256 `e6159ff12308247e50523a6fd80f331b9cc5fbf8b23f14974d47157b24f11e48`.
  - `desktop-v0.10.1/Rook-0.10.1-win.zip`: 121,772,392 bytes, sha256 `961478563410421ec644fbf48a0c6d86ded68e66c668d6a05d8f43994c500ffc`.

## Proofs

### Forced 503 fallback (test)

Phone `Piece26Test` (12 tests, all pass locally; full phone suite 324 tests pass):
- `retryOnceThenSwitchAndFinishTaskOn503`: Gemini returns `Gemini error 503: Service Unavailable`; the code calls Gemini twice (one retry), emits one switch line `Gemini did not answer (busy right now). Switching to NVIDIA and trying again.`, NVIDIA answers with the tool call and final answer, and the task ends with `Here is the INSA menu...`. The step row is `Opening page: insa.com menu`, with no tool name or JSON.
- `everyModelFailsEndsWithOnePlainLineAndNoRawDump`: calls are exactly Gemini, Gemini, NVIDIA, NVIDIA, Kitani, Kitani (no loop); output starts `I could not get an answer from any model.` and contains neither `Model call failed`, `503`, nor `{`.

Desktop `fallback.test.js`, `steps.test.js`, `whats-new.test.js` (12 focused tests, all pass; full desktop CI run green): same retry-once, switch order, skip-failed, no-loop, plain lines, thinking and one-time card rules.

### Readable steps on the emulator (390x844, API 35, mock model)

- `out/v1250/02_steps.png`: live step row `Opening page: insa.com willoughby hills` with thinking `I need the shop menu page first`, result line `Page loaded: Page Not Found - Insa`, and a closed **Details** toggle. No `open_url {...}` line.
- `out/v1250/07_two_step_rows.png`: two steps with thinking above and results below: `Saving a note` / `Saved` and `Writing a note: insa-menu.txt` / `Note saved`, plus the search step `Searching the web for: INSA Willoughby Hills flower menu`. Fits above the composer, no overlap.
- `out/v1250/08_details_open.png`: tapping **Details** shows the raw call `remember {"text":"..."}` only after the tap; closed by default.
- `out/v1250/06_failed_page_row.png`: failed page shows `That page failed to load. Trying another.`

### Update check on return from recents (emulator, debug build with local GitHub stub)

- Quick return after 5 seconds: no `RookUpdate` log and no HTTP request to the stub.
- Away 35 seconds (06:37:25 to 06:38:02 UTC), reopened from recents by tapping the Rook card: logcat `I RookUpdate: check (return) at 1798267125698: v1.99.0 ready`; the stub received `GET /repos/thatscorb98-create/pocket-agent/releases?per_page=30`; the update card showed `Rook 1.99.0 is ready` with **Update** and **Skip** (`out/v1250/10_update_on_return.png`). Tapping **Skip** hid the card immediately.

### What's new after install-over (official release APKs on emulator)

- Installed official `v1.24.0` then `adb install -r` official `v1.25.0` (versionCode 43 -> 44; firstInstallTime 06:54:39, lastUpdateTime 06:54:44).
- First start: card `What's new in Rook 1.25.0` with five plain bullets and **Close** (`out/v1250/12_whats_new.png`).
- Tapping **Close** hid it (`out/v1250/13_whats_new_closed.png`).
- Force-stop and start again: no card (`out/v1250/14_whats_new_second_launch.png`); logcat `I RookUpdate: check (open) ...: up to date`.
- After the docs-only proof commit, CI rebuilds the same source; the final Android run ID and final APK sha256 are in the final reply.

## Still unverified

- No real Windows machine here: the installer was built and the release assets downloaded, but it was not run on Windows; no Windows Electron screenshot was captured. Desktop visual rows are covered by unit tests and the shared stylesheet only.
- No physical phone; all phone UI proofs ran on the 390x844 emulator.
- Real fallback against live Gemini/NVIDIA/Kitani was not forced here; the 503 switch proof is the JUnit test and desktop test.
- Abliterated no-card and own-endpoint-only rules are covered by unit tests, not by a device screenshot.
