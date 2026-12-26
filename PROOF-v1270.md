# Piece 28 proof: phone 1.27.0 and desktop 0.12.0

Date: 2026-12-26. All times are UTC.

## Releases and builds

- Phone `1.27.0` (versionCode 46). Release `v1.27.0`, final code commit `484943051af50a5b16011bec7b3c5c726d033e6f` (no temp workflows).
  - Tested Android CI run: **51937067697**, completed **success** at 2026-12-26T10:56:12Z.
  - Tested asset `pocket-agent.apk`: **5,085,625** bytes, SHA-256 `85d8cbdfd671addd9e8156ec39fd61aea60872e7687798f37908bd4f0a6cac85`.
  - This APK was installed on the emulator and used for all final-APK proofs below.
  - Android rebuilds are not bit-identical: later docs-only commits rebuild the same code with the same size **5,085,625** bytes but a new SHA-256. For example docs commit `bd4b4ff9aada6d1c0bd97651daa993e9d937d5df` rebuilt the APK and attached SHA-256 `eaeb99dfd30874116690d656b73e4c48fd20401ce8698c164a15ac23364e154e` (CI run 51938295401). Always read the current digest from the GitHub release asset API.
- Desktop `0.12.0`. Release `desktop-v0.12.0`, CI run **51931540094**, completed **success**.
  - `Rook-Setup-0.12.0.exe`: **87,947,003** bytes, SHA-256 `c5eb49752688f55763e78eb081e853511c5f787e057931722c81423868bd5769`.
  - `Rook-0.12.0-win.zip`: **121,805,040** bytes, SHA-256 `6bed9db82092361a3c6e65f9cfae9f6639672fab7a94788b0243c47eb4f10ff7`.

## What was checked

- Phone unit tests: `Piece27Test` 12 and `Piece28Test` 6 pass (18). Desktop tests: `npm test` 133 tests, 130 pass, 0 fail, 3 skipped.
- Workflows: list with name, trigger, last run/result, on/off and Run now; builder edits the Local Reach Workshop default. A hand edit via adb added "Open a page" renamed "Check pricing page", moved it up, removed "Pick service and niche", and saved. The mesh then showed the changed 9-node workflow (`phone_builder_added_reordered.png`, `phone_mesh_after_builder_edit.png`).
- Mesh on final APK: real canvas with rounded boxes, curved arrows and reading order. During a live run (`phone_mesh_running.png`): Study, Search, Save leads and Build demo are done; Open demo is running with the moving mark; Wait for your yes is waiting for approval; pricing and payment are waiting. Idle (`phone_mesh_idle.png`): 6 done, 3 waiting. Tapping Wait for your yes opens the detail card (`phone_detail_card.png`) with what, status, instruction, last result, and Show step in chat.
- Final APK background run persistence: after clearing leads/demos/drafts and the local sync record, one Run now saved **3 leads, 1 demo, 1 draft**. The draft has `status=pending`, `contactRoute="+1 216-351-7530"`, `contactType="phone"`. Money stayed `earnedCents=0`, `pendingCents=0`. Repeated test runs show 6 leads, 2 demos, 2 drafts, still money zeros.
- No-email contact route: `phone_lrw_draft_contact_route.png` shows "To: no email yet / Contact route: phone — +1 216-351-7530". `phone_approval_contact_route.png` shows the readable approval dialog: "Draft waits for your yes (no email yet)", the real contact route phone — +1 216-351-7530, and "Nothing has been sent or called." Rook did not call or send.
- Workspace (`phone_lrw_workspace.png`): earned $0.00, pending $0.00, schedule 09:53 with next system alarm, last automatic run Dec 26 09:53, workflow buttons.
- GitHub repo check: `local-reach-leads` is absent; the real repo is `thatscorb98-create/local-reach-workshop`. The workspace keeps using the workshop facts and does not invent what it sells.
- Closed-app auto-start proof was on an earlier 1.27.0 release build (`194eadcfd2ce3fb0aea34b00bb837e159bfbc876825708f9c78ac9d1881e7d96`, 5,084,529 bytes), not on the final APK. Exact alarm fired at 09:50 and 09:53; logcat showed `Background started FGS: Allowed ... uidState: FGS`; live notification captured ("Local Reach Workshop is running / Saving lead: Elite Auto Repair", `phone_auto_notification_live.png`); finished notification shown; workspace run has `trigger=auto`, `auto=true`; opening Rook showed "Local Reach Workshop ran on its own at Dec 26, 09:50 while Rook was closed" and step rows (`phone_auto_on_open.png`).
- Desktop renderer proof: real desktop renderer files (`desktop/src/renderer/index.html`, `styles.css`, `app.js`) loaded in Chromium with a `window.rook` stub and a real phone workspace snapshot. `desktop_workflows_mesh_idle.png` (9 nodes, 6 done, 3 waiting), `desktop_workflows_mesh_running.png` (5 done, Write outreach draft running blue, Wait for my yes pending), `desktop_detail_card.png` (Wait for my yes detail card via real renderer click with what/instruction/last result/took/state/Show step in chat/Close).

## Unverified or limited

- Desktop Electron runtime was not started in this VM (missing GTK/NSS/X11 system libraries and no sudo). Tray keep-running and Start with Windows are not proven live. Desktop builder edit-run and a live desktop run are not proven in Electron. Desktop screenshots come from the real renderer files in Chromium, not Electron.
- Auto-start proof used `am kill` after Home (process gone, alarm stays). A literal `adb shell am force-stop` removes Android alarms by system design; we observed the exact alarm disappear after `force-stop`. Auto-start after process kill was proven; literal `force-stop` is not possible on Android.
- Auto-start was not rerun on the final APK `85d8cbdf...`; alarm code is unchanged since the build used for that proof.
- All phone proofs are on the Android emulator, not a physical phone.
- Repeated phone test runs leave duplicates: 6 leads, 2 demos, 2 drafts; the single-run persistence check was 3/1/1.

## Needs from Corbin

1. Run the Windows desktop build on a real Windows PC, check tray keep-running and Start with Windows, then try one desktop workflow edit and run.
2. Install the latest APK on a real Android phone and check one automatic run while the app is closed (phone on and online at the scheduled time).
3. If Google Play reviews the exact alarm permission (`USE_EXACT_ALARM`), be ready to explain that the daily workshop alarm is the core user feature; if Play rejects it, we must switch to an inexact work-manager style schedule.
