# Piece 29 proof: Local Reach Workshop dashboard (phone 1.28.0, desktop 0.13.0)

Date: 2026-12-26. Backup branch `backup-before-p29-dashboard` at main tip `839bf73636ee817f219a5f0e141fa591697b6f5d` before any edit.

## What was built

- Phone `DashboardActivity` + pure `DashboardRules` in `Dashboard.kt`, opened from the Local Reach Workshop screen and from the main menu. Desktop Dashboard tab + pure `desktop/src/lib/dashboard.js`, IPC `rook:lrwDashboard` / `rook:dashboardDetail`.
- Money: earned to date, pending, this month, last month, average per deal from stored money fields only. Funnel: leads, demos, drafts, sent, replies, deals with plain step-to-step percent. Runs: done, failed, last run time/result, average run length, automatic/manual. Work: top niche/service, top lead source, leads waiting on yes. Money over time: in-app canvas chart by month, no chart library.
- Unknown numbers show `—` and one line why (`AgentMail replies are not stored in the workspace yet.`, `Closed deals are not stored in the workspace yet.`, `No closed deals yet.`). Zero money says `No Stripe payments yet. $0.00 is real.` Every metric row opens real items; lead detail shows the three saved leads with their real links.
- Abliterated dashboard shows off and reads or writes nothing. Normal is dark black-blue, Abliterated dark red, no pink. Phone detail card is a dark card dialog in the app colors.
- New runs save real `durationMs` and `status` in every phone run path (chat Run now, background engine, stop fallback) and desktop Run now. Runs whose summary says stopped early count as failed.

## Bugs found and fixed during proof

1. `DashboardActivity` was missing from `AndroidManifest.xml`; the Dashboard menu item crashed until it was declared. Fixed in commit `a2534143` / `543bf313` line (manifest commit `a2534143`, verified in final APK).
2. MainActivity chat-run path called `markRun` without length/status, so a chat run saved `durationMs: 0, status: done` even when the summary said stopped early. Fixed: every run now records real length and status; a stopped-early summary is saved as `failed`.
3. Phone lead-detail dialog used a default light dialog background with dark ink. Fixed with a custom dark card dialog; final screenshot `phone_dashboard_leads_detail.png`.

## Final CI builds and release assets

- Phone API `v1.28.0` (`versionCode 47`, `versionName 1.28.0`). Code commits: `8420bfb5` (dark dialog upload) and `543bf313` (temp workflow cleanup). CI Android builds **51945773083** and **51945834285**, both completed **success**. The APK downloaded and tested for the proofs below is the release asset from this pair:
  - `pocket-agent.apk`: **5,102,865** bytes, SHA-256 `a774be9acd5e80ff3854ed11986f3fc0efe234f67d08ca7520114b10d3a395b5`.
  - Downloaded to `out/p29/pocket-agent.apk`; installed package reported `versionCode=47`, `versionName=1.28.0`.
  - Docs commits rebuild the APK and can change the SHA-256 while keeping the same size (same variance as piece 28). Always read the current digest from the GitHub release asset API. Earlier code-only build `51944686392` (`6ac714ac`) was 5,102,273 bytes, SHA-256 `889305ec1e93921a3897f741693ce023a7dae8c9d466d49032c16068a1d65650` (before the dark dialog fix).
- Desktop `0.13.0`. Release `desktop-v0.13.0`, CI run **51942964023** at commit `dc49ddf3`, completed **success** (unit tests, live image smoke, installer, portable zip, release attach). Assets:
  - `Rook-Setup-0.13.0.exe`: **87,953,407** bytes, SHA-256 `cd8d687fc598a46a57d81a16f554a49df7981ddac427d4d38462dc80cec0b580`.
  - `Rook-0.13.0-win.zip`: **121,811,350** bytes, SHA-256 `407f6ffd1b7099ab6dbe308f16981c7483a3952d57463774f749a1aa8ec6f4b7`.

## Tests that passed

- Phone local Gradle: `testDebugUnitTest --tests Piece27Test --tests Piece28Test --tests Piece29Test` passed (exit 0). `Piece29Test` covers empty zeros and dash reasons, real 3/1/1 funnel with 33% / 100% / 0%, failed/partial run lengths, top niche/source/waiting yes, two-month zero chart, confirmed money without dates showing dashes, detail items with links, and Abliterated store never reading or writing.
- Desktop local `npm test`: 138 tests, **135 pass**, 0 fail, **3 skipped**. New `desktop/test/dashboard.test.js` mirrors the phone cases and checks `recordRun` stores length/status.
- Desktop CI run 51942964023 passed tests, live image smoke, build and release upload.

## Phone proofs on the release APK (390x844 logical, 780x1688 physical, density 320)

All images are in `out/v1280/`. Workspace snapshot used: `out/v1280/workspace_snapshot.json`.

