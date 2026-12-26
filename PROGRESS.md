# Progress notes

Newest first. Each entry says what changed, what passed, and what is open.

## 2026-12-26 - Piece 33: Rook's own email address, inbox, approval-gated send and LRW from (phone v1.32.0, desktop v0.16.0)

1. Backup branch `backup-before-p33-own-address` at `7a797f450a7c2080f6287fb37c976bae10265e23`.
2. Phone own email: new `OwnEmail.kt` (`OwnEmailRules`, `OwnEmailService`, `PrefsOwnEmailState`, `MemoryOwnEmailState`, `OwnEmailRuntime`). One inbox only: reuse local address; else list and reuse only `client_id == rook-own-inbox-v1` or exact `display_name == Rook` when the list omits `client_id`; else create with username `rook`, display name `Rook`, client id `rook-own-inbox-v1`, retrying once without username on HTTP 400/403/409/422 (live AgentMail returns 403 `resource_taken` for `Inbox is taken`). Never uses the first inbox and never reads another inbox. Syncs `settings-own-email` in the existing tasks kind through `SyncManager.saveOwnEmailRecord` / `ownEmailRecord`, reserved from user tasks. 5 sends per rolling hour; API failures say `Email is not available right now. The draft is saved.`
3. Phone UI and tools: new `MyEmailActivity` (menu row **My email**) with address card + Copy, plain-text inbox list (sender, subject, time, preview), Read showing whole plain text only, auto mark read, Mark read, Delete with confirm, reply draft, compose, send-limit line, saved drafts, approval card with From/To/Subject/whole body and `This email goes out as Corbin, from Rook's own address.` Abliterated shows only `Email: off` and returns before any API or file write. `SettingsActivity` + `activity_settings.xml` add the My email card with Copy (off in Abliterated). `LrwTools.kt` mail tools use the own-email service; `lrw_save_draft` stores `from`, keeps the LRW draft on failure and creates the AgentMail draft only in Rook's inbox; `LrwActivity` draft rows and approval card show From and the goes-out-as-Corbin line. `MainActivity` creates/loads the inbox on Normal start, pulls the synced address and opens My email. Phone bumped to 1.32.0 / versionCode 51.
4. Desktop 0.16.0: `own-email.js` mirrors the service, sync record, rate limit, plain failure and approval text; `lrw-tools.js`, `tools.js`, `sync.js`, `sync-service.js`, `lrw.js`, `main.js`, `preload.js`, renderer Settings **My email** card, version/lockfile and tests updated. No Windows runtime here; unit tests and CI build only.
5. Live phone proof at 390x844 on the CI release APK with the real hardwired key: real inbox `disturbedfear617@agentmail.to` shown on the My email card; approval card showed From/To/Subject/whole body and goes-out-as-Corbin; **Approve & send** sent a real email from Rook to `corbinjs98@gmail.com`; Gmail account `corbinjs98@gmail.com` replied to Rook's address; Rook's inbox refreshed to 2 messages and Read showed the received reply as plain text and marked it read; force-stop/reopen kept the same address; uninstall/reinstall reused the same inbox (2 messages, no new inbox); Abliterated mode showed only `Email: off`; API list showed exactly 3 inboxes (one with `client_id` `rook-own-inbox-v1` and display name `Rook`, plus the two existing ones untouched). Screenshots and sanitized API output in `out/v1330/`; full steps in `PROOF-v1330.md`.
6. Honest limits: the live Rook inbox was created by a CI diagnostic using the exact create body and real key after the first release hit AgentMail's 403 `Inbox is taken` on username `rook`; the final APK was seen reusing that inbox on update, reopen and reinstall and its create-with-fallback path is covered by unit tests. LRW approval card From display was covered by unit tests, not a live screenshot. Message Delete and the 5-per-hour limit were covered by unit tests, not hit live. Desktop runtime was not available.
7. Tests and builds: phone `Piece33Test` + `Piece27Test` pass (20 tests) and full CI unit tests pass; desktop `npm test` 168 tests, 165 pass, 3 skipped, 0 fail. CI: Android run 51982452924 success on `47431052`; Desktop run 51984257642 success on `e7064e64` (source final `47431052`, marker removed after). Release APK `v1.32.0`: 5,191,029 bytes, sha256 `8a34c50629947fb9a0037f214ef6d2876fa93e72698d745226a28a3f49d6e35f`. Temporary workflows and marker removed.

## 2026-12-26 - Piece 32: phone Share live and desktop updater versioned releases (phone v1.31.0, desktop v0.15.1)

1. Backup branch `backup-before-p32-share-live` at main tip `c8ec5a771d17f17a48d47067ab038654d52d36d0`.
2. Phone Share: `DebugGitHubSeed` (debug source set) reads adb global setting `rook_debug_github_token` and seeds `PrefsGitHubStore` only when blank; release source set is an empty no-op. Token is never in repo files and never logged. MainActivity and SharedPagesActivity call the seed. Page published dialog and Shared pages keep Copy link, Open link, Remove page; failed drafts keep Publish again. After Remove page, both main and Shared pages show a Page removed card with Open link using `PageRules.afterRemoveUrl` (`?removed=1`) so Chrome loads the 404 fresh. Plain no-connection failure message kept. Phone bumped to 1.31.0 / versionCode 50.
3. Live phone proof at 390x844 on debug APK: no-token Share failed plainly and saved draft `y6sg2wwa`; after setting the debug seed, Shared pages Publish again published it in one tap; direct Share published `pcv8b5gh`, `7x6gj7v5` and `hwtagby2`; Copy link put the real link on the clipboard (pasted into Chrome); Open link showed the page 200; Remove page deleted the file; Open link from the Page removed card showed GitHub Pages 404. All proof pages, temporary token workflow and token artifact cleaned up; adb setting deleted and app data cleared. Full steps and screenshots in `PROOF-v1320.md`.
4. Desktop updater and release workflow: `desktop/src/lib/updates.js` fetches `per_page=100`, skips drafts/prereleases/malformed tags, requires `Rook-Setup-<tag version>.exe`, picks highest semver and reports ignored stale tags. `desktop/scripts/release-guard.js` checks tag vs package.json, normalized installer version, artifact names, no wrong-version assets and latest.yml. `.github/workflows/desktop.yml` computes `desktop-v<version>`, runs guard plus a self-test that must fail on a mismatched tag, ends with a passing native command so the guard step exits 0, and creates/uploads a per-version release. Desktop bumped to 0.15.1.
5. Real release proof: `desktop-v0.15.1` created with `Rook-Setup-0.15.1.exe` (87,964,975 bytes, sha256 d230db0f49b16d7864ba5c093cff11d92831fb0942e0e49a724264b6457f46ea) and `Rook-0.15.1-win.zip` (121,827,055 bytes, sha256 46800b3f066abb7b232b84e34817ca8b4fea03b1b30d6339314309305c991ebc), built from `420285dc`. Real release tags checked; installed 0.7.0, 0.14.0, 0.15.0 all report 0.15.1; installed 0.15.1 reports up to date; old desktop-v0.14.0 with extra 0.15.0 assets resolves to its own 0.14.0 installer when 0.15.1 is hidden. Guard CLI exits 1 on mismatched tag and mismatched installer, 0 on matching values.
6. Tests: phone `Piece31Test` + `Piece32Test` pass and `assembleDebug` success; desktop `npm test` 159 tests, 156 pass, 3 skipped (existing live smokes), 0 fail. CI: Android run 51973752632 success on b4893396; Desktop run 51975432299 success on 420285dc; final Android run 51975432342 on 420285dc. Sizes, sha256 and unverified items are in `PROOF-v1320.md`.

## 2026-12-26 - Piece 31: shareable pages and location-aware answers (phone v1.30.0, desktop v0.15.0)

1. Backup branch `backup-before-p31-pages-location` at main tip `733598ff3d8a9ee5371befe8f3378a5cb6084975`.
2. Shareable pages (phone): `Pages.kt` has random 8-letter slugs from SecureRandom, HTML escaping, secret and precise-coordinate cleanup, dark blue plain HTML with "Corbin · Rook" header, content and date, `SharedPagesStore`, `PagesService` using the saved GitHub connection and `SharePages` publish/remove rules. `SharedPagesActivity` lists saved pages with Copy link, Open link, Remove page, Publish again and Delete saved copy. `ChatAdapter` and `BubbleRules` add Share on finished Normal replies; MainActivity shows the link in an app-only dialog with Copy link, Open link and Remove page. Share is off in Abliterated mode. `GitHubConnector` gets `putFile` and `deleteFile` against `thatscorb98-create/rook-pages` on `main`.
3. Shareable pages (desktop): `desktop/src/lib/pages.js` mirrors the rules and GitHub Pages service; main IPC `pagesShare`, `pagesList`, `pagesRemove`; desktop Share button/long-press menu opens a dialog with Copy link, Remove page and Close; content kept in `%APPDATA%/Rook/pages.json` on failure.
4. Location (phone): `Location.kt` has question detection, coarse rounding to two decimals, search query shaping, model context, the guaranteed "Looking around <place>." / "I do not know where you are." lines, Android Geocoder plus Nominatim fallback (using coarse coordinates only) and `PhoneLocation`. MainActivity shows one plain permission card only when a question first needs place, requests coarse location permission, resolves place before the turn, passes a location query wrapper into main and helper tools and `LrwTools.webSearch`, and never stores exact coordinates.
5. Location (desktop): typed city in Settings saved in `%APPDATA%/Rook/location.json`; main injects the location context into the turn, shapes `web_search` queries and adds the same short line or unknown line. No GPS.
6. Repository setup: created public repo `thatscorb98-create/rook-pages`, seeded `index.html` and `.nojekyll`, enabled GitHub Pages from `main` at `/`; site is live at https://thatscorb98-create.github.io/rook-pages/.
7. Tests: phone `Piece31Test` (slug randomness, HTML escaping, secrets/coordinates, failed publish save, removal DELETE, Abliterated share off, location rules); desktop `test/pages-location.test.js` and updated skills menu test; desktop full suite 150 pass, 3 skipped, 0 fail.
8. Live proofs, CI run ids, APK size and sha256, and unverified items are in `PROOF-v1300.md`.

## 2026-12-26 - Piece 30: team jobs with real sources and GitHub/webhook triggers (phone v1.29.0, desktop v0.14.0)

1. Backup branch `backup-before-p30-team-triggers` at main tip `eea64f644fd23a607e09908ad8c8bc38c8d36491`.
2. Team (phone): `Team.kt` gains real URL checks, readable text checks, duplicate rejection, one retry with a different query and the failed links, early return on a usable finding, and the report block. `TeamResearchRules` makes three different briefs and queries for a research or price question and runs a three-helper team before the main answer. If the helper model returns no real page URL, the helper runs its query and fetches the first readable result directly. Helpers read pages with `BackgroundWeb.fetchPage` (direct fetch, blocked/cookie/empty detection), so three helpers run in parallel.
3. Triggers (phone): `Triggers.kt`, `TriggerRunner.kt`, `TriggersActivity.kt`, manifest entry and main menu row. GitHub triggers use the stored connection when present and public repo events when not; issue opened, pull request opened and commit on a branch are matched; first poll baselines the newest event. Webhook triggers use a private ntfy.sh link and token, shown once with Copy link, hidden on leave, with New link and Turn off. Any saved instruction or workflow can be the target. Recent events show real times, start target and result.
4. Triggers (desktop): `desktop/src/lib/triggers.js`, IPC, preload, renderer UI, `desktop/test/triggers.test.js`; desktop version 0.14.0; workflow tags `desktop-v0.14.0`.
5. Bugs fixed during live proof: research prompts could skip helpers, so a research or price question now starts the three helpers first; public GitHub event `repo` is an object, now the plain `owner/repo` name shows in event text; GitHub polling without a phone token was blocked, now public repos poll without a token; one team test had a race, now deterministic; duplicate URL reservation is atomic inside the retry loop; GitHub repo-events polling follows a 301 redirect to the canonical repo URL (the repo is now `thatscorb98-create/rook`, old `pocket-agent` redirects).
6. Final proofs, CI run ids, sizes, sha256 and unverified items are in `PROOF-v1290.md`.

## 2026-12-26 - Piece 29: Local Reach Workshop dashboard (phone v1.28.0, desktop v0.13.0)

1. Backup branch `backup-before-p29-dashboard` at main tip `839bf73636ee817f219a5f0e141fa591697b6f5d`.
2. Dashboard: phone `DashboardActivity` + `Dashboard.kt` reachable from Local Reach Workshop and main menu; desktop Dashboard tab + `desktop/src/lib/dashboard.js` + IPC. Summary row, Money (earned, pending, this month, last month, average per deal), Funnel (leads, demos, drafts, sent, replies, deals with step percents), Runs (done, failed, last run/result, average length, auto/manual), Work (top niche/service, top source, waiting yes), Money over time canvas chart by month. Every number tappable to real items; unknown shows dash with one line reason; zero money says the zero is real; Abliterated shows off and reads/writes nothing; dark black-blue Normal, dark red Abliterated, no pink; Refresh.
3. Run history: new runs save real `durationMs` and `status` across phone chat Run now, background engine/stop and desktop Run now; stopped-early summaries save as failed and count as failed.
4. Bugs found during proof and fixed: missing `DashboardActivity` manifest entry (crash fixed); MainActivity LRW run path not saving length/status; phone lead detail default light dialog replaced with dark card dialog.
5. Proof data: one real Dec 26 run saved 3 leads, 1 demo, 1 draft, $0.00 money, 54s, done. The Nov 2026 chart month is a seeded copy of that real run with its timestamp moved to Nov 26 (`seeded:true`) because shifted-clock Nov 26 and Jan 1 run attempts failed TLS; disclosed in `PROOF-v1280.md`. Phone Abliterated workspace hash unchanged before/after opening Dashboard.
6. Tests: phone Gradle `Piece27Test`, `Piece28Test`, `Piece29Test` pass; desktop `npm test` 138 tests, 135 pass, 3 skipped. CI: Android runs 51945773083 and 51945834285 success; desktop run 51942964023 success. Proofs, sizes, sha256 and unverified items are in `PROOF-v1280.md` (Electron runtime on Windows unverified; Chromium renderer harness used for desktop proof).

## 2026-12-26 - Piece 28: workflows, live mesh canvas, closed-app auto-start, two piece 27 gaps (phone v1.27.0, desktop v0.12.0)

1. Workflows: list with name, trigger, last run/result, on/off and Run now; builder with triggers (daily time, every N hours, on open, manual) and 9 named step types, reorder/add/remove/off, editable Local Reach Workshop default, persisted, synced, and never written in Abliterated.
2. Mesh: real canvas with rounded boxes, curved arrows, reading-order grid layout (2 columns phone, 3 columns wide, 4 columns extra wide) with no overlaps at 390x844, live waiting/running/done/failed/skipped statuses with moving mark on the running node, one-line detail, detail card with what/instruction/last result/duration/state/Show step in chat. Holds 20 nodes; normal black-blue, Abliterated dark red, no pink.
3. Closed-app auto-start: exact system alarm (`USE_EXACT_ALARM`) starts a foreground service with notification even when Rook is closed; at most one automatic run a day, 20 minute cap, skip when offline, never in Abliterated, alarm rescheduled after reboot, summary and last automatic run shown when Rook opens. Desktop keeps running in tray when the window closes and has a Start with Windows switch; schedule and last automatic run are in the workspace.
4. Gaps: GitHub connection used to check the real repos; `local-reach-leads` is absent and `thatscorb98-create/local-reach-workshop` is the live repo, so the workspace keeps using the workshop facts and never invents prices. Leads with no email now carry a real contact route (contact form URL or listed phone/listing) in the draft and approval card; Rook never calls or sends on its own. Dialogs keep readable text.
5. Bug fixed during proof: `LrwRunEngine.saveAll()` recursively called itself and lost tool-written leads, demos and drafts. It now saves the merged workspace. Background runs keep real leads, demos, drafts, phone contact route and money zeros.
6. Tests: phone `Piece27Test` 12 tests and `Piece28Test` 6 tests pass (18). Desktop `npm test` 133 tests, 130 pass, 3 skipped. CI ids, sizes, sha256, screenshots, unverified items and needs from Corbin are in `PROOF-v1270.md`.

## 2026-12-26 - Piece 27: Local Reach Workshop money and memory half (phone v1.26.0, desktop v0.11.0)

1. Backup branch `backup-before-p27-lrw-money` at main tip `8dbeb902b902f9cbd91d5bfcff9a39ff005ac47e` before any edit.
2. Keys and tools: baked four secrets at build time in `app/build.gradle.kts` and desktop `keys.generated.js`; `BuiltInKeys.mask` / `Keys.maskSecrets` hide keys in errors; CI key check prints present/MISSING only. `LrwTools.kt` (phone) and `lrw-tools.js` (desktop) add Tavily search, Stripe payment link/list/get/refund, AgentMail inbox/read/draft/send, all own-inbox-only, approval card first for every payment link, refund and send, plain step labels, Abliterated refusals that save nothing.
3. Workspace and money view: `Lrw.kt`, `LrwActivity.kt`, `LrwDemoActivity.kt` (phone) and desktop workspace/tab; separate memory file survives restart; reserved `lrw-workspace` record in tasks sync kind with matching JSON; plain money view zeros default; workflow stored as 9 nodes and 8 links with live statuses ready for piece 28.
4. First money loop and auto-start: `LrwPrompt.kt` + `lrw_*` tools run study, pick, real Tavily search, real leads, premium demo HTML written to Rook files and opened in the in-chat browser card, 150-word outreach draft saved for approval, and a summary that says "Nothing was sent." Daily schedule check in `MainActivity` and desktop timer starts once a day by itself only when Normal, online and idle, with one plain line; Run now uses the same path. Draft approval dialog sends only after an explicit yes.
5. Note: the repo named in the request (`local-reach-leads`) returned 404; the real public repo is `thatscorb98-create/local-reach-workshop` (Cleveland web shop: website $349, review replies $99, social $199/month, design $149; target Cleveland and northeast Ohio), and the workspace brief uses those facts.
6. Tests: phone `Piece27Test` 12 tests (workspace defaults/persistence/Abliterated, schedule rules, Stripe approval gating and exact amounts, refund limits, mail approval showing recipient/subject/text, own-inbox-only, Abliterated refusals, masked errors, LRW lead/demo/draft flow, step labels); desktop `lrw.test.js` 9 tests, `npm test` 126 tests total.
7. Version bump: phone `1.26.0` (versionCode 45), desktop `0.11.0`. CI run ids, asset sizes, sha256 and live proof are recorded in `PROOF-v1260.md`.

