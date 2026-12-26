# Rook piece 26 proof (phone 1.25.0 / desktop 0.10.1)

Date: 2026-12-26. Backup branch `backup-before-p26-update-fallback` at `030565f36a3f252d1830885cd4cce739e431b2ed` (live main before any edit).

## What shipped

1. Automatic model fallback on phone and desktop: chosen model first, then Gemini, NVIDIA, Kitani. One retry on the same model, then switch. A provider that failed this turn is skipped for the rest of the turn, so it cannot loop. One plain step line says it switched and why. If all fail, one plain line gives the reason. Abliterated stays on its own endpoint only and saves nothing.
2. Readable step rows with the model's own short thinking above and a short result line below. Tool names and raw JSON are hidden by default behind a small **Details** toggle. Readable when a step fails.
3. Update check on open and on return (phone onCreate + onResume when 10 min passed or 30 s away; desktop app ready, focus, activate/second-instance), throttled, never during a turn or download, Skip honoured, no card in Abliterated.
4. One-time **What's new** card after an update, notes bundled offline (plus CHANGELOG parser), Close button, once per version, never in Abliterated. Works for upgrades from a build that did not save a seen version.
5. Version bump: phone 1.25.0 (versionCode 44), desktop 0.10.1 (tags `v1.25.0`, `desktop-v0.10.1`).

## CI and release assets

- Android run `51911445618` on commit `0ceb6b6f454f8182e62b843040012826f8f3fbea`: success (unit tests, release APK, release upload).
- Desktop run `51911441152` on commit `a3b036af93b14abaf391c18d07b2c0b196bbca2f`: success (tests, live image smoke, installer + zip, release upload).
- Earlier green runs on the same code before the one-time card fix: Android `51910551641` (`f1c5f09f`), Desktop `51910551617` (`f1c5f09f`).
- Release assets (downloaded 2026-12-26):
  - `v1.25.0/pocket-agent.apk`: 4,983,557 bytes, sha256 `8eea1c2bb3c503e2c054f0cb10bdd16be4f4ac2e2945f9adb104b08460b320ae`, `aapt` versionCode 44 versionName 1.25.0.
  - `desktop-v0.10.1/Rook-Setup-0.10.1.exe`: 87,920,198 bytes, sha256 `e6159ff12308247e50523a6fd80f331b9cc5fbf8b23f14974d47157b24f11e48`.
  - `desktop-v0.10.1/Rook-0.10.1-win.zip`: 121,772,392 bytes, sha256 `961478563410421ec644fbf48a0c6d86ded68e66c668d6a05d8f43994c500ffc`.

## Proofs

### Forced 503 fallback (test)

Phone `Piece26Test` (12 tests, all pass locally): `retryOnceThenSwitchAndFinishTaskOn503` calls Gemini twice on 503, emits the plain switch line, NVIDIA answers and the task finishes. `everyModelFailsEndsWithOnePlainLineAndNoRawDump` shows each provider tried twice and a single plain final line with no raw dump. Desktop `fallback.test.js`, `steps.test.js`, `whats-new.test.js` (12 focused tests pass; CI full suite green).

### Readable steps on the emulator (390x844)

`out/v1250/02_steps.png`, `07_two_step_rows.png`, `08_details_open.png`, `06_failed_page_row.png`: thinking above, plain label, short result, Details closed by default; no `open_url {...}` shown.

### Update check on return from recents

Quick 5 s return: no check. Away 35 s, reopened from recents: logcat `RookUpdate: check (return) ...: v1.99.0 ready`, stub GET received, update card shown, Skip hides it (`out/v1250/10_update_on_return.png`).

### What's new after install-over

Official v1.24.0 then v1.25.0 (`adb install -r`, version 43 -> 44). First start shows the card with five plain bullets and Close (`out/v1250/12_whats_new.png`); Close hides it; force-stop and start again shows no card (`out/v1250/14_whats_new_second_launch.png`).

## Still unverified

- No real Windows run or Windows screenshot; installer built and downloaded only. Desktop covered by tests.
- No physical phone; emulator only.
- Live provider fallback not forced; 503 proof is the JUnit and desktop tests.
- Abliterated no-card rule covered by tests, not a device screenshot.