- Real final run: on Dec 26 2026 with device clock at 10:00 UTC, one real LRW run from Run now saved **3 real leads, 1 demo, 1 draft**, money `earnedCents=0`, `pendingCents=0`, `durationMs=54099`, `status=done`, `trigger=manual`. Leads: DeBugem Pest Control, General Pest Control Co., Central Exterminating (Pest Control / Website / Chamber of Commerce search, real links). Draft contact route: phone `+12164352497`. Nothing was sent.
- **Zero is real**: no Stripe payments exist; all money is `$0.00` and both "This month" and "Last month" are `$0.00`. `phone_dashboard_top.png` shows Earned $0.00, Pending $0.00, Leads 3, Money with $0.00 and "No Stripe payments yet. $0.00 is real."; Funnel starts below.
- `phone_dashboard_funnel.png`: Leads 3, Demos 1, Drafts 1, Sent 0, Replies `—` with AgentMail reason, Deals `—` with closed-deals reason, conversions 33%, 100%, 0%, then dash reasons.
- `phone_dashboard_runs.png`: Runs done 2, failed 0, last run Dec 26 10:02 with summary line, average 54s ("From 2 runs."), automatic 0, manual 2, Work top niche Pest Control (3), top source Chamber of Commerce search (3), waiting on yes 1.
- `phone_dashboard_chart.png`: canvas chart with two points, `Nov 2026` and `Dec 2026`, both `$0.00`, "No Stripe payments yet. The $0.00 line is real.", tappable month rows with $0.00 earned/pending.
- **Seed disclosure for the second month**: a real Nov 26 run attempt failed with TLS chain validation on the emulator's shifted clock (and a Jan 1 attempt failed the same way), so there is only one real Dec 26 run. The Nov 2026 entry is a copy of that real Dec 26 run with its timestamp moved to Nov 26 2026 (`seeded: true`, `seededFrom` set to the real run time), not a separate live run. This is why runs done shows 2 and average run length shows 54s from 2 runs. No dollar amount was invented.
- Tap-through: tapping **Leads found 3** opened the dark detail dialog with all 3 leads, addresses, gaps, niche, service, source, phone and clickable URLs (`phone_dashboard_leads_detail.png`).
- Refresh: tapped Refresh on the normal dashboard; screen redrew from the saved workspace (`phone_dashboard_refresh.png`, toast "Refreshed from the saved workspace." not captured in dump but redraw observed).
- Reachable from main menu (Dashboard row in side menu) and from the workshop screen Dashboard button (`phone_workspace_dashboard_button.png`, `phone_dashboard_from_workspace.png`; dump shows opens Dashboard).
- Abliterated: switched to Abliterated, opened Dashboard; shows only "Abliterated mode: the Local Reach Workshop dashboard is off. Nothing is read or written. Switch to Normal to open it." in dark red (`phone_dashboard_abliterated.png`). Workspace file SHA-256 `1210f92ce96f094719a7213979ce5085d1c7666ef526f7cb4dfd002ee6555cb2` and mtime `2026-12-26 10:30:00` were identical before and after opening Dashboard (diff unchanged).

## Desktop proofs

- Electron runtime could not start in this VM (no GTK/NSS/X11 display and no sudo), so the desktop window/installer runtime is **unverified**. As with piece 28, proof used the real renderer files (`desktop/src/renderer/index.html`, `app.js`, `styles.css`) in Chromium with a `window.rook` stub. Dashboard and detail values were computed by the real `desktop/src/lib/dashboard.js` from the same real phone workspace snapshot; the same numbers appear: Earned $0.00, Pending $0.00, Leads 3, Waiting yes 1, Funnel 3/1/1/0/—/—, 33%/100%/0%, Runs done 2, failed 0, average 54s, auto 0, manual 2, top niche Pest Control (3), top source Chamber of Commerce search (3), two-month Nov/Dec $0.00 chart.
- `desktop_dashboard.png`: desktop two-column dashboard layout with Dashboard tab active, summary row, Money and Funnel.
- `desktop_dashboard_leads_detail.png`: tapped Leads found; detail card shows the 3 real leads with links and Open link buttons.
- `desktop_dashboard_chart.png`: scrolled to Money over time; canvas chart with Nov 2026 and Dec 2026 both $0.00 and month rows.
- `desktop_dashboard_abliterated.png`: Abliterated off card in dark red, nothing read or written; mode pill set to Abliterated in the harness.
- Desktop CI unit tests passed; Windows installer and portable zip were built and attached to `desktop-v0.13.0` by CI run 51942964023. Actual launch and click-through on Windows and Electron are unverified.

## Unverified / limits

- Desktop Electron window, tray, installer and click interactions on real Windows were not run here; renderer proof is Chromium harness only.
- Only one real LRW run generated the final proof data; the Nov 2026 chart month is a seeded copy of that real run, not a separate live November run. Both Linux-side shifted-clock attempts failed TLS and were discarded.
- No real Stripe payments, payment dates, AgentMail replies or closed deals exist in the workspace, so those numbers are real zeros or dashes with reasons, not live positive values. The chart has no positive-money case in this proof (covered by unit tests only).
- Automatic run count is 0 in the final snapshot (both runs are manual); automatic run path was not re-tested in this piece.
- Docs commits after this proof trigger Android rebuilds and can change the APK SHA-256 (same size). Use the GitHub release asset API digest for the current file.
