# Proof: piece 25 — Grok Bot parity audit, timers, team reliability (phone v1.24.0, desktop 0.10.0)

Date: 2026-12-26

## Backup and starting point

- Backup branch `backup-before-p25-grok-parity` points at `19c45fc7758afb7618ffb94f2135b8ad8c762978`, the live main tip before any piece 25 edit.
- `git log --oneline -5` and `git branch -a` showed no stopped voice work on main or on another branch. Local `VoicePhoneTest.kt` is old phone-control code, not voice talk. Nothing was removed.
- Voice talk was not started.

## Shipped source and builds

- Source commit: `d7e336a670` (tree pushed through a temporary workflow, since local repo has no remote).
- Workflow/docs commit: `938532ba3b23364f85cb74d18fe29d8edaffdff0` (Android and Desktop workflow updates; temp push workflow deleted).
- Tags and releases:
  - `v1.24.0` at `938532ba3b23364f85cb74d18fe29d8edaffdff0` — APK `pocket-agent.apk`, 4,968,765 bytes, sha256 `fe406a87fa114a38853fd5a3f19a6a2eef294bf7eed1a65d3532e0431d8edc9a`. `aapt dump badging` shows `versionCode='43' versionName='1.24.0'`.
  - `desktop-v0.10.0` at `938532ba3b23364f85cb74d18fe29d8edaffdff0` — `Rook-Setup-0.10.0.exe` 87,912,517 bytes, sha256 `880f5e6cc663db63e874f7cd6d1aa8e2c7042eb63cd8d8b54563cd79c0e6b624`; `Rook-0.10.0-win.zip` 121,764,896 bytes, sha256 `2dd5464a0fde4433b20ddf5123959f372d10f88cddbce06b9018cfea9d46b9fa`.
- CI:
  - Android build run `51904509903` — success (unit tests, release APK, release upload).
  - Desktop build run `51904509895` attempt 2 — success. Attempt 1 passed unit tests but failed the old live image smoke test because Pollinations returned HTTP 503 at that moment; rerun passed. No test was weakened.

## Audit

`docs/GROK-PARITY.md` is committed. It was written from the official pages read directly: `docs.grok.com/grok-bot` overview, bots, chat-and-collaboration, files-and-results, skills-routines-and-automations, routine-triggers, computer-and-apps, mobile. `x.ai/news`, `grok.com/pricing` and `grok.com/grok-bot` could not be read and are marked so. The doc notes the "SpaceXSI" wording caveat.

Main findings: Rook has named bots, group/team jobs, skills via long-press, search, library, routines/automations, file reading/making, GitHub connector, approvals, cloud computer on GitHub Actions, image generate/edit, phone-laptop sync, laptop control, in-app updates and live browser card. The biggest missing free feature was alarms/timers/one-shot reminders, now added. Reliable team jobs were partial. Still missing items are listed in order at the end of the doc.

## Local tests

- Phone: `Piece25Test` (17 tests: parseWhen one-shot and repeat forms, minimum 15 minutes, nextFire daily/weekdays/weekly/minutes, reboot re-arm, Abliterated refusal, team retry rules) passed together with `TeamTest` and `DelegationTest`.
- Desktop: 13 timer tests passed; focused suites 32 pass. The old tools test has a missing `xlsx` module failure locally, unrelated to this piece; the full suite passed in Windows CI.

## Phone timer proof at 390x844 (emulator, mock model)

The mock-model debug build was used only to make tool calls deterministic and free. Screenshots are in `out/v1240/` next to this proof:

- `02_reminder_set.png` — user says "remind me in 1 minute to call the surgeon"; tool call `set_timer` saved timer #1 as one-shot at `fire_at` about 60 s ahead; reply confirmed in plain words.
- `03_timer_notification.png` — notification on channel "Rook timers", title "Rook timer", text "call the surgeon", arrived at 05:34:54 for a 05:34:52 target.
- `04_tap_notification.png` — tapping the notification opened Rook chat with "call the surgeon" in the prompt box.
- `05_repeat_set.png`, `06_timers_list.png` — repeat timer "stretch" (`every 30 minutes`) created through chat; Timers list in Routines screen shows its next fire time and Pause / Test now / Delete buttons.
- `07_timers_paused.png` — Pause set `enabled = 0` in the SQLite `timers` table.
- `09_timers_resumed.png` — Resume set `enabled = 1` and a new next fire time.
- `08_test_now.png` — Test now posted a "Rook timer" notification.
- `10_timer_deleted.png` — Delete removed the timer; `timers` table was empty afterward.

Reboot re-register was checked by unit test (`rearmAll`), not by an emulator reboot.

## Live team-job proof (release APK, real model)

`out/v1240/11_release_home.png`, `12_team_running.png` and `13_team_mid.png` show the release APK with Corbin's exact prompt:

"Okay I want you to split into 3 agents and do multiple different research on how to make an Instagram blow up then all work together and come up with a conclusion"

The job ran three helpers. Helpers 1 and 2 were spawned and opened pages; the final reply reported:

- "Helper 2 successfully retrieved AI overview search results highlighting Reels metrics, while Helper 1 and Helper 3 timed out or hit missing pages on their initial search navigation."
- Sources listed: one URL, `https://www.google.com/search?q=Instagram+Reels+growth+strategy+viral+tips` (a search result page, not a single article).
- "Not covered: Detailed current SEO and algorithm hacks for 2025 due to helper timeouts and page errors on secondary links."

Result: **1 of 3 helpers returned sourced findings** (and that source was a search page). 2 of 3 helpers failed. This is the same count as PROOF-v1210 criterion 2, so the reliability fix (helper prompt rules, 50 s hard stop, one retry with a smaller brief) is built and unit-tested, but it is **not proven live**. `docs/GROK-PARITY.md` item 3 remains open.

## Not verified

- Real Windows notification display (no desktop session here); desktop CI and 13 timer unit tests pass. Corbin can run a timer in the desktop app to confirm the toast.
- Phone reboot re-register on a real phone/emulator (unit tested only).
- Exact-alarm permission path on a real phone (code handles exact when allowed, else WorkManager with a late note; test uses the rule).
- Team-job reliability live: 1 of 3 sourced helpers, described above.
- Google connection and own email remain blocked/needs paid service, as before.