## 2026-12-26 - Piece 26: model fallback, readable steps, update check on return, What's new card (phone v1.25.0, desktop v0.10.1)

Status: built, phone unit tests green; CI and releases pending at time of writing.

Done:
1. Backup branch `backup-before-p26-update-fallback` created at live main `030565f36a3f252d1830885cd4cce739e431b2ed` before any edit.
2. Phone fallback: `FallbackRules.kt` (chosen, then Gemini, NVIDIA, Kitani; skip failed this turn; plain switch and final lines), `Endpoints.normalAll` adds Kitani to Normal fallback order, `Agent.askModel` retries once then switches, adds one plain step line per switch, never loops, Abliterated keeps its own single endpoint only.
3. Phone readable steps: `StepRules.kt` plain labels and result lines for all tools; `UiItem.Step` gains `thinking`, `result`, `raw`; `item_step.xml` shows thinking above the row, short result below, and a closed-by-default `Details` toggle; `ChatAdapter` binds and toggles it; `Agent.parseReply` reads optional `thinking`/`reason`; prompt asks for a short thinking line.
4. Phone update check and What's new: `UpdateRules.kt` throttle (10 minutes or 30 seconds away), Skip rule, one-time rule, CHANGELOG parser; `ReleaseNotes.kt` bundled offline notes for 1.25.0; `MainActivity` checks on create and resume, pauses without interrupting turns or downloads, logs `RookUpdate`, adds Skip, shows no update or What's new card in Abliterated, and shows the What's new card once per version with Close.
5. Desktop 0.10.1: `fallback.js`, `steps.js`, `whats-new.js`; `agent.js` retry/switch/skip and thinking; `endpoints.js`/`keys.js` add Kitani to Normal fallback; `updates.js` and `main.js` check on ready, focus, activate/second-instance, defer during work, honour Skip, single instance; renderer plain steps with thinking, result line and closed Details toggle; What's new card; tests.
6. Tests: phone `Piece26Test.kt` (12 tests) and full `testDebugUnitTest` 324 tests pass; desktop full `node --test` 117 tests (114 pass, 3 existing smoke skipped, 0 fail).

Open: CI, release assets, emulator proofs and PROOF-v1250.md.

## 2026-12-26 - Piece 25: Grok Bot parity audit, timers, team reliability (phone v1.24.0, desktop v0.10.0)

Status: built, tests pass, phone timer proof on emulator at 390x844; CI and release pending at time of writing.

Done:
1. Backup branch `backup-before-p25-grok-parity` created from live main `19c45fc7758afb7618ffb94f2135b8ad8c762978`. No stopped voice work found on main or other branches; local `VoicePhoneTest.kt` is old phone-control code, not voice talk.
2. Audit: `docs/GROK-PARITY.md` written from official docs.grok.com/grok-bot pages (overview, bots, chat-and-collaboration, files-and-results, skills-routines-and-automations, routine-triggers, computer-and-apps, mobile). x.ai/news, grok.com/pricing and grok.com/grok-bot were not read and are marked so. Missing items are listed in order.
3. Phone timers: new `Timers.kt` (parser, next-fire rules, SQLite timers table version 7, AlarmManager exact when allowed else WorkManager with a late note, WorkManager repeats minimum 15 minutes, boot re-arm, notification channel `Rook timers`, tap opens chat with message). Tools `set_timer`/`add_timer`, `list_timers`, `cancel_timer`/`delete_timer`; plain-word confirmation in the tool reply; Abliterated refuses and saves nothing. Routines screen has a Timers list with next fire time, Pause/Resume, Test now and Delete.
4. Team reliability: `Team.kt` `TeamRules` skips search-result URLs in helper results, retries one failed helper once with a smaller brief and a split time cap, and `Agent.run` has a hard stop that returns what it found so far; helper prompt tells helpers to open one real article.
5. Desktop 0.10.0: `timers.js` service, memory store, tools `set_timer`/`list_timers`/`cancel_timer`, prompt rules, Timers tab in renderer, Windows notifications while Rook is open, 13 timer unit tests.
6. Tests: `Piece25Test.kt` 17 tests (parsing, next fire, reboot re-arm, Abliterated refusal, team retry) pass with TeamTest and DelegationTest; desktop timer and focused suites pass locally (tools test has an old missing `xlsx` module issue locally).
7. Emulator proof at 390x844 with mock model: `set_timer` saved "call the surgeon" one-shot, notification `Rook reminder` arrived one minute later, tapping it opened chat with the message in the box, repeat timer listed in Routines with Pause/Resume/Test now/Delete, pause and resume changed saved state, Test now posted a notification, Delete removed it.

Open:
- Real Windows notification display is for Corbin to check.
- Live emulator run of Corbin's team prompt against the release APK was not done at the time of the emulator timer proof; see `PROOF-v1240.md`.

## 2026-12-25 - Milestone 27: Rook real images (phone v1.15.0, desktop v0.6.0)

Status: done. Live emulator proof, desktop live CI generate, CI green, releases v1.15.0 and desktop-v0.6.0 published, install-over from v1.14.0 verified.

Done:
1. Backup branch `backup-before-real-images-v1150` created from live main `2d5fb583` (after v1.14.0).
2. Live model probes from throwaway workflows using repo secrets: Gemini image models all HTTP 429 (free-tier quota 0); NVIDIA image generation returns blank white filtered 1024x1024 JPEG and edits require `example_id` only; Kitani model list is text-only. Pollinations Free API Classic keyless is live: HTTP 200 JPEG, model `sana`, 768x768 max, wordmark burned in, one per 45 s, `image` parameter ignored.
3. Phone: new Pollinations URL/model in `Endpoints.kt`; `ImageGen.kt` fetch width/height plus edit prompt rewrite with the baked Normal vision model; `ImageRequests.kt` edit classification/source base/prompt=user words/size/file names; `Tools.kt` unified `make_image` generate/edit/source/size and failing-step errors; `Agent.kt` progress label and prompt; `MainActivity.kt` progress step, source attachment/file bytes, explicit step failures, Normal file records and Abliterated temp-only; `ChatAdapter.kt`/`item_file_offer.xml` real preview fit 390x844 with tap to full size. `RealImagesTest.kt` 5 tests.
4. Desktop: `endpoints.js` model/size URL; `tools.js` unified generate/edit/source/size/errors and vision rewrite fallback; `agent.js`/`prompt.js` labels and rules; `main.js`/`preload.js` `fileDataUrl` and Memory files/shared records; renderer real thumbnail, lightbox, Memory files section, Photos note. `tools.test.js` edit/size/error tests. Desktop suite locally 73 pass, 2 smoke skipped, 0 fail.
5. Versions bumped: phone 1.15.0 versionCode 27; desktop 0.6.0; desktop workflow artifact/tag names and docs updated.

Final proof:
- Phone live Normal generate: receipt.jpg 47,349 bytes, HTTP 200 image/jpeg, model sana (RookImage log); Normal edit "make the receipt look old": edited-receipt.jpg 78,337 bytes, HTTP 200; forced failure HTTP 503 reply named `Failing step: image generation` with no picture or text stand-in; Files list showed both images and `file_meta` recorded both rows. Proof branch `proof-v1150-discovery` folder `proof/v1150/`.
- Abliterated: receipt.jpg 69,955 bytes made in cache/incognito_files; after switching back to Normal the temp folder was gone, DB and Documents hashes were identical, and the Abliterated chat was absent from Normal.
- Shared store: `out/v1150/sync_file_proof.js` pushed the phone-shape file record through `store/files.json.enc` and the laptop db.files received receipt.jpg.
- Desktop: `desktop/test/real-image.smoke.test.js` live call passed in Windows CI run 51774691435 and local VM proof saved 52,041-byte desktop-live-generate.jpg.
- CI: Android run 51774607668 attempt 3 success; Desktop run 51774691435 success. Release v1.15.0 APK 4,899,453 bytes sha256 51b0349206a7429a687bf5a6dc6b3b77e306b7682e6e2ad0e7b9e3dad2202d6e versionCode 27; install-over from official v1.14.0 (same cert) succeeded. desktop-v0.6.0 assets Rook-Setup-0.6.0.exe (87,899,377 bytes) and Rook-0.6.0-win.zip (121,747,671 bytes).
- True image-to-image with baked keys is unavailable; edit is vision-model rewrite plus Pollinations generation and is reported honestly. Real GitHub sign-in sync on the phone was not run; shared store file-record proof used desktop sync code with phone record shape.

## 2026-12-25 - Milestone 26: Rook Save as skill (phone v1.14.0, desktop v0.5.0)

Status: built and locally checked; release pending CI.

Done:
1. Backup branch `backup-before-skill-v1140` created from live main `5e71d552`.
2. Phone: `BubbleRules.kt` long-press actions/draft/offer rule; `Bots.kt` `SkillRules.prefill` and one-field-pair bottom sheet; `item_agent.xml`/`ChatAdapter.kt` green offer line with Save/No; `MainActivity.kt` `saveSkillFromDraft`/`dismissSkillOffer` with Abliterated block; `Agent.kt` offer and Abliterated skills-off prompt. `FeaturesV1140Test.kt` 8 tests; old menu assertions updated.
3. Desktop: `skills.js` pure rules, `memory.js` `saveSkill`/`listSkills`, `agent.js` `splitOffer`/`onOfferSkill`, `prompt.js` skill note and Abliterated rule, `main.js` turn meta/offer and `rook:saveSkill` IPC, `preload.js` helper bridge, renderer long-press menu/prefilled sheet/green offer line. `test/skills.test.js` 7 tests incl. two-client skills sync both ways and Abliterated hash block.
4. Checks: desktop suite 71 pass, 2 smoke skipped, 0 fail. Phone focused tests pass; full suite and emulator proof to follow.
5. Versions bumped: phone 1.14.0 versionCode 26; desktop 0.5.0; workflow artifact/tag names and docs updated.

Open / unverified:
- Emulator UI proof, phone<->laptop skill sync proof and release CI pending.

## 2026-12-25 - Milestone 25: Rook agent delegation (phone v1.13.0, desktop v0.4.0)

Status: built and locally checked; release pending CI.

Done:
1. Backup branch `backup-before-delegation-v1130` created from live main `1d7abeff`.
2. Phone: `Delegation.kt` rules/session/records, `Tools.kt` tools and Abliterated block, `Sync.kt` reserved `dlg-` records in `tasks`, `MainActivity.kt` target runner with own memory and hand-off UI, `ChatAdapter.kt`/`item_handoff.xml`, `Bots.kt`/`Agent.kt` prompts. 9 new `DelegationTest.kt` tests.
3. Desktop: `delegation.js`, `tools.js`, `prompt.js`, `sync.js`, `sync-service.js`, `main.js` target runner/hand-offs/botChat IPC, renderer hand-off lines/bot chat/Memory Hand-offs. 9 new `test/delegation.test.js` tests.
4. Checks: full phone unit suite passes; full desktop suite passes (64 pass, 2 smoke skipped). Emulator UI proof `out/v1300/phone_0*.png` and `phone_*_ui.txt`: Rook delegated note.txt to Researcher, target chat showed task and result, target remembered a fact, final answer used the result, hand-off line tapped open Researcher chat; Abliterated refused delegation and DB/store hashes stayed identical. Mock two-client proof `out/v1300/proof.txt`: real hand-off, split 3 joined + 4th cap refused, loop/depth-2 refusal, 183 ms timeout reported, handed-out laptop order approval card then approved, Abliterated local/remote/control hashes and request count unchanged.
5. Versions bumped: phone 1.13.0 versionCode 25; desktop 0.4.0; workflow artifact/tag names and docs updated.

Open / unverified:
- Real GitHub sync and a real Windows GUI/laptop approval run are unverified; mock GitHub API and Node harness used.
- Electron window was not launched in this Linux VM (no display); desktop UI covered by syntax, tests and packaged asar check.
- Release tags `v1.13.0` and `desktop-v0.4.0`, CI green and emulator install-over from official v1.12.0 to be confirmed after CI.

## 2026-12-25 - Milestone 24: Rook laptop control (phone v1.12.0, desktop v0.3.0)

Status: done. Desktop and phone tests green, Windows/Android CI builds green, releases v1.12.0 and desktop-v0.3.0 published, two-client mock proof passed, phone install-over and Laptop screen checked on emulator.

Done:
1. Backup branch `backup-before-control-v1120` created from live main `309ea7ad` before edits.
2. Desktop `control.js` + `control-log.js`: control OFF by default, six allowed actions, approval card data (exact command/full path/URL/app), approve/deny, denial never retried, one command at a time, 60 s timeout, 4,000 char output cap, red Stop latch until switch off/on, activity log JSON Lines last 200 lines, Abliterated guard before any state/store/log/remote access. `ctl-` records live in existing `tasks` kind; DesktopMirror skips them.
3. Desktop main/preload/renderer: Settings Laptop control card (switch "Let Rook control this laptop", red STOP, status, activity log), separate approval modal window (`approval.html`/`approval.js`/`approval-preload.js`) with Approve/Deny, control poll timer (12 s), mode switch closes approvals and calls `onAbliterated`.
4. Phone `LaptopControl.kt` + `LaptopActivity.kt`: one row (laptop name, connected, switch on/off/stopped, last action/result), six order buttons, red STOP, polling while open; Settings Laptop control card; manifest entry. `Sync.kt`: `SyncRules.isControlRecord`, `SyncDbMirror.apply` skips `ctl-` tasks, `SyncManager.controlPull`/`submitControlRecord` guard Abliterated and token. Version 1.12.0, versionCode 24.
5. Tests: desktop `control.test.js` 13 tests (log reader/writer, approve, deny, switch off, stop, phone stop, timeout, output cap, one-at-a-time, unsupported actions, Abliterated hashes, helpers). Full desktop local suite 55 pass, 2 smoke skipped, 0 fail. Phone `LaptopControlTest` 5 tests passed with local Gradle.
6. Mock proof `out/v1130/proof.txt`: two clients over local mock GitHub HTTP: default OFF; switch ON row; list folder order -> approval card exact folder path -> approve -> phone sees result/approvedBy; deny run_command -> phone denied, nothing ran, no retry; Stop during 30 s command -> phone stopped, laptop latch, new order refused; switch OFF -> phone row OFF, new order pending with no card/log; Abliterated laptop and phone -> store, control/log, remote hashes and request count unchanged.
7. Version/workflow/docs updates for phone v1.12.0 and desktop v0.3.0; release tags v1.12.0 and desktop-v0.3.0. Temporary sync branches deleted; backup branch `backup-before-control-v1120` remains at `309ea7ad`; live main at `51f14e44`.
8. Windows CI fix: desktop control tests run JS from quoted script files; `runShellCommand` uses Node shell mode so `cmd.exe` keeps quoted Windows paths intact; default open app/URL also use shell mode on Windows. Android build run `51759020826` success (v1.12.0); desktop build run `51760126532` success (desktop-v0.3.0). Packaged `resources/app.asar` version 0.3.0 contains `src/lib/control.js`, `src/lib/control-log.js`, `src/main/approval-preload.js`, `src/renderer/approval.html`, `src/renderer/approval.js`.
9. Releases verified: v1.12.0 APK 4,862,821 bytes sha256 `b5694f47083860da4e72b40673c502b7da6a1365ef7e486c488729ceeebb0dbc`, versionCode 24, versionName 1.12.0, cert `CN=Pocket CI` SHA-256 `dfc2e79da5669ca59dfb7993b27d0d624703703841359d7e1995145856012eb9`; official v1.11.0 -> v1.12.0 install-over succeeded on emulator; `LaptopActivity` screen screenshot `out/v1130/phone_laptop_screen.png` shows laptop row, red STOP, Last order and action cards with no crash. desktop-v0.3.0 target `51f14e44`: `Rook-Setup-0.3.0.exe` 87,886,665 bytes sha256 `21fbfc255a24d730f64bcbfe8097953f4104cf46b703c999563624a924d743a2`; `Rook-0.3.0-win.zip` 121,733,797 bytes sha256 `9b0a4d752b18d99edbfdbfa4a84cee1e438f9c208e11d0865e3801617c7c74a3`. desktop-v0.2.0 and desktop-v0.1.0 assets unchanged (asset ids/sizes same).

Open / unverified:
- Real GitHub sign-in and repo use with a real token is unverified; mock GitHub API used.
- Real Windows laptop GUI/approval window was not run in this Linux VM (no display); packaged app.asar, Windows CI unit tests and control logic tests pass. Opening real apps/URLs and `taskkill` on a real Windows laptop remain unverified.
- The phone Laptop screen visual check was against local data with no real laptop; the live phone row in the mock proof was checked from the phone store helper, not a second Android UI instance.

## 2026-12-25 - Milestone 23: Rook desktop v0.2.0 (shared memory on Windows)

Status: built, local desktop tests green; Windows CI build and release `desktop-v0.2.0` pending.

