# Proof - piece 30: team jobs with real sources and GitHub/webhook triggers

Date: 2026-12-26. Phone 1.29.0 (versionCode 48), desktop 0.14.0.

## Start

Backup branch `backup-before-p30-team-triggers` at main tip `eea64f644fd23a607e09908ad8c8bc38c8d36491`.

## What was built

- **Team jobs (phone)**: `Team.kt` checks that every accepted helper answer has a real page URL that loaded and readable text, rejects duplicate links, retries one failed or duplicate helper once with a different query and the failed links, returns early on a usable finding, and makes the Team findings report block. Duplicate URL reservation is atomic inside the retry loop, so two helpers that find the same link at the same time cause one retry on a different query. `TeamResearchRules` makes three different briefs and three different queries and starts three helpers first for a research or price question. If the helper model returns no real page URL, the helper runs its query and fetches the first readable result directly.
- **Triggers (phone)**: `Triggers.kt`, `TriggerRunner.kt`, `TriggersActivity.kt`, manifest entry and main menu row. GitHub issue opened, pull request opened and commit on a branch; uses the stored GitHub connection when signed in, and public repo events when the phone has no token. GitHub can answer a repo-events request with a 301 to the canonical repo URL (the repo is now `thatscorb98-create/rook`, and the old `pocket-agent` name redirects); Rook follows that redirect once. Webhook uses a private ntfy.sh link and token, shown once with Copy link, hidden after leaving, with New link and Turn off. Any saved instruction or workflow can be the target. Recent events show real times, what started and the result.
- **Triggers (desktop)**: `desktop/src/lib/triggers.js`, IPC, preload, renderer UI, tests; desktop version 0.14.0.

## Live proofs on the release APK

Tested release APK: downloaded from `v1.29.0` after Android run **51962356291** at commit `71d1aa6f42ab9a342a1504e2aa8b66c7bab1aa72` (success).

- Tested APK: `pocket-agent.apk`, size **5,143,493** bytes, sha256 `8c570daff2db102fc724ebc8ff0c3ae838f5a66b184afdae613645339f588962`.
- Installed with `adb install -r` on `emulator-5554`; dumpsys shows versionCode 48, versionName 1.29.0.
- Emulator logical screen 390x844 (physical 780x1688, density 320).

### 1. Live team job, exact prompt

Prompt typed: `find the best Cleveland auto repair shop pricing pages and what they charge for an oil change`

Result on screen on 71d1aa6f (`out/v1290/team_findings_71d1aa6f.png`):

- Team findings
  1. helper1: $27.18 for a basic oil change (Range: $24.36 - $30.00) - Link: https://autorepair.promatcher.com/cost/cleveland-oh-autorepair-costs-prices.aspx
  2. helper2: Conventional oil changes run $40-$80, and full synthetic ranges from $70-$130. - Link: https://thelandautorepair.com/cost-of-auto-repair-in-cleveland-oh-quick-answers-local-price-tips-and-5-faqs-to-help-you-save
  3. helper3: Conventional Oil Change $29.95 at 384 Auto Inc. - Link: https://pricemyfix.com/shops/384-auto-inc-30528
- Plain line on screen: **"3 of 3 helpers came back with a real source."**
- Logs show helper3 found a duplicate link, logged `HELPER helper3 RETRY with a different query (duplicate link)`, then returned the Dell's Mobile Auto Repair page, which the final report accepted; all three helpers returned real page URLs.
- Same exact prompt also returned 3 of 3 on the earlier release builds `15e29df8` (run 51954996184) and `0242d0a8` (run 51960342467); the `0242d0a8` screenshots are `out/v1290/team_findings_0242d0a8.png`, `team_top.png`; older screenshots `team_findings_final.png`, `team_1.png`, `team_findings.png`.

### 2. Live GitHub trigger

Repo typed in trigger: `thatscorb98-create/pocket-agent` (old name; GitHub redirects to `thatscorb98-create/rook`). Event: Issue opened. Saved instruction: `Tell me in one short line what opened and its title.`

- Real issue #1 created on GitHub at 2026-12-26T13:28:28Z triggered the phone release build through public GitHub events and ran the saved instruction. Proof screenshot: `out/v1290/triggers_github_check.png` (that early build showed the raw repo object in the summary; a text parsing bug was found and fixed).
- Real issue #2 created at 2026-12-26T13:57:50Z fired on release build `15e29df8`; screenshot `out/v1290/triggers_github_final_1.png`.
- **Final release proof on 71d1aa6f**: first poll set the cursor baseline to `31372244568`. Real issue #3 `Piece 30 final release proof` was created at 2026-12-26T14:45:33Z. GitHub published its `IssuesEvent` 24961790700 at 14:45:45Z; the next phone poll at 14:45:51 set cursor `24961790700`, fired the saved instruction and saved result `Opened https://github.com/thatscorb98-create/rook/issues/3, titled "Piece 30 final release proof · Issue #3 · thatscorb98-create/rook · GitHub".` The event summary is plain: `pocket-agent issue opened: GitHub issue opened in thatscorb98-create/rook: #3 Piece 30 final release proof`. Screenshot with this GitHub event and the webhook event together: `out/v1290/triggers_both_final.png`.

