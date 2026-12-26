# Proof: piece 32 — phone Share live and desktop updater versioned releases

Date: 2026-12-26. Phone v1.31.0 (versionCode 50), desktop 0.15.1.
Backup branch `backup-before-p32-share-live` at `c8ec5a771d17f17a48d47067ab038654d52d36d0`.
Final app code commit: `420285dca5684044a442fc753f025005f0eae857`.

## What changed

### Phone

- `app/src/debug/java/com/corbin/pocketagent/DebugGitHubSeed.kt` reads one adb global setting, `rook_debug_github_token`, and seeds the existing `PrefsGitHubStore` only when the store is blank. It never logs the token.
- `app/src/release/java/com/corbin/pocketagent/DebugGitHubSeed.kt` is an empty no-op. The release build has no token-setting path.
- `MainActivity` and `SharedPagesActivity` apply the debug seed. `MainActivity` Share publishes with the app's stored GitHub token and keeps the plain no-connection failure text and saved draft. `SharedPagesActivity` keeps the one-tap **Publish again** button for a failed draft.
- After **Remove page**, both the main Share dialog and the Shared pages screen show a **Page removed** card with **Open link**. That button opens `PageRules.afterRemoveUrl(url)` (`?removed=1`) so Chrome requests the same removed page path fresh instead of showing a cached copy. The plain link stays the same public URL and returns 404.
- Phone version is 1.31.0 / versionCode 50.

### Desktop

- `desktop/src/lib/updates.js`: reads `releases?per_page=100`, skips drafts, prereleases, non plain `x.y.z` desktop tags and tags without a matching `Rook-Setup-<tag version>.exe`; picks the highest semver desktop release and returns ignored stale tags.
- `desktop/scripts/release-guard.js`: fails when tag, `package.json` version, normalized installer version, expected installer/zip artifact names, unexpected wrong-version assets or `latest.yml` disagree.
- `.github/workflows/desktop.yml`: computes `desktop-v<package version>` from `package.json`, runs the guard plus a self-test that must fail on `desktop-v0.0.0`, and creates/uploads a matching per-version release.
- Desktop `package.json` and lock are 0.15.1.

## Test token source (debug proof only)

The app's GitHub sign-in is a browser device flow. That flow was **not completed** on the emulator because the emulator has no signed-in GitHub browser session and no device-code approval was finished. This is the limitation the task allowed for; the stored-token publish path was proven instead.

For the debug proof only, a temporary workflow `p32-test-token.yml` in `thatscorb98-create/rook-pages` wrote the job's short-lived `GITHUB_TOKEN` (contents: write, scoped only to `rook-pages`) to a workflow artifact. The artifact was downloaded to `/tmp/rook-p32-token.txt` (chmod 600, never printed) and placed only in the emulator adb global setting `rook_debug_github_token`. The token was never written into any file in this repository and never logged. The debug APK seeded the existing GitHub store from that setting; the release APK has only the no-op source.

Cleanup done after the proof: all proof pages deleted and returning 404; temporary workflow removed from `rook-pages`; token run cancelled; token artifact deleted; adb setting `rook_debug_github_token` deleted (now null); `/tmp/rook-p32-token*` removed; app data cleared.

## Live phone proof at 390x844

The app was run on the `emulator-5554` AVD at logical 390x844 (physical 780x1688). The debug APK used the local mock model at `FIXER_MOCK_BASE_URL=http://10.0.2.2:18080/v1`, so the answer text came from `tools/mock_llm.py`; the GitHub publish, public URL and deletion were real GitHub Pages actions through the app's own buttons.

Two debug builds were used; they differ only by the Shared pages removed-dialog addition:

- Proof build `out/v1300/pocket-agent-debug-p32-final.apk`: 7,878,857 bytes, sha256 `1b0540ac5ada897a6cccafe6c5b929177244274b6f330bc1213cf18468b875ab`.
- Final debug build `out/v1300/pocket-agent-debug-p32-build4.apk`: 7,879,625 bytes, sha256 `1a28d826b45b8984d2b4c3b7e087c5238300bd7d37da8e35b489c6ff7b702fdb`.

Steps seen live:

1. **No connection keeps the plain failure**: cleared app data, did not set the adb token, long-pressed the answer, tapped Share. Dialog said the page could not be published because GitHub is not connected on this phone. Draft `y6sg2wwa` was saved in `shared_pages.json`. Screenshot: `out/v1300/p32_final_fail.png`.
2. **Failed draft saved in Shared pages**: opened Shared pages with no token. `y6sg2wwa` showed as not published with **Publish again**. Screenshot: `out/v1300/p32_final_draft_before.png`.
3. **One-tap publish of the saved draft**: set the debug adb token, restarted the app, opened Shared pages and tapped **Publish again** once. `y6sg2wwa` published at `https://thatscorb98-create.github.io/rook-pages/share/y6sg2wwa.html` (`published:true` in the store). Screenshot: `out/v1300/p32_final_republish.png`.
4. **Share publishes from the phone's own button**: long-pressed the answer, tapped Share. The Page published dialog showed `https://thatscorb98-create.github.io/rook-pages/share/pcv8b5gh.html` with OPEN LINK, REMOVE PAGE, COPY LINK. Screenshot: `out/v1300/p32_final_share_published.png`. Later direct Share also published `7x6gj7v5` (`p32_final_share2_dialog.png`) and `hwtagby2` on the final build (`p32_final2_share_published.png`).
5. **Copy link copies the real link**: tapped COPY LINK; toast `Link copied.` (`out/v1300/p32_final_copy_toast.png`, `out/v1300/p32_final2_copy_toast.png`). Clipboard was verified by pasting into Chrome's address bar: the pasted text was `https://thatscorb98-create.github.io/rook-pages/share/pcv8b5gh.html` (`out/v1300/p32_final_clipboard_paste.png`, UI dump showed the same URL in the address and suggestion rows). `out/v1300/p32_copy_link.png` and `out/v1300/p32_copy_link_pasted.png` show the earlier clipboard check.
6. **Open link shows the page (200)**: tapped OPEN LINK on the published dialog for `7x6gj7v5` after the public URL answered 200 by `curl`. Chrome loaded the real page at `thatscorb98-create.github.io/rook-pages/share/7x6gj7v5.html` (`out/v1300/p32_final_open_200.png`). On the final build, Shared pages OPEN LINK for `hwtagby2` also loaded the real page in Chrome (`out/v1300/p32_final2_open_200.png`).
7. **Remove page**: returned to Shared pages and tapped REMOVE PAGE on `hwtagby2`. The card was removed from `shared_pages.json`; the Page removed card appeared with OPEN LINK and OK (`out/v1300/p32_final2_removed_dialog.png`). The file was deleted from `rook-pages`; polling the plain URL changed from 200 to 404.
8. **Open link again shows the 404**: tapped OPEN LINK on the Page removed card. The app opened `.../share/hwtagby2.html?removed=1` in Chrome and GitHub Pages showed **404 — File not found** (`out/v1300/p32_final2_404.png`; UI dump: `Page not found · GitHub Pages`, `404`, `File not found`). The plain URL (`hwtagby2.html`, without the query) also returned 404 by `curl` after the Pages deploy.

Note: tapping a button on Android's published AlertDialog dismisses the dialog, so the live sequence after Copy link used the Shared pages screen for Open link and Remove page; the final build's Shared pages screen now provides the same Page removed card with Open link.

All proof pages (`7x6gj7v5`, `ec9wgbh7`, `pcv8b5gh`, `phuyij7w`, `y6sg2wwa`, `hwtagby2`) were removed at the end and each returned HTTP 404.

## Desktop updater proof with the real release list

Real GitHub releases API (`https://api.github.com/repos/thatscorb98-create/pocket-agent/releases?per_page=100`, HTTP 200) returned these desktop tags in API order:

`desktop-v0.15.1, desktop-v0.14.0, desktop-v0.13.0, desktop-v0.12.0, desktop-v0.11.0, desktop-v0.10.1, desktop-v0.10.0, desktop-v0.9.0, desktop-v0.8.0, desktop-v0.7.0, desktop-v0.6.0, desktop-v0.5.0, desktop-v0.4.0, desktop-v0.3.0, desktop-v0.2.0, desktop-v0.1.0`

Real `Updates.checkForUpdate` output:

- installed 0.7.0: `available:true`, version `0.15.1`, `Rook-Setup-0.15.1.exe`, size 87,964,975, URL `https://github.com/thatscorb98-create/rook/releases/download/desktop-v0.15.1/Rook-Setup-0.15.1.exe`, ignored `[]`.
- installed 0.14.0: same offer of 0.15.1.
- installed 0.15.0: same offer of 0.15.1.
- installed 0.15.1: `available:false`, version `0.15.1`, ignored `[]`.