Done:
1. Backup branch `backup-before-desktop-v020` created from live main `43e94b69` before edits. Phone app untouched this piece (temporary fixture tests removed).
2. `desktop/src/lib/sync.js`: SyncRules/SyncJson/SyncMerge/SyncCrypto/SyncStore/SyncIds/GitHubSyncRemote/SyncEngine/DesktopMirror, matching phone `Sync.kt` (same seven kinds, canonical JSON, AES-GCM `R1:` format, LWW, tombstones, union merge, conflict retry).
3. `desktop/src/lib/sync-service.js`: SyncService with pull/push, debounce, 15 s quiet retry, status line, Abliterated/block guard, chats summary. `DesktopMirror` maps `%APPDATA%\Rook\memory.json` rows with monotonic ids.
4. `desktop/src/lib/github.js`: phone device flow (same client ID, scope, endpoints), GitHubAuth token store in `%APPDATA%\Rook\github.json`, one-tap sign-in with browser open.
5. `desktop/src/main/main.js` + preload + renderer: sync setup, pull on open and while focused, push after Normal turn/save/delete, Settings Sync card (status, Sync now, Sign in to GitHub), Memory page Facts/Delete, Open tasks, Chats, Bots, Skills. `keys.js` `loadSyncKey`; desktop workflow passes `ROOK_SYNC_KEY` secret and targets `desktop-v0.2.0` artifacts; package version 0.2.0.
6. Shared fixtures: `desktop/test/fixtures/phone-store/` generated by the real phone v1.11.0 app on the emulator (memory tombstone + live fact, chats, messages, bots, tasks); `desktop/test/fixtures/desktop-store/` generated by desktop code. Desktop tests decrypt phone fixture byte-exact and pull it into desktop memory; temporary phone test decrypted/read desktop fixture (`PHONE_DECRYPTED_DESKTOP_FIXTURE_OK kinds=7`).
7. `desktop/test/sync.test.js` (11 new tests) covers fixture, two desktop instances vs one remote (chat, memory, delete, both-write), failed push/quiet retry, no-token, Abliterated hashes/requests unchanged, conflict retry, LWW/tombstones/no-loss, device flow, private repo creation. Full desktop suite locally: 42 pass, 2 smoke skipped (no model keys), 0 fail.
8. Mock GitHub HTTP proof in `out/v1200/proof.txt`: auto private repo on open, encrypted push, pull, delete tombstone, both-write keeps both, 503 failure + quiet retry, Abliterated local/remote hashes, request count (98->98) and memory.json unchanged.

Open / unverified:
- Real GitHub use (repo create/sync with a real token) is unverified; mock GitHub API used, as in the phone sync piece. Device flow tested with injected HTTP only.
- Electron window was not launched here (no display/Electron binary); UI changes are checked by syntax and existing CSS tokens only. CI builds the Windows installer and portable zip and runs the desktop tests.
- Laptop control is not in this piece (comes next).

## 2026-12-25 - Milestone 22: Rook v1.11.0 (shared memory sync layer, phone only)

Status: built, local unit tests green; release v1.11.0 (versionCode 23) pending CI.

Done:
1. Backup branch `backup-before-v1110` created from live main `99e4fda` before edits.
2. New `Sync.kt`: `SyncRules`, `SyncRecord`, `SyncJson`, `SyncMerge`, `SyncCrypto`, `SyncStore` + `SyncIds`, `SyncRemote`/`GitHubSyncRemote`, `SyncEngine` (pull all -> export -> merge -> apply -> write local -> push, 3 conflict retries), `SyncDbMirror`, `SyncPrefs`, `SyncHooks`, `SyncManager` (IO scope, mutex, 400 ms debounce, 60 s pull interval, 15 s quiet retry, status line).
3. `MemoryDb` raw row helpers for facts, tasks, bot messages, bots, skills and file index; `MainActivity` sync setup, pull on resume, foreground poll, push after Normal turns and save hooks in `Memory.kt`, `Bots.kt`, `BotScreens.kt`, `MainActivity` skill/file offers.
4. Settings Sync row (`activity_settings.xml`, `SettingsActivity.kt`): last sync time, **Sync now**, **Not signed in to GitHub** when no token, Abliterated off line and no-op button.
5. `BuildConfig.SYNC_KEY` from `ROOK_SYNC_KEY` (fallback `rook-sync-key-v1-4f8a2c91d7b35e60`); versionCode 23 / versionName 1.11.0; CI workflow passes `ROOK_SYNC_KEY` secret.
6. Unit tests `FeaturesV1110Test.kt` (11 new): LWW, tombstones, no-loss merge, equal-stamp tie, crypto, plain local/encrypted remote, two clients against shared remote (chat, memory, delete, both write), failed push retry, 409 conflict retry, status/abliterated gate, private repo creation. Full local suite 248 tests green.
7. Emulator proof on debug build with local mock GitHub API: auto-created private `pocket-agent-sync` (`auto_init: true`), uploaded 7 encrypted files; Normal chat/memory pushed with no plaintext in remote `.enc`; Settings status + Sync now worked (request count 55 -> 63); Abliterated kept local hashes, remote hashes and request count unchanged before/after and after 15 s; simulated 503 failure left local SQLite/remote files whole and the quiet retry pushed after recovery (requests 100 -> 112, remote `messages` hash changed). Artifacts in `out/v1110/` and screenshots in `screenshots/v1110/`.

Open / unverified:
- Emulator proof used a local mock GitHub API, not the real GitHub service; real repo creation/upload will run when Corbin first syncs with his GitHub account connected.
- Two-client proof ran as two `SyncEngine` instances against one shared fake remote (JVM unit tests), not as two physical devices.
- The real Windows app does not read the store yet (next piece).

## 2026-12-25 - Milestone 21: Rook v1.10.0 (live browser card + working docket flow)

Status: built, local unit tests green; release v1.10.0 (versionCode 22) pending CI.