### 3. Live external webhook call

Proof screenshots: `out/v1290/webhook_link_shown_final.png`, `out/v1290/webhook_event_final.png`, `out/v1290/webhook_rotated_final.png` (build `15e29df8`), and `out/v1290/webhook_link_0242d0a8.png`, `out/v1290/webhook_event_0242d0a8.png` (build `0242d0a8`).

- Private link and token shown once on phone with a Copy link button.
- An external `curl` POST from the build VM to the ntfy.sh link with title "Rook live webhook proof" and text "Say hello from the outside webhook in one short line." started the saved instruction. On `0242d0a8` the link was `https://ntfy.sh/rook-1b597fd7b57d4cd7865c359e`; an external `curl` POST with title "Rook final webhook proof" started the run. That event (Dec 26, 14:31:43, Webhook, result "Hello from the outside webhook!") is saved in the same trigger list shown on 71d1aa6f in `out/v1290/triggers_both_final.png`.
- Trigger list showed real time, kind Webhook, summary, started Saved instruction, result. Link hidden after leaving and reopening the Triggers screen; New link made a new token and an external POST to the old link did not start a run or add an event; Turn off set the webhook off and Turn on / Make private link turned it back on.

### 4. Target and other checks

- Trigger target supports Saved instruction and Workflow; workflow selection lists workspace workflows and falls back to First money loop.
- Abliterated mode: triggers screen shows off and reads/writes nothing (code paths and tests).
- Event list shows real times only; no seeded events.

## CI runs and releases

- Android run **51962356291** at `71d1aa6f42ab9a342a1504e2aa8b66c7bab1aa72`: **success** (unit tests, release build, release updated). Tested APK: size 5,143,493 bytes, sha256 `8c570daff2db102fc724ebc8ff0c3ae838f5a66b184afdae613645339f588962`.
- Android run **51960342467** at `0242d0a85a3c1f54e50c3621b8ccdcb7b3fc89a2`: **success**. APK size 5,143,421, sha256 `22c196f26a5265d8430fdb6c5b1cbe4b4eecd3487ade3327105467daa68df2de`. Team duplicate retry live proof used this build.
- Android run **51954996184** at `15e29df8f287e8ce377914c6222445fbc570a60d`: **success**. APK size 5,143,229, sha256 `6af233777e281a020a9d9853e54d87563c972fa7c7e3068b5c62e7e4c590f9b8`.
- Earlier Android run **51953348434** at `0530f6be97ed534fb65c9289de793972f2b4409b`: **success** (team + public GitHub fallback, before repo name text fix). APK size 5,143,229, sha256 `55644b94374083a439b0350bea85a5875e15a2d1688ff38ded431c087b2aca43`.
- Desktop run **51951487489** at `ba6f3811c5a5a89251b1e3d1b66267156e52464d`: **success** (desktop tests and Windows build, desktop 0.14.0).
  - `Rook-0.14.0-win.zip`: size 121,820,406, sha256 `922f3408a68eb620bd31a7f91f94af5b2d0c2c9a073e284b5555e9501d523ac7`.
  - `Rook-Setup-0.14.0.exe`: size 87,960,271, sha256 `566e64f428029fabf246abf7c190b823b9311a8f3d2366e0295cfce2e72a1d41`.
- Docs commit after this file updates the same `v1.29.0` release APK; its digest changes because docs are packed in assets. The tested APK digest above is from run 51962356291. Final docs-build run id and digest: pending at the time of the proof run; the final report gives them.

## What passed

- Phone local `Piece30Test` + `TeamTest` passed after the atomic duplicate fix; CI run 51962356291 passed the full phone unit test suite on final code.
- Live team job: 3 of 3 helpers with real readable-source URLs on release APK at 390x844, including a live duplicate retry on the final build.
- Live GitHub trigger fired on real issue #3 on the final release APK, with plain repo name and readable result; visible with real time in the trigger list next to a real webhook event.
- Live external webhook call from outside the app started a run and showed in the trigger list; link shown once, hidden on reopen, rotate and off/on verified.
- Desktop CI tests and Windows build passed.

## What is still unverified

- Desktop Electron window and Windows installer runtime: no Electron or Windows runtime in this Linux VM. Desktop covered by unit tests (148 tests: 145 pass, 3 skipped as reported by the owner subagent) and the CI Windows build run 51951487489.
- Phone GitHub repo picker with a real signed-in GitHub token: the emulator has no GitHub login, so the live GitHub proof used public repo events without a phone token. The repo picker code path uses the existing GitHub connection when a token is present, covered by unit tests only.
- Webhook via a third-party service other than `curl` to ntfy.sh; all three trigger events are real.
- Physical phone; all phone checks ran on the API 35 emulator.
- Workflow-as-trigger-target live firing: instruction target proved live; workflow branch covered by code/tests, not fired live.
- Pull request opened and commit on branch live firing: issue opened proved live; the other two events covered by code/tests only.