Old tag handling on the real list: `desktop-v0.14.0` still contains four assets (`Rook-0.14.0-win.zip`, `Rook-0.15.0-win.zip`, `Rook-Setup-0.14.0.exe`, `Rook-Setup-0.15.0.exe`). With `desktop-v0.15.1` hidden from the real list, `pickUpdate` offers installed 0.7.0 the matching `Rook-Setup-0.14.0.exe` (not 0.15.0) and reports installed 0.14.0 up to date. A stale tag with no matching installer (`desktop-v0.16.0` carrying only 0.15.0 installer) is ignored and reported in `ignored` while 0.15.1 is offered.

Real `desktop-v0.15.1` release, built from `420285dca5684044a442fc753f025005f0eae857`:

- `Rook-Setup-0.15.1.exe` — 87,964,975 bytes, sha256 `d230db0f49b16d7864ba5c093cff11d92831fb0942e0e49a724264b6457f46ea`
- `Rook-0.15.1-win.zip` — 121,827,055 bytes, sha256 `46800b3f066abb7b232b84e34817ca8b4fea03b1b30d6339314309305c991ebc`

Guard CLI failure runs (local `desktop/scripts/release-guard.js` with a fixture dist and 0.15.1 package):

- `--tag desktop-v0.14.0 --installer-version 0.15.1` → `Release guard failed: - Release tag "desktop-v0.14.0" does not match package.json version 0.15.1 (expected "desktop-v0.15.1").` exit 1.
- `--tag desktop-v0.15.1 --installer-version 0.15.0` → `Release guard failed: - Installer version "0.15.0" does not match package.json version 0.15.1.` exit 1.
- `--tag desktop-v0.15.1 --installer-version 0.15.1` → `Release guard passed: tag desktop-v0.15.1, package 0.15.1, installer 0.15.1.` exit 0.

Desktop tests: `npm test` => 159 tests, 156 pass, 3 skipped (existing live smokes), 0 fail.

## CI runs, APK size and sha256

- Desktop build run `51975432299` (commit `420285dc`) — success. All steps passed, including live image generate proof, release guard, guard self-test and attach artifacts; it created release `desktop-v0.15.1`.
- Final Android build run `51975432342` (commit `420285dc`) — success.
- Android test/build run `51973752632` (commit `b4893396`) — success; first v1.31.0 release asset.
- Earlier desktop runs `51972729215`, `51973752620` and `51975087466` failed in the guard/self-test step because the expected failing native self-test left the PowerShell step's exit code at 1 (and one attempt hit the live image smoke). Fixed by ending the guard step with `cmd /c "exit /b 0"` and explicit `exit 0` behavior; run `51975432299` then passed.

Release APK on `v1.31.0`: `pocket-agent.apk` — 5,160,333 bytes, sha256 `0b26dabe4d1e0559d3a237fef6aa4422032aab6321a095a9c0039a90f45fa26c` (asset updated 2026-12-26T16:35:19Z; URL https://github.com/thatscorb98-create/rook/releases/download/v1.31.0/pocket-agent.apk). Downloaded and re-hashed locally at `out/v1300/pocket-agent-release-v1310.apk`. Built from commit `420285dc`; `aapt dump badging` on the downloaded APK reports `package: name='com.corbin.pocketagent' versionCode='50' versionName='1.31.0'`.

## Unverified / limits

- The app's own GitHub browser device-flow sign-in was not completed on the emulator; the publish path was proven with a debug-only stored token from an adb setting as allowed. The release build has no such path by source set, but that no-op was not dynamically tested on a release build.
- No Windows runtime exists in this VM, so the Windows installer, Electron app, tray behavior and updater UI were not run. Proof for desktop is the unit tests, real GitHub release list reads, real release assets and guard CLI runs.
- The live phone proof used the local mock model for the answer text; GitHub publishing, public links and removal used real GitHub. Model keys and the real model answer path were not part of the phone Share proof.
- Chrome can cache a removed page; the app's `Open link` after removal adds `?removed=1` to force a fresh request. The plain URL was separately confirmed 404 by `curl` after the Pages deploy.