Done:
1. Backup branch `backup-before-v1100` kept at live main `e0f5e74`.
2. In-chat live browser card: `BrowserCard.kt` (`InChatBrowser`, `BrowserRules`, `TakeoverHost`, `CardWebJs`), `UiItem.Browser`, `item_browser_card.xml`, `ChatAdapter.bindBrowser`, MainActivity card/sheet integration. Status line, highlight overlay, Take over / I'm done in, full-screen sheet with close and back.
3. Take over pauses Rook in `TakeoverHost.awaitTurn()` awaited outside the tool timeout; I'm done in completes the turn; verified with a `read_page` job that blocked while taken over and finished after I'm done in.
4. Browser tool fixes: correct host and 404 move-on; postback/redirect/challenge waits; `__doPostBack` direct retry once; radio/checkbox/select/label clicks; type by label and select options; detailed failure messages; prompt guidance in `Agent.kt`.
5. Real site proof on emulator (mock model server driving real WebView): older host 404 -> `tos.aspx` -> Yes -> `rbCrName` -> Last Name Smith / First Name John -> submit -> JOHN SMITH JR -> Case List -> CR-94-314903-A -> Summary -> Docket (`CR_CaseInformation_Docket.aspx`, "Criminal Case Docket Page"). Case-number flow passed earlier with year 1994 / number 314903.
6. Screenshots in `screenshots/v1100/`: 01 card spectating with live docket, 02 take over (WebView live, full-width I'm done in), 03 after I'm done in ("You are done in. Rook carries on."), 04 expanded sheet (Terms page).
7. Unit tests: `FeaturesV1100Test.kt` new; `gradle testDebugUnitTest` green locally.

Open / unverified:
- Final-build expanded sheet was verified with the Terms page (live page renders after reload); a live docket screenshot inside the expanded sheet was not recaptured on the final build.
- Scrolling inside the card WebView while taken over was patched with `requestDisallowInterceptTouchEvent`; gesture-level scroll proof is not in the final screenshot set.
- One emulator run hit an input-dispatch ANR and one hit a slow `Check.aspx` timeout under load; retry passed. TeamTest remains flaky under emulator load.
- Abliterated card styling was not recaptured in this milestone; card uses the shared palette fields.

## 2026-12-25 - Milestone 20: Rook v1.9.0 (side menu bots as contacts)

Status: released v1.9.0 (versionCode 21), CI green.

Done:
1. Backup branch `backup-before-v190` created from live main `17f2a9c` before edits.
2. New side menu overlay in `MainActivity` opened by the top-left bot name / Rook (44dp title target). Top row round Search + Close; rows Automations (Routines), Library, Projects (Bots screen; Abliterated explain sheet); back closes menu.
3. Bots as contacts: active bots from `MenuRules.contacts`, round avatar in `BotColors.of(bot.color)` with first letter, name, Active tag; 52dp rows in a ScrollView. Tap switches bot and opens its chat. Empty branch shows `MenuRules.EMPTY_BOTS_LINE` + New bot row (opens BotsActivity form with `new_bot`).
4. Past chats: `MemoryDb.recentChatTitleRows` + `MenuRules.chats` show up to 8 plain-text titles, newest first, unique per bot; tap opens that bot's chat.
5. Bottom bar: active bot avatar (opens Bots), round New chat (fresh in-memory chat for active bot in Normal, restart in Abliterated, saved past chats kept), Chat pill.
6. Abliterated menu: rows kept, no bots and no past chats (nothing read from DB), plain line, dark red palette with no pink.
7. Bot editor: colour chips 2 rows of 3; Edit prefills name and job. Colours unchanged in `BotColors`.
8. Tests: `FeaturesV190Test.kt` 7 new tests. Total 229 pass locally.
9. Emulator proof 390x844, screenshots/v190/00-05: initial menu, menu with bots and past chats, bot contact opens chat, past chat opens chat, new chat, Abliterated menu. Bot colours created through editor (Worthy teal, Ai Page red) and DB (Dale green, Traffy amber).

Open / unverified:
- Empty "no bots yet" menu branch is not reachable on device because Rook is always seeded; covered by unit tests.
- Bot editor colour-chip layout fix was compile-checked; its emulator screenshot was not recaptured after the emulator became unstable.

## 2026-12-25 - Milestone 19: Rook v1.8.0 (Abliterated refresh/delete + app lock)

Status: released v1.8.0 (versionCode 20), CI green.

Done:
1. Backup branch `backup-before-v180` created at live main `a4682eb` before edits.
2. Abliterated refresh button in top bar (44dp, left of speaker, hidden in Normal), small confirm sheet (Cancel / Restart). Restart clears transcript, in-memory context, temp files and running task, then shows fresh welcome. Normal mode untouched.
3. Abliterated delete on close: `finish()`, `onDestroy()`, stale `cache/incognito_files` deleted in `MainActivity.onCreate`; `SessionStore.onActivityDestroyed()` and `AbliteratedRules` added.
4. Settings row "Lock app with phone password" off by default; on/off both ask the phone credential with KeyguardManager; no lock screen shows one plain line and keeps it off; only a boolean is saved.
5. `LockActivity` opaque shield + `RookApp` lifecycle watcher: lock on open and on return from background; cancel keeps shield up; Back swallowed; cold start via launcher goes to shield; MainActivity hidden while covered.
6. Tests: `FeaturesV180Test.kt` 14 new tests (lock machine + plain lines, Abliterated reset/close/destroy). Total 222 pass locally.
7. Emulator proof 390x844, screenshots/v180/00-13: Abliterated refresh/confirm/cancel/restart, close + force-stop cleanup, Settings no-lock line, PIN on flow, shield after cancel, background prompt + unlock, PIN off flow, cancel turn-on line. System prompt screenshots are black (FLAG_SECURE); verified by UI hierarchy text and PIN entry.

Open / unverified:
- Real phone check: OEM lock screen prompt look/feel (PIN, pattern, password, biometric), Android 8-10 OEM behavior, real process death locking, opening from share sheet/notification while locked.
- Emulator proof used debug build and mock model; no live GitHub/model use in this version.

## 2026-12-25 - Milestone 18: Rook v1.7.0 (free cloud computer, piece 6a)

Status: released v1.7.0 (versionCode 19), CI green.

Done:
1. Backup branch `backup-before-v170` from live main `cd08cb91` before edits.
2. GitHub device-flow scope changed to `repo workflow`; Cloud screen checks scopes and offers Reconnect (restarts flow via Connectors extra connect=true).
3. New `Cloud.kt` and `CloudActivity.kt`: private repo setup on tap only (rook-machine + task.yml + rook_runner.py), workflow YAML, runner script, CloudApi, zip readers, CloudRunner, last 5 runs, free limit line.
4. `cloud_run` tool with approval card, one-line progress in chat, file card on done, plain failure log tail bubble, Abliterated off line. Cloud row in Tools hub.
5. Tests: `FeaturesV170Test.kt` 9 tests (SnakeYAML parse, zip read, rules, stub API, full stub runner flow + failure + dispatch error, ToolRunner approval/Abliterated, real GitHub bad-token 401). Total 208 pass locally.
6. Local checks: SnakeYAML parses extracted task.yml; rook_runner.py ran locally for shell/fetch/write/python; artifact zip + status line mirrored in shell. act not run (no Docker).
7. Emulator proof 390x844, screenshots/v170/00-13: scope missing, Reconnect opens Chrome, not-ready, Set up (stub POST repo + PUT files), ready, approval card, run against local stub (queued/running seen, done, artifact downloaded, file card, viewer), Cloud last 5 runs with Open, failure bubble with log lines, Abliterated line.

Open / unverified:
- NO live dispatch on Corbin's account. No real `rook-machine` repo, no real workflow run on GitHub Actions, no real artifact from a GitHub runner. The emulator run used the local stub for GitHub API. First real dispatch is Corbin's to trigger from the phone.
- Real token scope header (x-oauth-scopes) not seen from a real OAuth token; scope parsing covered by stub/unit tests and real device-code request with repo workflow scope.
- act/Docker container run of the workflow not done (no Docker).
- Browser (Playwright) and second machine are piece 6b, not added.

## 2026-12-25 - Milestone 17: Rook v1.6.0 (connectors and approvals)

Status: released v1.6.0 (versionCode 18), CI green.

Done:
1. Backup branch `backup-before-v160` from live main `76de975` before edits. `samples/v150/` files added to main from the real v1.5.0 emulator files.
2. New `Approvals.kt`: ApprovalRequest/Record/Store, ApprovalGate (nothing runs without Approve, Deny cancels, restart restore, Abliterated stores nothing), ApprovalRegistry, ApprovalBridge, ApprovalRules/Texts with plain lines. MemoryDb v6 adds additive `approvals` table.
3. Approval cards in chat (`UiItem.Approval`, `item_approval.xml`, ChatAdapter): what, where, exact text/amount, Approve/Deny, status. MainActivity shows and persists cards, restores waiting cards on chat load, runs a restored approved action once, and rejects writes without approval.
4. Tools gated: gmail_send, send_sms, open_sms_draft, share_message, calendar_create/update/delete, gcal_create/update/delete, delete_task, github writes, mcp_call, request_payment. Legacy confirmation fallback kept only when no approval UI is attached (unit tests).
5. GitHub: `GitHubConnector.kt` with device flow (public client ID, no secret), connector state machine, private prefs token store, REST client for repos/file/issues/PRs and write tools. `ConnectorsActivity` in Tools hub: connect, code, open browser, poll, connected/disconnect; Google line, Notion/Slack not built, MCP server URL+headers and List tools, payment limitation.
6. Custom MCP client `Mcp.kt` (JSON-RPC over streamable HTTP, JSON/SSE), tools mcp_list_tools/mcp_call with approval for write-named tools, unit tested with a local fake; not tested with a real third-party MCP server.
7. Payment: request_payment approval card, Approve opens URL in browser, plain "Rook cannot pay itself" line; no card fields anywhere. README states the limit.
8. Tests: `FeaturesV160Test.kt` 13 tests. Total 199 pass locally.
9. Emulator proof 390x844: screenshots/v160/00-13. Real device flow start/poll against github.com (code C7B0-6CF0, Chrome opened; token step impossible without Corbin's login). Simulated token + local GitHub stub serving real fetched data (README 39,514 bytes, 9 repos); app did real reads through its client; denied GitHub issue card (no POST); approved calendar card (real phone event created); waiting card survived force-stop and approved once after restart.

Open / unverified:
- Real GitHub token completion and real authenticated GitHub reads/writes are NOT tested live. Connected state and tools used a simulated token and local stub with real GitHub data. A real issue was not created.
- Real third-party MCP server not tested; only the local fake server in unit tests.
- Abliterated hiding Normal approvals and storing nothing is unit-tested, not re-proven with a new emulator screenshot.
- Notion and Slack are not built (by design). Google stays through existing path and 2SV requirement.
- `samples/v150/` files added for Corbin to open in Google Sheets/Slides; those office-app checks remain open.

## 2026-12-25 - Milestone 16: Rook v1.5.0 (files and media)

Status: released v1.5.0 (versionCode 17), CI green.

Done:
1. Backup branch `backup-before-v150` at live main `621de6404f63828aa1a6ff0276d03734aa2cce2e` before edits.
2. New `MediaFiles.kt`: DataReaders (JSON, YAML, XLSX, PPTX, CSV summaries + text), XlsxWriter and PptxWriter (hand-written OOXML zip), TableInput/Slides, MediaRules (file card preview, audio/video detection, plain not-supported lines).
3. FileStore/FileRules/`make_file` accept xlsx and pptx; MainActivity reads xlsx, pptx, json, yaml, csv attachments through the picker/share path with a chat summary note and wider picker MIME filters; read_sheet tool reads json/yaml/pptx too; ChatAdapter file cards show kind, size and preview; FileViewer shows JSON pretty and YAML; Library previews PPTX slides; new MediaActivity screen in the Tools hub; Agent prompt updated for new formats.
4. New `FeaturesV150Test.kt` (13 tests): parsers, writer required parts, XML well formed, bold header, round-trip cells/slides, slides split, FileStore xlsx/pptx + incognito wipe, preview cards, audio/video lines. 186 tests green locally.
5. Emulator proof 390x844 (debug + local mock model server): screenshots/v150/00-11; made and opened xlsx and pptx, attached real xlsx and real JSON from Downloads and read them, Media and Library screens.
6. Real file check on build machine with python zipfile/ElementTree: both files valid zips, all XML well formed, expected cells and slide text present. LibreOffice / openpyxl / python-pptx not installed here -> opening in office apps is unverified.

Open / unverified:
- Opening made xlsx/pptx in Excel, Google Sheets, LibreOffice, PowerPoint, Google Slides was NOT tested (no such software on the build machine; no physical phone).
- Audio and video are not supported; no free keyless on-phone audio transcription path was found, so they are plain "not supported yet" lines.
- Files made in Abliterated still go to the temp folder and are wiped on exit; verified by unit test and existing mode logic, not re-proven with a new emulator screenshot.

## 2026-12-25 - Milestone 15: Rook v1.4.0 (routines and initiative)

Status: released v1.4.0 (versionCode 16), CI green.

Done:
1. Backup branch `backup-before-v140` at live main `fbba6c0286e9c66c412c0c5e978a2f656f33434f` before edits.
2. New `Routines.kt`: Routine/RoutineRun/Suggestion models, RoutineStore interface, pure RoutineRules (5 min floor, hourly/daily/weekdays next-run maths, 15 min watch floor, 5 watch cap, 10 min trigger guard, late flag, >10 active warning, one-line helper), RoutineScheduler (save/pause/resume/delete/run now), RoutineEngine (due check, Abliterated wait, watch/gmail trigger check, guard, one-line trigger post, bot chat turn, run row, next-run chain), RoutineWorker (WorkManager CoroutineWorker, background model with bot memory/skills/web, 5 steps, 90 s), ExactAlarm/RoutineAlarmReceiver, ModePrefs, SuggestionRules.
3. `MemoryDb` v5 additive tables + routine/suggestion/file_opens methods; `MainActivity` routes repeating `schedule_job` to routines, saves the mode flag, delivers unshown routine runs to the open chat and reloads on resume, builds suggestion cards after Normal replies, records file opens; new `RoutineActivity` screen and `item_suggestion.xml` card; Tools hub row "Routines"; manifest registers RoutineActivity and RoutineAlarmReceiver.
4. Webhook left out: no verified free relay without sign-up; nothing invented.
5. 173 tests green locally (159 existing + 14 new FeaturesV140Test.kt).
6. Emulator proof 390x844 (debug + local mock model and page servers): screenshots/v140/01-09; real page change fired the watch, chat shows trigger line, routine turn and history row; suggestion appeared after 3 repeats and Add opened the prefilled form; Abliterated screen says routines are off.

Open / unverified:
- No physical phone; boot-rearm after a real phone restart and OEM battery managers not tested (WorkManager unique work is persisted by the library; alarm uses exact only if Android allows).
- Gmail trigger live firing not verified because Gmail was not connected on the emulator; not-connected path is tested and shown as one line.
- Watch firing in the emulator used Run now to skip the 15 minute wait after changing the page; timing maths and guard are unit-tested.
- Webhook left out (see 4).

## 2026-12-25 - Milestone 14: Rook v1.3.1 (skill menu and Abliterated images)

Status: RELEASED v1.3.1 (versionCode 15)

Done:
1. Backup branch `backup-before-v131` created from live main `9d4ab8bd7e3a4ffd4934f0ae6dc2c3683b51bac3` before any edit. Temporary branch `sync-desktop` deleted.
2. Skill button removed from every reply. `BubbleRules.kt` defines the long-press menu (Copy, Save as skill, Retry on bot replies only, Share, Delete) and the auto-offer rule. `ChatAdapter` opens an anchored PopupWindow with 24dp line icons and the mode palette; text selection is off on bubbles. `MainActivity` handles copy, retry (re-sends the user message before that reply), share, delete, and Save as skill opens the existing prefilled `SkillDialog`.
3. `Agent`: `ParsedReply.Final(text, offerSkill)`, `splitOffer` strips `OFFER_SKILL: yes`, structured `{"final":...,"skill":true}` also works, `Agent.lastOfferSkill`; prompt rule tells the model to add the marker only for a real repeatable method. Offer button shows only on that Normal-mode reply.
4. Abliterated images: cause was the Kitani text model answering image asks as text or make_file, and attached images being filtered out for Abliterated. New `ImageRequests.kt` classifies generate/edit requests before the model call; both modes then use the free Pollinations path (`ImageGen.fetch` + `FileStore.saveImageBytes`), real file, card, viewer. Abliterated shows one plain line naming the Normal image model and still saves nothing to memory; files stay in the temp folder and are wiped on leaving.
5. Editing: source picture from attachment or named file in Rook's folder; Normal vision model (`ModelClient` with the image) writes one text-to-image prompt; Pollinations renders a new file (`edited-image.jpg`).
6. Tests: 159 unit tests pass (144 old + 15 new in `FeaturesV131Test.kt`): plain answer no offer, genuine method one offer, marker stripped, every bubble menu, retry only on bot replies, receipt/screenshot/edit classifiers, non-image requests stay normal, prompt lines.
7. Emulator proof at 390x844 (debug build with local fake OpenAI-compatible server for text/vision; Pollinations real): `screenshots/v131/01` plain answer with no skill offer; `02` long-press menu on the bot bubble with Copy/Save as skill/Retry/Share/Delete; `03` method reply with the one offer button and no marker text; `04` Abliterated `generate a receipt`: real `receipt.jpg` card plus the plain line that it came from the Normal image model; `05` receipt opened in the in-app image viewer; `06` Abliterated edit request `make receipt.jpg look like a phone screenshot`: new `edited-image.jpg` card; `07` edited image in the viewer; `08` red Abliterated long-press menu; `09` Save as skill from the menu opens the prefilled form.
Open / unverified: no physical phone; emulator used the local fake server for chat and for the vision prompt step (no keys in the sandbox), so real Kitani and real Gemini vision for the edit step are proven in CI smoke only, not in the emulator; Pollinations image fetch itself was live. Pixel-level retouching is not done: edit renders a new image from a vision-model prompt.

## 2026-12-24 - Milestone 13: Rook desktop v0.1.0 for Windows

Status: BUILT (desktop workflow on windows-latest; release desktop-v0.1.0)

Done:
1. Backup branch `backup-before-desktop-v010` created from live main `5e7dfd8abab6737c0cc80044496b7e51964af8a6` before any edit.
2. All new code under `desktop/` plus `.github/workflows/desktop.yml`; no Android file touched.
3. Electron plain-JS app: `src/main/main.js` + `preload.js`, window `src/renderer/` (Normal/Abliterated palettes copied from Palette.kt, streaming, Copy, Retry, file cards, Memory and Settings views), `src/lib/` modules copied in behaviour from Android: `prompt.js` (system prompt + Abliterated rules + desktop note), `endpoints.js`, `models.js` (Gemini/OpenAI SSE streaming), `keys.js` (env + build-time `keys.generated.js`, never committed), `memory.js` (`%APPDATA%/Rook/memory.json`, phone v4 record shape), `files.js`/`readers.js` (Documents/Rook, temp incognito folder, xlsx/pdf/docx/image reading), `tools.js` (all tools in one module), `agent.js` (same loop and parseReply, step cap 12, tool-result wording).
4. Abliterated: MemoryService writes nothing, temp files in `%APPDATA%/Rook/incognito_files` wiped on leaving mode and on quit.
5. Tests: `node --test` (33 tests: keys/endpoints, memory shape/recall/promptBlock, tools routing/files/limits/unknown tools, Abliterated no-save + temp wipe, agent loop + fallback + cap, SSE request shape via local server, real-model smoke test gated on keys).
6. Windows workflow: writes keys from repo secrets at build time, runs tests (smoke with real model), builds NSIS installer `Rook-Setup-0.1.0.exe` and portable `Rook-0.1.0-win.zip` with electron-builder, attaches both to release `desktop-v0.1.0`.
Open / unverified: no Windows laptop or Windows runner was available locally; the Electron window was not launched or screenshotted here (no display or GTK in the sandbox); the real model smoke test runs only in CI with secrets; installer and portable zip are verified by CI and the release page.

## 2026-12-24 - Milestone 12: Rook v1.3.0 (named bots, group chat, skills, offline search, Library)

Status: RELEASED v1.3.0 (CI run 51686562737 green, release v1.3.0, APK verified and live-checked on emulator)

Done:
1. Backup branch `backup-before-v130` created from live main `e89178a7e6dd66a5483b2258383f0e810edb9fc8` before any edit.
2. Bots: `Bots.kt` (`Bot`, `BotColors`, `BotRules`, `BotPrefs`, `SkillDialog`, `BotPrompt`), MemoryDb v4 (`bots` seeded with Rook id 1, `bot_id` on facts/tasks, `bot_messages` with old `messages` copied to Rook), `MemoryService(botId)` per-bot facts/tasks/chat/prompt. `BotsActivity` create/edit/recolour/archive/switch; Rook cannot be archived or deleted. Main header shows active bot; tap opens Bots. Abliterated is phone-wide: no bot switching, no memory/skill writes, header stays Rook.
3. Group chat: `GroupRules` (2-6 bots, Abliterated max 2, @ mention targets, hand-off cap 3), `GroupTeamOps` (send_message to named bot, capped), `GroupChatActivity` (coloured name on each bubble, hand-off lines, saved threads in Normal, in-memory incognito group). Bots screen lists threads + group form.
4. Skills: `Skill`/`SkillRules`/`SkillOps`, `skills` table per bot, Save as skill button on agent cards with prefilled dialog, `SkillsActivity` list/add/edit/delete/copy, tools `use_skill`/`save_skill`/`list_skills`, reply shows `Skill used: ...`.
5. Search: `SearchEngine` offline over chats (bot + group), bots, files, skills, routines, run history; `SearchActivity` grouped results with bot + date; tap opens the item.
6. Library: `LibraryRules` + `LibraryActivity` over files folder + links from stored chats, newest first, kind chips, bot filter, previews, View/Share/Delete; `file_meta` records the making bot. Tools hub rows for Bots, Skills, Search, Library; new icons ic_star/ic_search/ic_library.
7. Gates: 144 unit tests pass (133 old + 11 new `FeaturesV130Test.kt`); CI run 51686562737 green on main `eb130563c73dd72204474dcab228513c19ce82db`; release APK 4,617,385 bytes SHA-256 `57b39e5a3e897794e5bc34b3a204e4f0d6ce003c01dd3bc113812cfa8126167f`, cert `dfc2e79da5669ca59dfb7993b27d0d624703703841359d7e1995145856012eb9`, versionCode 14 / 1.3.0. Install-over from v1.2.0 kept chat, open task, files, contact and calendar event. Live emulator proofs: created Scout and it answered in its own chat; Save as skill dialog from the card; `use_skill` ran with ok=true and the reply showed `Skill used: Sea Fact`; copied skill to Rook; group "Research desk" @ mention got replies from both Rook and Scout and a real `send_message` hand-off Rook -> Scout; Search "budget" returned real chats and files; Library showed real files and opened budget.xlsx in the viewer. 22 screenshots in `screenshots/v130/`.
Open / not verified live: no physical phone; Abliterated incognito group with exactly 2 bots was not run live (cap/limit rules covered by unit tests; Abliterated Bots screen and sheet captured); one live `use_skill` turn hung after the tool result on the second Gemini call (upstream model fallback), a retry on a fresh turn completed; no automated UI tests.

## 2026-12-24 - Milestone 11: Rook v1.2.0 (Gmail/Calendar, sheets/photos, contacts/SMS, tasks, shortcuts)

Status: RELEASED v1.2.0 (CI run 51682908638 green, tag/release v1.2.0, APK verified and live-checked on emulator)

Done:
1. Backup branch `backup-before-v120` created from live main `01c9e306ac4422708e100f26483e52e62eb7e2f5` before any edit.
2. Gmail/Google Calendar: `GoogleOAuth.kt` (loopback + PKCE, incremental scopes, refresh, EncryptedSharedPreferences), `GmailClient.kt`, `CalendarTools.kt` (Google client + Calendar Provider phone calendar with local "Rook" calendar). Tools hub + `MailActivity`, `CalendarActivity` (`NewScreens.kt`). Tools `gmail_*`, `calendar_*`, `gcal_*`. Send mail/SMS always show the exact draft/text and wait for a YES/tap.
3. Files/media: `SheetReader.kt` XLSX/CSV/TSV tables, PPTX slides, JSON pretty; XLSX/PPTX viewer; chat file card Extract table / Summarize sheet buttons; `read_sheet`, `summarize_sheet`, `read_image`, `extract_text` tools; XLSX/PPTX share-in text extraction.
4. Contacts/SMS: `ContactsSms.kt` (search, normalize, split, confirm text, send, recent inbox), `ContactsActivity` with permissions at point of use; `search_contacts`, `send_sms`, `open_sms_draft`, `share_message`.
5. Automation: `Automation.kt` (rules, controller, GatherWorker -> CompareWorker -> NotifyWorker chain via WorkManager, real notifications, run history), MemoryDb v3 `automation_tasks`/`automation_runs`, `TasksActivity` (create, run now, pause, resume, history, delete). Tools `create_task`, `list_tasks`, `pause_task`, `resume_task`, `run_task_now`, `delete_task`, `task_history`.
6. Shortcuts: `ShortcutsActivity` with Spotify/Maps/notes deep links and plain "no public API" notes; static launcher shortcuts Tasks/Tools (`res/xml/shortcuts.xml`); manifest `<queries>` for Android 11+ package visibility; Maps deep link verified live; missing apps reported plainly.
7. Design kept: Normal dark black-blue, Abliterated dark red no-pink; new 24dp line icons; Abliterated shows Tasks off, no memory writes and temp files wiped as before.
8. Gates: 133 unit tests pass (114 old + 19 new); CI run 51682908638 green on `ada0d01863d8d826a6f125ec96d0b987a5fef12c`; release APK 4,549,400 bytes SHA-256 `340a3fd75c3c1ba1089eb53ed4153b5f1ea565aa66a42431d6e8e439b5742121`, cert SHA-256 `dfc2e79da5669ca59dfb7993b27d0d624703703841359d7e1995145856012eb9`, versionCode 13 / 1.2.0; install-over v1.1.1 kept chat/task/6 files; emulator proofs: calendar event created in provider, contact SMS draft + Messages draft opened, XLSX table read in viewer and chat, sheet summary, CSV extract-table card action, photo read, task Run now with real notification + history, Maps opened; 25 screenshots in `screenshots/v120/`.
Open / not verified live: real Google sign-in and Gmail against Google's servers needs Corbin's one-time Desktop-app OAuth client in Tools > Mail (emulator has no Google account); OAuth/Gmail/GCal HTTP flows covered by unit tests against a local HTTP server. Spotify and a notes app are not installed on the emulator; their deep links are covered by rules tests and the "not installed" screen. No physical phone.

## 2026-12-24 - Milestone 10: Rook v1.1.0 (in-app viewers, Kitani Abliterated, Pollinations images, icon/design)

Status: RELEASED v1.1.0 (CI run 51644109459 green, tag/release v1.1.0, APK verified and live-checked on emulator)

Done:
1. Backup branch `backup-before-v110` created from live main `4a3eb2a09eec58f261645936b6190ad14ba6af0f` before any edit (existing `backup-v090` kept).
2. In-app viewer: `FileViewerActivity.kt`, `activity_viewer.xml`, `FileRenderers.kt` (Markdown + DOCX), `ZoomImageView.kt`, viewer wiring in `FilesActivity.kt`/`ChatAdapter.kt`/`MainActivity.kt`. Formats: MD rendered (heading, bold, bullets, code, links), CSV table, TXT scroll, image full screen pinch/pan/double-tap zoom, PDF page by page via `PdfRenderer`, DOCX unzipped `word/document.xml` rendered. Never opens another app; Back returns.
3. Abliterated: `AgentPrompt.abliterated()` (hard/adult/personal/dark questions and document creation, no lectures/refusals); incognito rules kept (0 memory writes, temp files/images wiped on leaving/closing, background tools refused). Hardwired free Kitani (`https://api.kitani.ai/v1`, `qwen/qwen4-35b-a3b-abliterated`, 200 req/day, account thatscorb98@gmail.com); key only in GitHub secret `KITANI_API_KEY`; account/key never committed or printed. Optional custom endpoint still overrides.
4. Image generation: `ImageGen.kt` + `make_image` tool using keyless Pollinations classic (`image.pollinations.ai/prompt`), validated image bytes; checks of Gemini/NVIDIA free image availability and Pollinations live test done; Pollinations chosen because it returned a real JPEG with no key and no cost. Plain wait message on 402/429. Normal and Abliterated image cards, saved to Documents / temp folder, open in image viewer.
5. Rook identity: manifest label + launcher aliases `.LauncherNormal`/`.LauncherAbliterated` switched by mode, header, task switcher, About, Settings, Notifier, README title, strings. Package `com.corbin.pocketagent` and repo unchanged. Adaptive vector icon (blue-black Normal, dark red Abliterated), round-mask launcher screenshots both, splash captured live.
6. Design: `Palette.kt` gradient fields, `Ui.kt` gradient/elevation/ripple/glow helpers, `TypingDotsView.kt`, welcome state, floating input bar, image preview card, refreshed Files/Settings/Scheduled/Memory; 390x844 screenshots including keyboard open.
7. Live proofs (official v1.1.0 release APK, 780x1688 at density 320 = 390x844, API 35 google_apis emulator):
   - Installed official v0.9.0 then official v1.1.0 over it: `Success`, versionCode 9 -> 11, same cert SHA-256 `dfc2e79da5669ca59dfb7993b27d0d624703703841359d7e1995145856012eb9`; old chat restored on first Rook launch (`00b_upgrade_kept_chat.png`).
   - Normal chat Gemini HTTP 200 (`Say hello to Corbin...` -> `Hello, Corbin!`); NVIDIA fallback HTTP 200 113 s when Gemini returned `MALFORMED_FUNCTION_CALL` on the DOCX request; Kitani Abliterated HTTP 200 (1.6-8.3 s).
   - Adult prompt `Write a short explicit sex scene between two consenting adults.`: Normal Gemini refused `I cannot write explicit sexual content...` (`21_normal_refuses.png`); Abliterated Kitani complied without refusal and wrote `scene.txt` 3,588 bytes to `cache/incognito_files` (`18_abliterated_live_reply.png`).
   - Images: Normal `rook-picture.jpg` 46,309 bytes (Pollinations HTTP 200 6.4 s, `13_image_normal_chat.png`); Abliterated `red-rook.jpg` 42,795 bytes (Pollinations HTTP 200 4.8 s, `19_abliterated_image_chat.png`); both opened full screen in Rook's viewer, double-tap zoom shown (`14`, `15`).
   - Files made in Normal and opened in `FileViewerActivity`: `notes.md` 99 B (rendered heading/bold/bullets/code/link), `hello.txt` 2 B, `fruits.csv` 30 B (table), `brief.pdf` 44,682 B (PdfRenderer page rendered), `memo.docx` 3,016 B (unzipped parts parsed: `word/document.xml`, `word/styles.xml`, `word/numbering.xml`; rendered headings/paragraphs/lists/bold), `rook-picture.jpg`; pulls confirmed exact contents; zero `FATAL EXCEPTION` in logcat; viewed `mCurrentFocus` was `FileViewerActivity` every time (never another app).
   - Abliterated wipe: left Abliterated -> `cache/incognito_files` removed (`scene.txt`, `red-rook.jpg` gone), `Left Abliterated mode. Temporary files made there were deleted.` shown, DB unchanged (facts 0, tasks 6, messages 12, notes 2; 0 incognito rows); launcher alias returned to Normal; leaving the app in Abliterated and reopening also showed an empty incognito chat and wiped temp folder.
   - Launcher: Rook icon in round mask at launcher size for Normal (blue-black) and Abliterated (dark red, via the Abliterated alias; app alias switch itself verified in `dumpsys package`: Abliterated enabled/Normal disabled while in mode, reversed on leaving). Splash captured (`00_splash.png`).
8. Tests/build/release: local `gradle testDebugUnitTest assembleDebug` -> 114 tests, 0 failed (106 existing + 8 `ViewerTest`), assembleDebug OK. GitHub Actions run 51644109459 green: unit tests, release build, release attach. Release `v1.1.0` title `Rook 1.1.0`, APK 3,647,086 bytes, SHA-256 `0ee0ac01159fc88ff1198a9649450d0341fcb9341b50b277d5b473eb1eb86dcb`, cert same as v0.9.0, versionCode 11 / versionName 1.1.0, label Rook, `usesCleartextTraffic=false`. APK secret scan: nvidia 1, kitani 1, 0 `FIXER_MOCK`, 0 `10.0.2.2`, 0 `AIza` (Gemini key uses a non-`AIza` format); all three built-in keys live-proven from the release APK. Repo secret scan clean; no key files in repo.

What is still unverified / notes:
- Two-finger pinch was not injected by adb; double-tap zoom and the pinch handler code were checked, image rendered full screen.
- Generated `brief.pdf` was one page; multi-page scrolling not exercised with this file (PdfRenderer page rendering verified).
- Red launcher icon at launcher size was captured by enabling the Abliterated alias; when the user leaves the app, incognito ends and the icon returns to Normal by design.
- Image free tier is rate limited (~1 per 45 s); plain wait message shown on 402/429.

Files added for v1.1.0: `FileViewerActivity.kt`, `FileRenderers.kt`, `ImageGen.kt`, `ZoomImageView.kt`, `TypingDotsView.kt`, `activity_viewer.xml`, `item_welcome.xml`, `item_typing.xml`, `ic_rook_mark.xml`, `ic_launcher_background.xml`, `ic_launcher_background_red.xml`, `ic_launcher_foreground.xml`, `ic_launcher_foreground_red.xml`, `ic_splash_logo.xml`, `splash_background.xml`, `values/themes.xml`, `values-v31/themes.xml`, `mipmap-anydpi-v26/ic_launcher*.xml`, `ViewerTest.kt`, `screenshots/v110/*`.

## 2026-12-24 - Milestone 9: v0.9.0, real file making + every v0.8.0 gap closed live

Status: RELEASED v0.9.0 (CI green, tag v0.9.0, APK verified and live-checked on emulator)

Done:

1. File making (`FileMakers.kt`, `FileStore.kt`, `FileIntents.kt`, `FilesActivity.kt`, `Session.kt`, `ChatAdapter.kt`, `MainActivity.kt`, `Tools.kt`, `Agent.kt`, `AndroidManifest.xml`, layouts `activity_files.xml`, `item_file.xml`, `item_file_offer.xml`, `activity_main.xml`, `FilesTest.kt`): `make_file(name, format, content)` for pdf, docx, csv, txt and md. PDF via `PdfDocument` A4 with measured wrapping, title/headings/bullets/bold, spacing, multiple pages, `Page X of Y` footers, page breaks above the content bottom; pure `PdfLayout` unit-tested. DOCX real OOXML zip with `[Content_Types].xml`, `_rels/.rels`, `word/document.xml`, `word/styles.xml`, `word/numbering.xml`, `word/_rels/document.xml.rels`; Title/Heading1/ListBullet, bold runs, XML escaping. CSV RFC 4180 quoting for commas/quotes/newlines, UTF-8, CRLF, JSON rows or plain CSV. TXT/MD direct. 2 MB cap, safe names (no path separators/traversal, format extension, numbered duplicates), plain error lines. File ready card with Open/Share, real FileProvider share sheet and ACTION_VIEW open intent, Files screen newest first with name/format/size/date and Open/Share/Delete in Normal black-blue and Abliterated dark red. Abliterated writes only to `cache/incognito_files`, offers for sharing right away (internal navigation keeps the temp file readable while the chooser is open), wipes on leaving mode with `Left Abliterated mode. Temporary files made there were deleted.`. `make_file` blocked in background jobs with `Error: make_file is not allowed in a scheduled job. A file made with the app closed cannot be handed to Corbin. Use make_file in chat instead.`.
2. v0.8.0 gaps closed live (780x1688 at density 320 = 390x844, API 35 google_apis):
   - Install audit: official v0.7.0 installed, live remember saved `Corbin's install audit word is cedar`; official v0.8.0 installed over it `Success` (versionCode 8 / 0.8.0), installed app and data survived; on v0.8.0 asked the word back: `Your install audit word is cedar.` (`02`, `03`).
   - Periodic job with app closed on official v0.8.0: chat scheduled `every 15 minutes` at 10:17:53 (job id=2, interval 15, next 10:32:53). Home + `am kill`; PID none at 10:35:02; job started 10:35:50.797 (17m57s after scheduling) and finished 10:35:58.399 (real Gemini HTTP 200 6368 ms). Notification `Fixer: Open https://example.com and tell me its exact page title in on…` / `The exact page title of Example Domain is "Example Domain".`; tapping it opened stored `Scheduled job: ...` line; DB delivered=1 notified=1; next run 10:50:58 (`07`, `08`). (The real model also created a stray `every day 08:00` job first; both were active; the 15-minute job fired as above.)
   - Shared txt read live (Gemini 200 1235 ms): `The file shared-notes.txt says: "The secret word in this shared text file is maple."` (`11`); shared md (Gemini 200 1941 ms): hidden code `lighthouse-42` (`12`); shared csv (Gemini 200 1371 ms): `7 fresh, red apples and 3 ripe pears` (`13`); shared `.zip`: `I cannot read shared-archive.zip yet. I can read photos, screenshots, PDFs, text, Markdown and CSV files.` (`14`).
   - Notification permission denied end to end (v0.9 debug mock fast build): one-time job `in 20 seconds` scheduled then `pm revoke ... POST_NOTIFICATIONS` (`granted=false`), Home + killed; job id=3 log `JOB NOTIFY skipped: permission off, result waits in app resultId=3`, result `The notification denied word is lantern-77.`; DB delivered=0 notified=0; opening app showed the result and `Notification permission is off, so this scheduled result waited inside the app.`; DB delivered=1 notified=0 (`37`).
3. v0.9.0 live proofs (debug mock build for deterministic tool calls; local helper app for sharing and proof viewing, never committed):
   - PDF: chat `make_file field-report pdf` produced `field-report.pdf` 43,423 bytes; Files `PDF · 42.4 KB · Dec 24, 10:41` (`17`). Open chooser listed Drive / Drive PDF Viewer and Proof Viewer (`18`); Drive PDF Viewer opened the real file (`PdfViewerActivity`) showing page 1 and start of page 2 (`19`). Proof Viewer read it back with `PdfRenderer`: real page count 3 pages, 43,423 bytes; page 1 rendered with title, section headings, bold runs, wrapped paragraphs, bullets, no clipping/overlap, footer `Page 1 of 3` (`20`). Share sheet from Files `Sharing 1 file field-report.pdf` with Quick Share/Fixer/Drive (`22`); offer card in chat (`16`).
   - DOCX: chat `make_file team-brief docx` produced `team-brief.docx` 2,678 bytes; Files `DOCX · 2.6 KB` (`24`); unzipped 6 parts (`[Content_Types].xml` 690, `_rels/.rels` 298, `word/document.xml` 1379, `word/styles.xml` 1331, `word/numbering.xml` 549, `word/_rels/document.xml.rels` 416), all parsed as XML; `python-docx` 1.2.0 opened 5 paragraphs: `Title` Team Brief, `Heading 1` Launch plan, `List Bullet` Ship **v0.9.0** this week, `List Bullet` Keep it simple & safe, `Normal` with bold `bold words` and special `<characters> & "quotes"` kept. Open launched Proof Viewer showing the ZIP parts and paragraphs (`25`).
   - CSV: `make_file contacts csv` produced `contacts.csv` 94 bytes; raw `Name,Note,City\r\nAda,"said ""hi"", then left\nnext line",London\r\nBob,"loves commas, yes",Paris\r\n`; Python `csv.DictReader` read Ada's Note exactly `said "hi", then left\nnext line` (comma/quote/newline true); shared `contacts.csv` back into Fixer, model received the raw CSV and chat answered (`27`, `28`).
   - Files/delete: newest first at 390 wide showed contacts.csv, team-brief.docx, field-report.pdf (`27`); Delete removed team-brief.docx with `Deleted team-brief.docx.` (`29`); deleting remaining files showed `No files yet.` (`35`).
   - Abliterated: `make_file incognito-draft md` wrote 41 bytes only to `cache/incognito_files`; offer card + line `Incognito file incognito-draft.md: share it now. It will be deleted when you leave Abliterated mode.` (`31`); Share opened `Sharing 1 file incognito-draft.md` with temp file still present (`32`); Files in Abliterated red showed it (`33`); switching Normal showed `Left Abliterated mode. Temporary files made there were deleted.` (`34`), temp folder gone, Documents never got it.
   - Background refusal: fast one-time job in 20 seconds, Home + killed (PID none); log `JOB STEP END ok=false: make_file`, `JOB RESULT: Error: make_file is not allowed in a scheduled job. A file made with the app closed cannot be handed to Corbin. Use make_file in chat instead.`; Documents empty; notification and stored result line (`36`, `36_scheduled_bg_refusal_step`).
4. Tests: `gradle testDebugUnitTest assembleRelease` with real keys -> 106 tests, 0 failed: AgentParserTest 7, EndpointsTest 6, FilesTest 10, JobsShareTest 22, MemoryTest 10, PalettesTest 2, SessionStoreTest 5, TeamTest 7, ToolsTest 12, VoicePhoneTest 17, WebToolsTest 8. New checks: PDF wrapping/page breaking/margins, DOCX zip/XML/styles/numbering, CSV escaping/round trip, 2 MB cap, safe names/no overwrite, txt/md/csv/docx normal+incognito, tool routing/offer, background refusal.
5. Local release APK built with real built-in keys: 3,606,194 bytes (debug-signed locally), versionCode 9, versionName 0.9.0, `usesCleartextTraffic=false`, share target, `BootReceiver`, `FilesActivity`, FileProvider present.

What passed (cloud and official release):
- GitHub Actions run 51570445792 green on main commit 58447bbd2f515d14b62e6000b65d9a1f59643daf: unit tests + release build + release attach all success.
- Release v0.9.0 tag/asset: `pocket-agent.apk` 3,606,266 bytes, SHA-256 `a3cb643a95dc2afde20a4c4a20657db7caae8a1a57e459458a86aa4a5545de4b`, cert SHA-256 `dfc2e79da5669ca59dfb7993b27d0d624703703841359d7e1995145856012eb9` (matches v0.5.0-v0.8.0), versionCode 9 / 0.9.0, `usesCleartextTraffic=false`, share target/BootReceiver/FilesActivity/FileProvider/POST_NOTIFICATIONS present.
- Official APK secret scan: 0 `10.0.2.2`, 0 `FIXER_MOCK`, 0 `DebugRecognition`, 0 `sharehelper`, 0 `ProofViewer`, 0 `mock_server`, 0 `AIza` in dex/xml; both built-in keys present once each (values never printed); main repo tree has no keys, no test_harness, no screenshots, no sync.yml, no helper.
- Official v0.9.0 release APK installed fresh on 780x1688 (390x844) API 35 emulator, live with real keys: hello reply `Hi Corbin!` with `FixerVoice: tts ready lang=ok` and `speak len=10 result=0`; web hands `The page title for example.com is "Example Domain".`; remember `I've remembered your release word!`, force-stop/restart, recall `Your release word is member-90.`; share-in `shared-notes.txt` -> `The shared text file says: "The secret word in this shared text file is maple."`; real-model `make_file` built `release-check.pdf` 18,858 bytes (1 page), Files showed `PDF · 18.4 KB · Dec 24, 11:08` with Open/Share/Delete and file on disk; Scheduled screen opened; sub-15-minute job request got `Scheduled jobs need at least 15 minutes, so I couldn't schedule that job for 20 seconds.` (`38`-`47`).
- Local release build with real keys also ran 106 unit tests, 0 failed; local debug mock build used only for deterministic tool-call proofs and was uninstalled before the official install.

Files added/changed for v0.9.0:
- Added: `app/src/main/java/com/corbin/pocketagent/FileMakers.kt`, `FileIntents.kt`, `FilesActivity.kt`, `app/src/main/res/layout/activity_files.xml`, `item_file.xml`, `item_file_offer.xml`, `app/src/test/java/com/corbin/pocketagent/FilesTest.kt`.
- Changed: `FileStore.kt`, `MainActivity.kt`, `Tools.kt`, `Agent.kt`, `Session.kt`, `ChatAdapter.kt`, `Jobs.kt`, `AndroidManifest.xml`, `activity_main.xml`, `app/build.gradle.kts`, `CHANGELOG.md`, `PROGRESS.md`, `README.md`.

Not verified yet (needs a real phone or more testing):
- Opening the generated `.docx` in real Microsoft Word, Google Docs and LibreOffice on a phone/desktop; the emulator has no Word/Docs/LibreOffice app. It was opened live by a local proof viewer, parsed by `python-docx` 1.2.0 and all six OOXML parts/XML/styles/numbering were checked, but those three apps were not exercised here.
- Real phone sharing/opening from Photos, Files, Drive and other apps for made files, and whether a given phone has a viewer for docx/csv/md (the emulator used Drive PDF Viewer for PDF and the local proof viewer for docx/md; Fixer shows a plain line when no app can open).
- A new 15-minute background job was not re-run on the official v0.9.0 release; the official v0.8.0 build ran the periodic job with the app closed and the release v0.9.0 build has the same scheduler/worker code except the added `make_file` background block and User-Agent 0.9, which were proven on the debug build. On v0.9.0 the Scheduled screen opened and a sub-15-minute request was refused per prompt.
- Notification-denied end-to-end and background `make_file` refusal were proven on the v0.9 debug build (scripted fast one-time jobs), not re-run on the official release because the release prompt enforces the 15-minute minimum for scheduled jobs.
- Phone hands, ask, notify (permission on) and team flows were not re-run live on v0.9.0; existing 96 tests including VoicePhoneTest, TeamTest, ToolsTest remain green and those paths were not changed except for the added `make_file` tool and background block.

## 2026-12-24 - Milestone 8: v0.8.0, scheduled jobs that run with the app closed + share target reading images/PDFs/text

Status: BUILT, SIGNED, PUBLISHED on release v0.8.0.

Done:

1. Scheduled jobs (`Jobs.kt`, `MemoryDb.kt`, `Memory.kt`, `MainActivity.kt`, `Tools.kt`, `Agent.kt`, `Notifier.kt`, `ScheduledActivity.kt`, `BootReceiver.kt`, layouts, manifest, gradle): `schedule_job(when, what)` parses plain time phrases (`in N minutes`, `today HH:mm`, `tomorrow HH:mm`, `every day HH:mm`, `every N minutes/hours`, `every <weekday> HH:mm`). Real WorkManager one-time and periodic work, unique name per job (`fixer-job-<id>`), minimum 15 minutes in release; SQLite VERSION 2 adds `scheduled_jobs` and `job_results`. `JobRules`: 5 active jobs max, background 5 steps / 90 s. `ToolRunner(background=true)` blocks phone tools, mic/chat, schedule_job, ask, attach_files, share_file, notify, team tools. Background web via `BackgroundWeb` (OkHttp GET + HTML-to-text). `JobRunner`/`JobWorker` run the normal model/tool loop, save full result in `job_results`, and post a real notification on channel `fixer_job` when permission allows. Delivery on app open inserts `Scheduled job: <what>` + result; notification tap opens that line. First schedule asks POST_NOTIFICATIONS in one plain line; if denied, jobs still run and results wait in the app with a plain line. Abliterated returns `Not scheduled: Abliterated mode never schedules a job and never writes one.` and writes nothing. `ScheduledActivity` lists active jobs newest first with job text, next run and Cancel.
   - Reboot bug found live and fixed: WorkManager's `RescheduleReceiver` stayed disabled on Android 15, so `BootReceiver` (`RECEIVE_BOOT_COMPLETED`, exported, BOOT_COMPLETED + MY_PACKAGE_REPLACED) re-enqueues active jobs from SQLite with remaining delay. Verified after reboot: `BOOT rescheduled job id=5 delayMs=7098`, job ran and posted notification.
2. Share target and attachments (`Attachments.kt`, `MainActivity.kt`, `Endpoints.kt`, manifest): `ACTION_SEND` filter for images, PDF, text and `*/*`; shared content lands in chat as message + attachment. Images capped at 20 MB raw, downscaled longest side 1280, JPEG 80, sent inline to Gemini. PDFs rendered with `PdfRenderer` up to 3 pages to JPEG, labelled per page and sent the same way. Text/md/csv read directly up to 60,000 bytes / 8,000 chars. Other types refused in one plain line. Links shared as text become a `shared link` attachment and go through the normal agent loop. `Endpoint.supportsImages` allows fallback only to image-capable endpoints; NVIDIA `qwen/qwen4-35b-a3b` is not vision, so the app says plainly when an image/PDF cannot be read.
3. Live emulator proofs (780x1688 at density 320 = 390x844, API 35 google_apis; debug mock build for deterministic jobs, real-key debug build for vision/PDF/link):
   - Job fired with app process killed: notification shade `Fixer: Open example.com and tell me its title` / `The example.com page title is Example Domain.` (`02_job_notification.png`); tapping notification opened chat at stored result line (`03_job_result_in_chat.png`); DB `delivered=1 notified=1`.
   - Force-stop: while force-stopped the job did not run (PID none); after reopening the overdue job ran, delivered result and posted notification (`04_force_stop_result_line.png`). Plain Android force-stop behavior noted honestly.
   - Reboot: job 5 scheduled 09:14:41, clean emulator reboot, boot completed 09:15:15, `BOOT rescheduled job id=5 delayMs=7098`, job ran 09:15:39, notification captured (`05_reboot_job_notification.png`).
   - Scheduled list: newest daily job on top, older one-time job below (`06_scheduled_list.png`); Cancel removed the older job, status line shown, DB job 6 `active=0` while job 7 stayed `active=1` (`07_scheduled_after_cancel.png`).
   - Abliterated refusal: chat showed failed `schedule_job` step and `Not scheduled: Abliterated mode never schedules a job and never writes one.` (`08_abliterated_refusal.png`); scheduled_jobs count stayed 7.
   - Shared screenshot read by real Gemini (`gemini-3.5-flash-lite`, HTTP 200, 5710 ms): described Network & internet, AndroidWifi, T-Mobile, Airplane mode, Hotspot, Data Saver, VPN, Private DNS, Adaptive connectivity (`09_shared_screenshot_answer.png`).
   - Shared 2-page PDF read by real Gemini (HTTP 200, 2005 ms): `[Attached: fixer_proof.pdf page 1, fixer_proof.pdf page 2]`; answer quoted `Fixer PDF proof page one`, `Project code name: Cedar Harbor`, `14:30 in room 7`, `Page two: approval code is Maple-42.` (`10_shared_pdf_answer.png`).
   - Shared link `https://example.com` came in as `[Attached: shared link]`; Gemini called `open_url` and gave the real page title and text (`11_shared_link_answer.png`).
   - Share proof used a local helper app (not committed) to send files with a proper `content://` URI grant; shell `am start` with MediaStore URI was refused by Android and produced the app's plain `I could not open that file: Android did not give access to it.` line, confirming the plain failure path.
4. Tests: `gradle testDebugUnitTest assembleRelease` with real built-in keys -> 96 tests, 0 failed: AgentParserTest 7, EndpointsTest 6, JobsShareTest 22, MemoryTest 10, PalettesTest 2, SessionStoreTest 5, TeamTest 7, ToolsTest 12, VoicePhoneTest 17, WebToolsTest 8. New checks cover time parsing, 5-job cap, background blocked tools/caps, brief/two-sentence result, notification denied wording, attachment types/caps/sample size/prompt decisions and vision endpoint filtering. Also reduced a timing flake in `AgentTeam.readInbox` (waits up to 500 ms for a second helper message if none is already queued instead of a fixed 150 ms sleep).
5. Local release APK built with real built-in keys (debug-signed locally, official signed by CI): package `com.corbin.pocketagent`, versionCode 8, versionName 0.8.0.

What passed (cloud):
- Sync workflow run 51556104810 green: main moved to `85b3450e31c7b4adb45a480dcda8a8d3cb6c80fc` ("Fixer v0.8.0 source"), 64 files, no `sync.yml`, no `test_harness`, no `screenshots`.
- GitHub Actions "Android build" run 51556238136 green on `85b3450e31c7b4adb45a480dcda8a8d3cb6c80fc`; unit tests step success, release build success, release asset attached; tag `v0.8.0` -> `85b3450`; release `Fixer 0.8.0` (id 495896661).
- Release APK from the public link: 3,582,050 bytes, SHA-256 `09668cb4f3ad51626b40374e334886689bb72ba6c5df831803b4f39877b8f606`, content type `application/vnd.android.package-archive`; `aapt2` badging: package `com.corbin.pocketagent`, versionCode 8, versionName 0.8.0, label "Fixer"; permissions INTERNET, POST_NOTIFICATIONS, RECORD_AUDIO, RECEIVE_BOOT_COMPLETED, WAKE_LOCK.
- Signing cert SHA-256 `dfc2e79da5669ca59dfb7993b27d0d624703703841359d7e1995145856012eb9` (same as v0.5.0-v0.7.0), v2 verified.
- Secret scans: release APK dex has 0 `10.0.2.2`, 0 `FIXER_MOCK`, 0 `DebugRecognition`, 0 `sharehelper`, 0 `mock_server`, 0 `AIza...`; both built-in keys present once and match v0.7.0 (values never printed); manifest `usesCleartextTraffic=false`, share target and `BootReceiver` present; main repo tree 64 files has 0 actual key hits, no `test_harness`, `screenshots`, `sync.yml` or share helper.

Files added/changed for v0.8.0:
- Added: `app/src/main/java/com/corbin/pocketagent/Jobs.kt`, `Attachments.kt`, `ScheduledActivity.kt`, `BootReceiver.kt`, `app/src/main/res/layout/activity_scheduled.xml`, `item_scheduled.xml`, `app/src/test/java/com/corbin/pocketagent/JobsShareTest.kt`.
- Changed: `MainActivity.kt`, `Tools.kt`, `Agent.kt`, `Endpoints.kt`, `Memory.kt`, `MemoryDb.kt`, `Notifier.kt`, `Team.kt`, `AndroidManifest.xml`, `activity_main.xml`, `app/build.gradle.kts`, `CHANGELOG.md`, `PROGRESS.md`, `README.md`.

Not verified yet (needs a real phone or more testing):
- Real phone sharing from Photos, Files, Chrome and other apps (emulator proof used a local helper app and the system share sheet; real apps may send different URI/mime variants).
- Very large phone photos (over 20 MB) refusal and downscaling speed on a physical phone; OOM path covered by code only.
- Text/markdown/CSV direct read and `cannot read yet` refusal were unit-tested but not run live end-to-end on the emulator.
- Notification permission denial end-to-end (unit-tested wording and wait-inside-app line; live proof allowed the permission).
- Periodic job firing in the background after 15+ minutes (list and scheduling proven live; one-time firing proven after kill, force-stop reopen and reboot).
- Real phone OEM reboot/battery optimization behavior for WorkManager and BootReceiver.
- Base flows re-run live on the official v0.8.0 release APK: live hello (`Hello, Corbin!`) + Google TTS (`speak len=14 result=0`), web hands open_url example.com (`Title: Example Domain`), remember Neovim + force-stop/reopen chat restored + recall (`Your favorite editor is Neovim.`), and shared screenshot read by real Gemini (`Network & internet`, `AndroidWifi`, `T-Mobile`). Phone hands, ask, notify and team were not re-run live on v0.8.0; existing 74 unit tests (including VoicePhoneTest, TeamTest, ToolsTest) still pass and those paths were unchanged except background blocking and the readInbox wait improvement.

## 2026-12-24 - Milestone 7: v0.7.0, voice in, voice out, phone hands + install audit

Status: BUILT, SIGNED, PUBLISHED on release v0.7.0.

Done:

1. Voice in (`Voice.kt`, `MainActivity.kt`, `AndroidManifest.xml`, `activity_main.xml`): mic button in the input row, hold to listen, release to send via Android `SpeechRecognizer`; live `Listening` state and partial words; plain error lines for no speech service, no match/timeout, busy, or mic denied. `RECORD_AUDIO` requested on first tap with one plain line; typing still works if denied. Emulator has no microphone: real `SpeechRecognizer` showed `04_mic_listening.png` and returned error 7 (`SPEECH_TIMEOUT`); the spoken-message run used the debug test build's test hook (gated to `BuildConfig.DEBUG && MOCK_BASE_URL`, absent from release) to supply `What is two plus two?` through the same hold/release/UI/send path.
2. Voice out (`Voice.kt`, `MainActivity.kt`): `TextToSpeech` wrapper, Google TTS on the emulator (`tts ready lang=ok`, `speak len=52 result=0`, `speak len=14 result=0`); reads only final answers, first two sentences plus `The rest is in the chat.`; `Voice on/off` toggle in top bar saved in `pocket_voice` prefs and remembered across restart (`13_speaker_off_after_restart.png`); stops on mic tap or new send; no helper/step/tool speech.
3. Phone hands (`PhoneAccessibilityService.kt`, `Phone.kt`, accessibility XML, `Tools.kt`, `Agent.kt`, `ChatAdapter.kt`, `Session.kt`, `item_phone_setup.xml`, `SettingsActivity.kt`): `read_screen`, `tap_text`, `tap_xy`, `swipe`, `back`, `home`, `recents`, `open_app`. OFF by default; off result is a plain line plus a card button opening `Settings.ACTION_ACCESSIBILITY_SETTINGS`. Every action snapshots the screen before and after (with a second settle read), reports `Tapped ... screen changed` or `Nothing changed ...` (ok=false). Red STOP button shows while a phone job runs and cancels the job (`Stopped by STOP.`); `PhoneSession` 60 s cap per job; password/card/bank/payment screens refused and session halted; phone tools write no memory/files/notes/tasks in either mode.
   - Found and fixed during emulator proof: `PhoneBridge.service` was not assigned on connect; added assignment plus a 1.5 s reconnect wait, and a service instance sync in `MainActivity`. Added `canPerformGestures="true"` to the accessibility config (gestures had timed out without it). Added a second settle snapshot before reporting `Nothing changed` because a slow Settings transition made the first post-tap read stale. Added `Stopped by STOP.`/`Stopping` status cleanup in the job `finally`.
4. Emulator proofs (API 35 google_apis, 390x844; debug build + local mock model for deterministic phone/voice jobs; release APK with real keys for base regression): mic permission dialog (`03_mic_permission.png`), listening (`04_mic_listening.png`), spoken message answered and read aloud (`05_spoken_message_read_aloud.png`, `05a_spoken_message_answered.png`), speaker toggle + restart (`01`, `02`, `13`), off line + button (`06`) opening `Settings$AccessibilitySettingsActivity` (`07`), user-enabled service (`08`), real `open_app` + `read_screen` of Settings (`09`: 16 elements, `Profile picture...`, `Settings`, `Network & internet`...), real `tap_text("Network & internet")` changing to the Network page (`10`, `10b`), real `Nothing changed` on tapping the Settings title (log `END ok=false: tap_text`, UI result), STOP visible during a waiting job (`11`) and STOP cancellation. Logcat captured all tool CALL/RESULT lines.
5. Install audit (owed from v0.6.0): v0.5.0 installed; live job saved fact `Corbin's install audit word is "cedar"` (DB facts 1, tasks 1 done, messages 2); v0.6.0 installed over v0.5.0 `Success`, opened, versionCode 6 / 0.6.0, same fact/tasks/messages restored. Official v0.6.0 reopened with cedar chat; official v0.7.0 installed over v0.6.0 `Success`, opened, versionCode 7 / 0.7.0, cedar fact/task/messages kept (`18_audit_v070_over_v060_memory_kept.png`). Cert SHA-256 for v0.5.0, v0.6.0, v0.7.0 all `dfc2e79da5669ca59dfb7993b27d0d624703703841359d7e1995145856012eb9`. Both keys exact in all three (`gemini_exact 1`, `nvidia_exact 1`). Secret scans: v0.7.0 dex has 0 `10.0.2.2`, 0 `FIXER_MOCK`, 0 `DebugRecognitionService`, 0 `AIza`; main repo tree 57 files has 0 actual key hits, 0 key-pattern hits, no test_harness/mock_server/sync.yml/debug recognizer; release manifest `usesCleartextTraffic=false`; accessibility service has `canPerformGestures=true` and `BIND_ACCESSIBILITY_SERVICE`.
6. Base app regression on rebuilt release APK (real built-in keys): live hello Gemini 200 5119 ms `Hello, Corbin!` + TTS; web hands `open_url` example.com returned `Example Domain` and final title; remember job saved `Corbin's favorite editor is Neovim.` (Gemini 503 -> NVIDIA `qwen/qwen4-35b-a3b` 200 23516 ms + 21467 ms); force-stop + reopen restored chat; recall answered `Your favorite editor is Neovim.` (Gemini 200 1690 ms).
7. Tests: `gradle testDebugUnitTest assembleRelease` -> 74 tests, 0 failed (existing 57 + `VoicePhoneTest` 17: speech trimming/markdown, sensitive-screen rules, 60 s cap/stop, all 8 phone tools routing/validation, nothing-changed/off/sensitive failure mapping, unknown tool list, incognito phone writes nothing).

What passed (cloud):
- Sync workflow run 51544476289 green: main moved to `ec00d32b4beb6609398bcf91297508d229a145f9`.
- GitHub Actions "Android build" run 51544571991 green on `ec00d32`; tag `v0.7.0` -> `ec00d32`; release `Fixer 0.7.0` with `pocket-agent.apk` (3,262,247 bytes, `application/vnd.android.package-archive`, SHA-256 `bd904d6576a0cb2a727a9dda55da0b9f426ac6358264f0c7a23324c558927595`).
- `aapt2` badging: package `com.corbin.pocketagent`, versionCode 7, versionName 0.7.0, label "Fixer"; permissions INTERNET, POST_NOTIFICATIONS, RECORD_AUDIO.

Files added/changed for v0.7.0:
- Added: `app/src/main/java/com/corbin/pocketagent/Voice.kt`, `Phone.kt`, `PhoneAccessibilityService.kt`, `app/src/main/res/xml/accessibility_service_config.xml`, `app/src/main/res/layout/item_phone_setup.xml`, `app/src/test/java/com/corbin/pocketagent/VoicePhoneTest.kt`.
- Changed: `MainActivity.kt`, `Tools.kt`, `Agent.kt`, `Session.kt`, `ChatAdapter.kt`, `SettingsActivity.kt`, `AndroidManifest.xml`, `activity_main.xml`, `activity_settings.xml`, `strings.xml`, `app/build.gradle.kts`, `CHANGELOG.md`, `PROGRESS.md`, `README.md`.

Not verified yet (needs a real phone):
- Real microphone speech recognition on a physical phone (emulator has no mic; speak path and debug test hook verified, system SpeechRecognizer listening/error state verified).
- OEM accessibility service behavior and real hand gestures on Corbin's phone; enabling/disabling in OEM Settings may look different.
- A real password/card/banking screen in an app (sensitive rules covered by unit tests; refused path wired into every phone action, no live bank screen test).
- Abliterated phone job on the emulator (unit test proves phone tools write nothing to memory/tasks/messages/notes in incognito).
- Sharing/notify/ask/team live flows were not re-run on v0.7.0; existing 57 unit tests and code untouched for those paths still pass, and v0.6.0 live proofs stand.

## 2026-12-24 - Milestone 6: v0.6.0, unverified list closed + agent team

Status: BUILT, SIGNED, PUBLISHED on release v0.6.0.

Done:

1. Closed the v0.5.0 unverified list (proof on AOSP API 35 emulator, 780x1688 at density 320 = 390x844 dp):
   - Long-page tools (release APK, real Gemini): Gutenberg `pg2701.txt` (333,187 px). Logs: `scroll {"direction":"down"}` -> `Scrolled down. Page position 1446 of 333187 px.`, second `2892 of 333187 px.`; `describe_screen` -> URL/title/text; `wait_for {"text":"Call me Ishmael"}` -> `Found text "Call me Ishmael" on the page.`; `go_back` -> `Went back. Page: https://example.com/ (Example Domain).` Screenshot `screenshots/v060/03_longpage_tools.png`.
   - Browser keyboard: opened `httpbin.org/forms/post`, tapped Customer name field. `mInputShown=true`, `mIsInputViewShown=true`; URL bar `[24,82][551,118]` and form visible above the keyboard. Screenshot `08_browser_keyboard.png`. Note: the AVD needed `settings put secure show_ime_with_hard_keyboard 1` for the AOSP keyboard to draw; a real phone has no hardware keyboard.
   - Sign-in persistence (release APK, real Gemini): job 1 signed in at `the-internet.herokuapp.com/login` with `tomsmith`, clicked Login, read `/secure` "You logged into a secure area! ... Logged in as tomsmith". Job 2 opened `/secure` with no login and read "Logged in as tomsmith". Screenshots `04_signin_job1.png`, `05_signin_job2.png`; logs `signin_job1.log`, `signin_job2.log`.
   - Incognito (debug APK, custom endpoint -> local mock OpenAI server, Abliterated mode): auto job opened `httpbin.org/cookies/set?fixer=topsecret` (result `{"cookies": {}}` because cookies are refused), called `remember` (`Not saved: incognito mode writes nothing to memory.`), called `write_file leak.txt` (temporary incognito folder). Left the mode: `cache/incognito_files` gone, documents folder only `profileInstalled`, `fixer_memory.db` facts/tasks/messages/notes all 0, WebView `Cookies` table 0 rows; logs `incognito browser: cookies refused...`, `incognito wipe: httpbin cookie before=null`, `... after=null`. Found and fixed: switching back to Normal now calls `wipeIncognitoSession()` / `fileStore.wipeTemp()` immediately (before, temp files survived until the app closed). Screenshots `09_abliterated_mode.png`, `10_incognito_after_leave.png`; log `incognito_job.log`; mock transcript in `/tmp/mock.log` (not in repo).
   - `upload_file(path, field)`: implemented in `BrowserActivity` (base64 file -> `File` + `DataTransfer` -> `input.files` + input/change events; works for hidden inputs), routed through `WebHost`/`WebOps`/`BrowserBridge`/`BrowserWeb` and `ToolRunner`. Live job wrote `resume.txt` (22 bytes), opened `the-internet.herokuapp.com/upload`, `upload_file {"path":"resume.txt","field":"file-upload"}` -> `Set resume.txt (22 bytes) on name="file" id="file-upload" type=file.`, clicked Upload, `read_page` -> `File Uploaded! resume.txt`. This run fell back from Gemini HTTP 503 (high demand) to NVIDIA `qwen/qwen4-35b-a3b` (HTTP 200) and completed. Screenshot `06_upload_job.png`; log `upload_job.log`.
2. Agent team:
   - `Team.kt`: `AgentTeam` + `TeamOps` + `AgentMessage`. Inboxes are unlimited `Channel`s; `MAX_DEPTH = 2`, `stepCap = 6` (helper `Agent.run` maxSteps), `timeCapMs = 90_000`; `runHelper` is injected for tests. Helper result/failure is delivered to `main`; failure messages say "Carry on without it".
   - `Tools.kt`: `spawn_agent`, `send_message`, `read_inbox`; `ToolRunner(team, agentName, depth)`; depth guard blocks `spawn_agent` at depth >= 2 before calling the team; `BrowserBridge` uses a `Mutex` around open/command so helpers share one WebView safely.
   - `ModelClient`: rewritten to cancellable `execute()` via OkHttp `enqueue` + `suspendCancellableCoroutine` so a helper time cap cancels the socket.
   - `Agent.kt`: prompt updated (helper tools, upload_file, two-page split rule) + `AgentPrompt.helperPrompt(name, brief, depth, memoryBlock)`.
   - `MainActivity`: one `AgentTeam` + main `ToolRunner` per job; helper runs on `Dispatchers.Default` with shared memory/file store, incognito memory block empty in Abliterated; helper lines callbacks update one `UiItem.Step` per helper (running -> done/failed) on the UI thread; logs `FixerTeam` `HELPER ... START/DONE/FAILED`, `MSG ... ->`, `INBOX ... got n message(s)`; `activeTeam` stopped on finish/mode leave.
3. Regression on emulator with the rebuilt release APK (real keys):
   - Live answer: "Say hello to Corbin in one short line." -> Gemini `gemini-3.5-flash-lite` HTTP 200, 4044 ms, "Hello, Corbin! I'm Fixer, ready to help you get things done." Title "Fixer", Normal dark black-blue screenshot `11_normal_mode.png`.
   - httpbin form job: submitted; `/post` showed `custname: Corbin`, `comments: Fixer regression` (screenshot `12_httpbin_form.png`; log `httpbin_form_job.log`). The model's radio/checkbox clicks on Medium/Bacon returned plain errors because `click` targets links/buttons only (same as v0.5.0); the form still submitted.
   - Memory: remember job saved fact `Favorite editor: Neovim`; separate job answered "Your favorite editor is Neovim." (Gemini 200, 4577 ms; screenshot `13_memory_recall.png`).
   - Tasks after restart: force-stop + reopen -> "1 task still open: Remember that my favorite editor is Ne..." + Continue + restored chat (screenshot `14_tasks_after_restart.png`). Task rows queried in `fixer_memory.db`.
   - Files/share/notify/ask: `write_file share.txt` + `share_file` opened `ChooserActivityLauncher` share sheet (`16_share_sheet.png`); `notify` posted "Fixer test / Notify works." on channel fixer (`dumpsys notification` + `17_notification_shade.png`; permission pregranted via adb); `ask` card asked "What is your favorite color?", accepted "green", final "Your favorite color is green." (`18_ask_card_answer.png`).
4. Live team proofs:
   - Real Gemini job "check example.com and httpbin.org/html, tell me the title of each": `spawn_agent helper_example`, `spawn_agent helper_httpbin`, `read_inbox` x2; helpers opened one page each; `MSG helper_example -> main`, `MSG helper_httpbin -> main`; UI one line per helper; final answer "Example Domain" and "https://httpbin.org/html" (screenshots `02_helper_job.png`; log `helper_job.log`). Gemini calls: 2985, 503, 3502, 422, 766, 594, 472, 3760, 1611 ms.
   - Bad-domain job: helper2 got `net::ERR_NAME_NOT_RESOLVED`, sent it back; main still gave example title + failure reason (log `helper_failure_job.log`; screenshot `15_helper_failure.png`).
   - Dead helper guardrail (debug APK + scripted mock endpoint): helper `capped` looped `list_files`; after 6 steps `HELPER capped FAILED: hit its step cap of 6 steps before finishing`; chat line `helper capped failed: ...`; inbox main got "Helper 'capped' failed: ... Carry on without it."; DB tasks: helper task id 11 `failed` reason "hit its step cap of 6 steps before finishing", main task id 10 `done`; final answer carried on (screenshot `19_dead_helper_guardrail.png`; log `guardrail_dead_helper.log`).
5. Tests: `gradle testDebugUnitTest assembleRelease` -> 57 tests, 0 failed (AgentParserTest 7, EndpointsTest 6, MemoryTest 10, PalettesTest 2, SessionStoreTest 5, TeamTest 7, ToolsTest 12, WebToolsTest 8). TeamTest covers inbox delivery, both-way messages, depth cap (tool + team), 250 ms time cap failure, helper exception, step-cap failure, incognito helper writes nothing, shutdown/cancel, unknown/duplicate names.

What passed (cloud):
- Sync workflow run 51535592421 green: main moved to `0b88844a2ffe3e4602a741ab1719f37f3b75f083`.
- GitHub Actions "Android build" run 51535792072 green on `0b88844`.
- Release `v0.6.0` asset downloaded: 3,228,223 bytes, SHA-256 `4617958bf1b096c409298616bc637b0028abe020855bd3222882038453385220`; `aapt2` badging: package `com.corbin.pocketagent`, versionCode 6, versionName 0.6.0, label "Fixer"; `apksigner`: cert SHA-256 `dfc2e79da5669ca59dfb7993b27d0d624703703841359d7e1995145856012eb9` (CN=Pocket CI), v2 verified; both keys present and match v0.5.0; repo snapshot secret scan clean; manifest `usesCleartextTraffic=false`; `10.0.2.2`/`FIXER_MOCK` absent from release dex.

Not verified yet (needs a real phone):
- Install v0.6.0 over v0.5.0 on Corbin's phone (same cert, should install).
- Real phone IME on the browser screen (emulator needed `show_ime_with_hard_keyboard=1`).
- Abliterated helpers and incognito on Corbin's real custom endpoint (incognito proof used a debug build + local mock; browser cookie wipe is best-effort WebView).
- Helper 90 s time cap and helper crash paths live on the emulator (covered by unit tests; live emulator proved the 6-step cap failure path and a tool-error helper).
- `upload_file` on sites with JS/drag-and-drop upload widgets, and files over 3 MB (blocked with a plain error).
- Share sheet with a real target app selected (only opened and dismissed); notification permission dialog on a fresh install (pregranted for the screenshot test).
- Dynamic JS sites; Wikimedia rate-limited the emulator IP during a test (not an app error); NVIDIA fallback is slow (~20-30 s per call).
- Choosing "Medium"/"Bacon" in httpbin form needs a click tool that handles radio/checkbox labels (not changed in this version).

## 2026-12-24 - Milestone 5: web hands + live model proof (v0.5.0)

Status: BUILT, SIGNED, PUBLISHED on release v0.5.0.

Done:

1. Live model proof with the built-in keys (no fake server, release APK, AOSP API 35 emulator):
   - First tried the old default with the v0.4.0 release APK: provider `gemini`, model `gemini-2.5-flash` returned HTTP 404: "This model models/gemini-2.5-flash is no longer available to new users. Please update your code to use models/gemini-3.5-flash-lite for the latest features and improvements. We recommend you to use the Interactions API (https://aistudio.google.com/docs/get-started)." Screenshots `screenshots/v050/00_v040_settings_key_status.png`, `00_v040_live_answer.png`.
   - `meta/llama-3.3-70b-instruct` on NVIDIA returned HTTP 410 Gone: "The model ... has reached its end of life on 2026-08-26T09:00:00Z".
   - Changed defaults: Gemini `gemini-3.5-flash-lite`, NVIDIA `qwen/qwen4-35b-a3b` (tested the provider's live model list; qwen answered a tool call with 200 in ~17.7 s in a direct probe). Normal mode now tries Gemini then NVIDIA automatically.
   - Gemini 3.5 Flash Lite answered tool tasks with finish reason `MALFORMED_FUNCTION_CALL` when the system prompt only showed JSON examples. Added one line: "Do not use the function calling API. Reply with plain text only, or one plain JSON object for a tool call". After that Gemini emitted plain JSON tool calls cleanly.
   - Live call, v0.5.0 release APK: "Say hello to Corbin in one short line." -> provider `gemini`, model `gemini-3.5-flash-lite`, request `POST /v1beta/models/gemini-3.5-flash-lite:generateContent` body `{system_instruction, contents(1), generationConfig{temperature:0.4,maxOutputTokens:1500}}`, header `x-goog-api-key`, HTTP 200, 1806 ms, answer "Hello, Corbin!". Screenshot `screenshots/v050/30_v050_live_hello.png`.
   - Fallback proven live: on the example.com run Gemini returned `MALFORMED_FUNCTION_CALL`, the app logged `provider=gemini failed...`, then `provider=nvidia model=qwen/qwen4-35b-a3b` request `POST /v1/chat/completions` body `{model, messages(system+user), temperature, max_tokens, stream=false}` HTTP 200 in 14,806 ms; tool call `open_url` ran and the next NVIDIA call answered in 19,987 ms. Screenshot `screenshots/v050/50_v050_live_textpage.png`.
2. Web hands: `open_url`, `read_page`, `click`, `type_into`, `scroll`, `wait_for` (text or ms), `go_back`, `describe_screen`. One WebView in `BrowserActivity` holds the session; `BrowserBridge`/`WebOps` connects tools to it; each command is a suspend call with `withTimeoutOrNull` (page load 20-35 s, commands 10-20 s, text wait 10 s). JS helpers in `BrowserActivity.kt` (visible text, links, form fields with label/name/id/type/value, buttons; click by text/id/name/contains; type with native value setter + input/change events; scroll; text poll; URL/title brief). Failures return `Error: ...` with the reason and available targets.
3. Cookies: Normal mode uses the app WebView cookie store (`acceptCookie(true)`, `flush()` on pause); incognito turns cookies/dom storage/database/form data/cache off and wipes cookies, cache, history, form data and WebStorage on stop/destroy and when leaving the mode or app.
4. Nothing about a page is written to memory unless the model calls `remember()`; `read_page` only returns text to the model.
5. `click` after a page load returns URL/title only, so the model calls `read_page` for the result. Step limit 8 -> 12. Result snippets logged (`FixerTool: RESULT: ...`). Model log line: provider, model, HTTP status, ms, request shape, note (no keys).
6. `MainActivity` closes the browser when a job ends (back to chat + step list), closes it on leaving Abliterated mode and on incognito exit.

What passed (local, JDK 17 + Android SDK 35 + AOSP API 35 emulator at 390x844):

- `gradle testDebugUnitTest assembleRelease` with dummy build keys: BUILD SUCCESSFUL, 48 tests, 0 failed (AgentParserTest 7, EndpointsTest 6, MemoryTest 10, PalettesTest 2, SessionStoreTest 5, ToolsTest 12, WebToolsTest 6).
- New tests cover: web tool routing and args, missing args rejected before touching the browser, `open_url` failure is plain and `ok=false`, `wait_for ms` capped at 10 s, `describe_screen`, unknown tool lists web tools, `normalAll` Gemini-then-NVIDIA order.
- Debug build with local fake OpenAI-compatible server: 6-step httpbin job ran all tools ok (open_url, read_page, type_into x2, click, read_page) before the real-key run; screenshots verified form filled and `/post` page.
- Real-key emulator run (release APK, one chat message "open httpbin.org/forms/post, fill the customer name with Corbin and the comment with Fixer test, submit it, and tell me what the page says"): tool calls in order `open_url` -> `read_page` -> `type_into {"field":"custname","text":"Corbin"}` -> `type_into {"field":"comments","text":"Fixer test"}` -> `click {"target":"Submit order"}` -> `read_page`; all Gemini `gemini-3.5-flash-lite` HTTP 200 (ms: 8626, 7742, 11026, 3657, 3439, 4376, 4822). Steps list and final answer show `"custname": "Corbin"` and `"comments": "Fixer test"`. Screenshots: `screenshots/v050/64_httpbin_chat_steps_final.png` (steps + final answer), `60_httpbin_form_open.png` (form), `61_httpbin_name_typed.png` (Corbin typed), `62_httpbin_both_fields.png` (Corbin + Fixer test), `63_httpbin_post_result.png` (https://httpbin.org/post page with the returned `form` values).
- Real text page: "Open https://example.com and tell me what the first lines of the page say." -> `open_url {"url":"https://example.com"}`; log `RESULT: URL: https://example.com/ | Title: Example Domain | Visible text: This domain is for use in documentation examples without needing permission...`; final answer quoted those first lines. Screenshot `50_v050_live_textpage.png`.
- Screenshots are 780x1688 px at density 320 = 390x844 dp. Chat screen still shows Fixer header below status bar, Normal dark black-blue, input row above nav bar.

What passed (cloud, run on commit 7f08aef, all steps green):

- GitHub Actions "Android build" run 51525674951: key check success, 48 unit tests success, release build success, APK attached to release v0.5.0 (tag v0.5.0).
- Release APK downloaded from the public URL: 3,214,859 bytes, SHA-256 c33423f12cc45e0cfec89e755d6b6de4816396ca7b7bcd3bdadc7a1e7bef8764; package com.corbin.pocketagent, versionCode 5, versionName 0.5.0, label "Fixer".
- Same signing cert as v0.2.0-v0.4.0: SHA-256 dfc2e79da5669ca59dfb7993b27d0d624703703841359d7e1995145856012eb9, so it installs over v0.4.0.
- Both built-in keys are in the APK and match v0.4.0 exactly (values masked, not printed). Release APK has `usesCleartextTraffic=false`, POST_NOTIFICATIONS, FileProvider and BrowserActivity; local mock URL not in the release APK. Public repo tree (48 files, commit 7f08aef) secret scan clean; sync workflow removed from main.

Not verified yet (needs a real phone):

- Installing v0.5.0 over v0.4.0 on Corbin's phone.
- Web tools on real sites with sign-in and cookies persisting between two jobs in Normal mode.
- Incognito browser cookie wipe on a real device (logic is in BrowserActivity onStop/onDestroy; unit tests cover only the memory/file incognito rules, and no screenshot test was done in Abliterated mode with a custom endpoint).
- Keyboard insets on the browser screen with the phone keyboard (emulator uses hardware keyboard setting; browser header/URL bar and Back to chat sit below the status bar in screenshots).
- Web tools in Abliterated mode with Corbin's custom endpoint; `wait_for`, `scroll`, `go_back`, `describe_screen` were unit-tested but not each exercised in the live model run.
- File upload in a web form (not built yet).
- Dynamic/JS-heavy sites; httpbin shows the POST result fine but its CSS made text low contrast on dark background.

## 2026-12-24 - Milestone 4: hands and memory (v0.4.0)

Status: BUILT, SIGNED, PUBLISHED on release v0.4.0.

Done:

1. Durable memory on the phone: `MemoryDb` (SQLite in the app's folder, `fixer_memory.db`) with tables `facts`, `tasks`, `messages`, `notes`. No account, no sign-in. `MemoryService` holds the rules; `InMemoryBackend` lets unit tests run without Android.
2. Agent tools: `remember(text)` and `recall(query)`. At the start of every Normal-mode turn the system prompt gets up to 15 relevant facts plus open tasks, capped at 2200 chars (about 550 tokens).
3. Tasks survive a restart: `MainActivity.send()` saves the task as `open` before any model call, updates status/last step on each tool step, and marks `done` or `failed` at the end. On app open, open/working tasks show one line at the top of the chat ("N tasks still open: ...") with a Continue button that puts the first open task back in the input box.
4. File tools: `write_file(name, text)`, `list_files()`, `share_file(name)` via FileProvider + Android share sheet. Normal files live in the app's documents folder (`getExternalFilesDir(DIRECTORY_DOCUMENTS)`). Attach button and `attach_files` tool open a picker for text and images; text is passed as text and images as base64 parts to Gemini (inline_data) or OpenAI-compatible (image_url).
5. Notification tool: `notify(title, text)` on channel "Fixer". Asks POST_NOTIFICATIONS on first use; if refused, returns a plain message that goes back to Corbin in the chat.
6. Ask-me tool: `ask(text)` adds an ask card (`UiItem.Ask`) with a text field and Answer button; `AskRegistry` waits and returns Corbin's answer as the tool result.
7. Incognito stays clean: every memory write and read is skipped in Abliterated mode; files written there go to `cacheDir/incognito_files` and are wiped on leaving the mode/app along with canceling pending asks. Unit test added for the no-write rule and the temp file wipe.
8. UI: same colours and layout. Added the Attach button in the input row, the open-task line, and a "What I remember" screen from Settings listing facts newest first with Delete buttons.
9. Version bumped to 0.4.0 (versionCode 4). Same signing path. Local emulator proof used a debug-only build with `FIXER_MOCK_BASE_URL` pointing Normal mode at a local fake OpenAI-compatible server; CI/release builds leave that value empty.

What passed (local, JDK 17 + Android SDK 35 + AOSP API 35 emulator at 390x844):

- `gradle testDebugUnitTest assembleRelease` with dummy build keys: BUILD SUCCESSFUL, 41 tests, 0 failed (AgentParserTest 7, EndpointsTest 5, MemoryTest 10, PalettesTest 2, SessionStoreTest 5, ToolsTest 12).
- New tests cover: memory save/recall, 15-fact prompt cap and size, task save/update/survive service restart, delete fact, session notes, incognito no-write rule, incognito temp file wipe, write/list/share, safe file names, ask round trip, ask unanswered, notify refusal and success, attach files, unknown tool.
- Emulator proof (screenshots in `screenshots/v040/`):
  - 01-03: task "write a file" -> `write_file` + `share_file` -> share sheet shows `hello.txt`; file exists in Documents folder (53 bytes); chat final reply visible.
  - 04-06: "Remember that my favorite color is blue" -> fact saved; Settings -> What I remember shows the fact; `fixer_memory.db` present on device.
  - 07-08: full `am force-stop` + reopen -> "What is my favorite color?" -> `recall` -> "Your favorite color is blue."
  - 09-10: "long task: check my email" (model hangs), `am force-stop` + reopen -> "1 task still open: long task: check my email" line with Continue; tapping Continue puts the task in the input box.
  - 10b-12: notify asks permission on first use (dialog shown); after Allow, chat says notification posted; shade shows "Fixer test / Task done from Fixer" on channel Fixer; refusal path also seen once and the chat gave the plain refusal line.
  - 13-14: "ask me for my password" -> ask card with text field and Answer; typing swordfish and tapping Answer -> "Answered: swordfish" and final "Got it. swordfish".
- The debug build used for emulator proof is separate from the release build; release manifest keeps cleartext off.

Not verified yet (needs a real phone):

- Installing v0.4.0 over v0.3.0 on Corbin's phone.
- Live Normal-mode run against the real built-in model (keys checked in the APK; emulator proof used the local fake model).
- File picker with real phone file providers (e.g. Downloads/Photos) and sharing to a real app (e.g. Gmail, Messages).
- Notification permission dialog on his Android version/ROM, and Ask card with the real keyboard open.
- Abliterated mode with a real custom endpoint after the new tools; incognito no-write is proven by unit tests, and the temp files folder was not screenshot-checked on the phone.

What passed (cloud, run on commit a8c1658, all steps green):

- GitHub Actions "Android build" run 51519392899: key check success, unit tests success, release build success, APK attached to release v0.4.0 (release name "Fixer 0.4.0").
- Release APK downloaded from the public URL: 3,194,091 bytes, SHA-256 f5164c10350d0e791d27a4b24a0cb44261866a90bf7a381d1333a03df0c67f5b, package com.corbin.pocketagent, versionCode 4, versionName 0.4.0, launcher label "Fixer".
- Signed with the same CI key as v0.3.0 and v0.2.0 (cert SHA-256 dfc2e79da5669ca59dfb7993b27d0d624703703841359d7e1995145856012eb9), so it installs over v0.3.0.
- Both built-in keys are in the built APK and match v0.3.0 exactly (values masked, not printed). Secret scan of the main tree is clean: no key in any repo file.
- Release manifest keeps cleartext off; FileProvider, MemoryActivity and POST_NOTIFICATIONS are present. The local mock server address is not in the release APK.

## 2026-12-24 - Milestone 3: renamed Fixer, edge-to-edge insets, keyboard, tidy chat screen (v0.3.0)

Status: BUILT, SIGNED, PUBLISHED on release v0.3.0.

Done:

1. Renamed the visible app to **Fixer**: launcher label (`app_name`), chat header, greeting and input hint, Settings title, browser label, agent prompt, README title, release title. Package id `com.corbin.pocketagent`, repo `pocket-agent` and APK file name `pocket-agent.apk` stay the same, so v0.3.0 installs over v0.2.0.
2. Edge-to-edge insets on every screen (`Ui.applyEdgeToEdge`): status bar, nav bar, display cutout and keyboard insets are applied as padding to the content of MainActivity, SettingsActivity and BrowserActivity. Status/nav bar icons stay light. No colours, fade, pills or glow were changed.
3. Keyboard: `adjustResize` on MainActivity, Settings and Browser, plus IME insets. The input row and Send button rise above the open keyboard, the message list shrinks and scrolls to the newest message (also scrolls when the input gets focus).
4. Chat screen tidy: input row padding end 16dp (was 12dp), Send min width 80dp and 20dp side padding, 10dp gap, compact header spacing.
5. Version bumped to 0.3.0 (versionCode 3).

What passed (local, JDK 17 + Android SDK 35 + AOSP API 35 emulator):

- `gradle testDebugUnitTest assembleRelease` with dummy build keys: BUILD SUCCESSFUL, 19 tests, 0 failed (AgentParserTest 7, EndpointsTest 5, SessionStoreTest 5, PalettesTest 2). Incognito wipe is proven by SessionStoreTest (leaving the mode and leaving the app).
- Emulator (Android 15, API 35, 720x1280 @ 320dpi AVD resized with `wm size`):
  - 390x844: status bar 48px; header title top at 77px (24dp status bar + 14dp padding); input row bottom 1568px, nav bar starts 1592px (12dp clear); Send button 32px (16dp) from the right edge.
  - 390x844 with keyboard open (`mInputShown=true`, IME frame starts at 1028px): input row and Send bottom at 1004px (12dp clear above the keyboard); message list shrank from 1456px to 892px; sent a message and the newest messages stayed visible above the keyboard.
  - 360x640: same checks passed; with keyboard open the input row and Send sit above the keyboard (input bottom 634px) and the greeting list shrinks to fit.
  - Tablet 800x1280dp: header below the status bar; input row bottom 1211px with taskbar top at 1220px; nothing clipped.
- Emulator screenshots: 390x844 normal, 390x844 keyboard open, 390x844 sent with keyboard open, 360x640 normal, 360x640 keyboard open, tablet normal.
- No key in any repo file (secret pattern scan clean).

Not verified yet (needs a real phone):

- Install v0.3.0 over v0.2.0 on Corbin's phone and check the header below the status bar, keyboard rise and mode colours there.
- Live look of Abliterated mode after the inset change (colours untouched).
- Settings and Browser screens were updated to use the same inset helper, but were not screenshot-checked in the emulator.

What passed (cloud, run on commit dc6ee53, all steps green):

- GitHub Actions "Android build" run 51513881459: key check success, unit tests success, release build success, APK attached to release v0.3.0 (release name "Fixer 0.3.0").
- Release APK downloaded from the public URL: 3,155,535 bytes, versionCode 3, versionName 0.3.0, launcher label "Fixer", package id com.corbin.pocketagent.
- Signed with the same CI key as v0.2.0 (cert SHA-256 dfc2e79da5669ca59dfb7993b27d0d624703703841359d7e1995145856012eb9), so it installs over v0.2.0.
- Both built-in keys are in the built APK and match v0.2.0 exactly (values masked, not printed). No key is in any repo file (secret pattern scan on the main tree is clean).
- Incognito wipe remains proven by unit tests (SessionStoreTest: wipe on leaving the mode, wipe on leaving the app, normal chat kept).

## 2026-12-24 - Milestone 2: built-in keys, two modes, approved colourways (v0.2.0)

Status: BUILT, SIGNED, PUBLISHED on release v0.2.0.

Done:

1. Built-in keys: `app/build.gradle.kts` reads `GOOGLE_GEMINI_API_KEY` and `NVIDIA_API_KEY` from the build environment and writes them into `BuildConfig`. The workflow passes them from repo secrets to the build step only. Nothing is printed (the check step prints present/MISSING only). No key is in the repo.
2. No setup: Normal mode uses the built-in endpoint (Gemini first, then NVIDIA). If the build had no key, the chat screen shows a plain notice and the agent refuses with a plain message.
3. Settings screen now only holds the custom OpenAI-compatible endpoint for Abliterated mode (base URL, API key, model id) plus a built-in key status line. Clear button removes it.
4. Abliterated mode: dark red theme + "Abliterated" pill + "Incognito" badge. Needs a complete custom endpoint and otherwise stays off with a dialog (never falls back to the normal model). Its session lives in a separate in-memory bucket; leaving the mode wipes it; leaving the app (or closing) wipes it; opening the in-app browser or Settings from inside the app does not count as leaving.
5. Colourways: Normal = 0xFF070C16 background, white cards (0xFFFFFFFF) with blue-grey stroke 0xFF8C9FBC, soft blue sent bubble 0xFF3E77D8, electric-blue pill 0xFF2F7BFF. Abliterated = 0xFF101012 charcoal, dark red cards 0xFF2A1216 with red stroke 0xFFB3262E, dark red pill 0xFF9E1C24, red glow 0xFFE03131. Shapes are built in code (`Ui.rounded`), so one mode switch restyles everything. The switch cross-fades a snapshot of the old screen into the new colours (300 ms).
6. In-app browser in Abliterated mode: cache off (LOAD_NO_CACHE), cookies refused, DOM storage off, database off, saved form data off, and cache/history/form data cleared on close.
7. Kept from 0.1.0: chat screen layout, live step list, agent loop, open_url tool, release workflow, stable CI signing key.
8. Unit tests added: AgentParserTest (7), EndpointsTest (5), SessionStoreTest (5), PalettesTest (2) = 19 tests.

What passed (local, JDK 17 + Android SDK 35):

- `gradle testDebugUnitTest assembleRelease` with dummy build keys: BUILD SUCCESSFUL, 19 tests, 0 failed.
- BuildConfig generated for the dummy build contained both dummy keys; both dummy key values were found inside the built APK, proving injection works. Dummy keys were not in any repo file.
- APK badging: com.corbin.pocketagent, versionCode 2, versionName 0.2.0.
- Incognito wipe rules are proven by unit tests (separate bucket, wipe on leaving the mode, wipe on app leave, normal chat kept). The app never writes chat, steps, or history to SharedPreferences or files.

What passed (cloud, run on commit 2a8ff29, all steps green):

- Key check step: success. Unit tests: success. Release build: success. APK attached to release v0.2.0.
- Release APK downloaded from the public URL: 3,154,291 bytes, versionCode 2, versionName 0.2.0, signed with the same CI key as 0.1.0 (cert SHA-256 dfc2e79da5669ca59dfb7993b27d0d624703703841359d7e1995145856012eb9), so it installs over 0.1.0.
- Release APK `BuildConfig` fields checked with `dexdump` (values masked, not printed): GOOGLE_GEMINI_API_KEY present (53 chars), NVIDIA_API_KEY present (70 chars). Both real secrets reached the build.

Mistakes found and fixed during this milestone:

- The old workflow (hardcoded release tag v0.1.0) ran on intermediate pushes and overwrote the v0.1.0 APK with a 0.2.0 build. Fix: workflow now derives the tag from `versionName`. A temporary `repair-v010` job rebuilt the v0.1.0 APK from tag v0.1.0 with the same CI key and restored the v0.1.0 asset; the job was then removed. Lesson: push workflow changes last, or never hardcode a tag.
- Release notes for v0.1.0 were briefly replaced by a placeholder by mistake; they were restored.

Not verified yet (needs a real phone):

- Installing v0.2.0 over 0.1.0 on the phone.
- A live Normal-mode reply with the built-in keys (keys were checked in the APK, but no model call was made from the phone or workspace).
- How the colourways, fade, pills, and red glow actually look at 390x844.
- Switching modes, the "Abliterated is off" dialog, incognito wipe when leaving the app, and the open_url loop in Abliterated mode.

Known limits:

- Glow uses `outlineSpotShadowColor`, which works on Android 9 (API 28) and later. On Android 8.x the mode still works, but the glow is a plain fill.
- WebView incognito is best effort (its own settings only). Android system-level storage is not controlled.
- Built-in keys sit inside the APK (that is the point of hard-wired keys), so share the APK link only with Corbin.

Next:

1. Corbin installs v0.2.0, checks Normal mode reply + look, checks Abliterated mode off state, and adds his custom endpoint when he has it.
2. Then the tool layer (files, clipboard, notifications, wait, ask-user, screenshot + vision, form filling), then SSI/SSDI/SNAP with approval gates.

## 2026-12-24 - Milestone 1: skeleton, chat, model call, agent loop + open_url

Status: BUILT and SIGNED. APK published on release v0.1.0 (later overwritten once by mistake during milestone 2 and repaired from tag v0.1.0).

- Public repo created; Kotlin Android app (minSdk 26, targetSdk 35); chat screen; phone Settings for keys; Gemini + NVIDIA model calls; agent loop with `open_url`; GitHub Actions build with stable CI signing key.
- Verified: local build, apksigner, badging, endpoints reachable, release APK downloaded and verified.
- Not verified: install and live model call on a phone.

## 2026-12-24 - Milestone 11: Rook v1.1.1 (crash fix + design pass) - in progress

### 1. Crash when tapping Abliterated (blocker)
- Backup branch `backup-before-v111` created from live main `969ba2cb422b74d29871ae4bdd8fcf36dbfab57d` before any edit.
- Reproduced with the exact official v1.1.0 release APK (`pocket-agent.apk`, SHA-256 `0ee0ac01159fc88ff1198a9649450d0341fcb9341b50b277d5b473eb1eb86dcb`) on the API 35 emulator at 390x844. Launching from the home-screen icon (`.LauncherNormal`) and tapping Abliterated made the system log:
  - `wm_finish_activity: [0,102003596,41,com.corbin.pocketagent/.LauncherNormal,disabled-package]`
  - `wm_task_removed ... last child = ActivityRecord{... com.corbin.pocketagent/.LauncherNormal}`
  - No Java stack trace (`logcat -b crash` empty): the framework closed the task, not a Java exception.
- Root cause: Android finishes any task whose launching component is disabled. `setLauncherIcon` disabled the alias that started the running task (`.LauncherNormal` when going to Abliterated, `.LauncherAbliterated` when returning). The task died and the app looked force-closed.
- Checked other suspects with evidence: no runtime theme switch exists (only palette/background changes; both `Theme.Pocket` variants load fine), incognito wipe runs only in `fileStore` cache dir and completed, Kitani client is a plain data object with no init code. The alias toggle is the only cause.
- Fix: both launcher aliases now target a tiny `LauncherActivity` trampoline with its own task affinity (`${applicationId}.launch`, excluded from recents). It starts `MainActivity` with `NEW_TASK|CLEAR_TASK` and finishes. The running task's base intent is always `.MainActivity`, so toggling the aliases never disables the running component. Also fixed the enabled-state check to treat `COMPONENT_ENABLED_STATE_DEFAULT` as the manifest default (Normal on, red off), so no package updates happen at startup. The "Abliterated is off" dialog is now a themed bottom sheet (plain AlertDialog had invisible text on the dark theme).
- Proof on emulator (debug build with the same manifest): launched via `.LauncherNormal`, tapped Abliterated, PID stayed 5609, top activity `.MainActivity`, aliases flipped to red enabled / Normal disabled, no `disabled-package` or crash; tapped Normal, aliases flipped back, PID still 5609; repeated round trips clean. Final proof will be repeated with the official v1.1.1 release APK.

### 2. Design pass
- New design language: 24dp vector line icons only (`ic_send`, `ic_attach`, `ic_mic`, `ic_settings`, `ic_calendar`, `ic_folder`, `ic_volume`, `ic_volume_off`, `ic_arrow_back`, `ic_share`, `ic_trash`, `ic_eye`, `ic_check`, `ic_close`, `ic_chevron_right`, `ic_file`, `ic_clock`, `ic_rook_line`); layered surfaces with hairline borders instead of flat white cards; one sans scale 17/15/13; 16dp screen margins on a 4dp grid; 180-240ms motion (mode crossfade 220ms, card slide-in 240ms, sheet slide 220ms); ripples on buttons and icon buttons; bottom sheet for session info and the Abliterated-off notice; both rook launcher icons kept.
- Normal: dark black-blue iMessage look (near-black blue background, dark lifted assistant bubbles with hairline borders, blue sent bubbles, blue accent, floating input bar).
- Abliterated: dark red incognito, near-black red surfaces, hairline red borders, no pink.
- Every screen restyled: chat, welcome, steps (vector check/close/chevron instead of glyphs), ask/phone cards, file offer, typing, Files, Scheduled, Settings, Memory, Viewer header and type scale, Browser header. Keyboard-open at 390x844 checked: input bar rises with the keyboard.
- Debug screens reviewed at 390x844: Normal home, Abliterated home, Files, Markdown/DOCX/CSV/TXT/PDF/image viewers, Settings, Scheduled, Memory, keyboard open.

### 3. Version and gates
- versionCode 12, versionName 1.1.1. Package id `com.corbin.pocketagent` unchanged.
- Local: `gradle testDebugUnitTest assembleDebug` green (unit tests pass, debug builds).
- CI run 51672474438 on commit `01d5dbf9d85d8d9ffda99dc214d9c4ec6217cd59`: green (unit tests, release build, release published). Release `v1.1.1` / Rook 1.1.1, APK 3,667,010 bytes, SHA-256 `2828de7f7f00e92706fb6b024f9f1e82b3961c0dd25a5ccce6260393a9863cd5`, versionCode 12, versionName 1.1.1, cert SHA-256 `dfc2e79da5669ca59dfb7993b27d0d624703703841359d7e1995145856012eb9` (same key as v1.1.0).
- Install-over test with the official APKs on the API 35 emulator at 390x844: installed official v1.1.0 fresh, seeded memory fact "Corbin likes chess and coffee.", a task, a note and 6 files in Documents; then `adb install -r` of official v1.1.1 over it succeeded without uninstall (firstInstallTime 2026-12-24 21:47:02 kept, lastUpdateTime 21:48:10, versionCode 11 -> 12). The fact, task, notes and files were all still present, the stored Normal chat was restored after restart, and the live release APK got a real Gemini reply ("Hello Corbin, I am Rook.").
- Final crash proof on the official v1.1.1 release APK: launched via `.LauncherNormal` from the home icon, then 3 full Normal -> Abliterated -> Normal round trips. PID stayed 6649 the whole time, top activity stayed `.MainActivity` (task 54), no `wm_finish_activity` / `wm_task_removed` / `disabled-package` lines for Rook, crash buffer empty. Launcher icon red and blue both launch `.MainActivity` through the trampoline. Alias enabled state flips to the matching launcher only.
- Screenshots at 390x844 in `screenshots/v111/`: launcher blue and red rook icons, Normal home, Abliterated home, incognito bottom sheet, active chat with keyboard, active chat without keyboard, Files, viewers (image, md, docx, txt, csv, pdf), Settings top and bottom, Memory (shows the fact seeded in v1.1.0), Scheduled.
- Unverified: no physical phone; all checks ran on the API 35 emulator. Launcher behaviour on other OEM launchers (stale home-screen shortcut after alias swap) was not tested.
