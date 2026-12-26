# Proof - piece 31: shareable pages and location-aware answers

Date: 2026-12-26. Phone 1.30.0 (versionCode 49), desktop 0.15.0.

## Start

- Backup branch `backup-before-p31-pages-location` at main tip `733598ff3d8a9ee5371befe8f3378a5cb6084975`.
- Work on `main`. Code commit `e1188acbadb34d20f6921cfcdde790a41199453f`, dialog readability fix `0a75810563167c2c65687d8e316b23156cf2a3d9` (plus the temporary upload workflow commit `38a787cc321d8507fd4cfe1f8b3193d0f9db110a` and its removal).
- New public repo `thatscorb98-create/rook-pages` created with `index.html` and `.nojekyll`; GitHub Pages enabled from `main` `/`; site `https://thatscorb98-create.github.io/rook-pages/` returned HTTP 200.

## What was built

- **Shareable pages (phone)**: `Pages.kt` (random 8-letter slug from SecureRandom, HTML escaping, secret/API-key/precise-coordinate cleanup, dark blue plain HTML with small `Corbin · Rook` header, content and date, `SharedPagesStore`, `PagesService`, `SharePages`), `SharedPagesActivity.kt`, manifest entry and menu row, Share action in the finished-answer bubble menu and `BubbleRules` / `ChatAdapter`; `MainActivity` shows the public link only in an in-app dialog with Copy link, Open link and Remove page; `GitHubConnector` gets `putFile` and `deleteFile` against `thatscorb98-create/rook-pages` `main`. A failed publish says so plainly and keeps the content in local `shared_pages.json`. Share is off in Abliterated mode.
- **Shareable pages (desktop)**: `desktop/src/lib/pages.js`, IPC, preload, Share button/context menu, link dialog with Copy link and Remove page, local `pages.json`, `desktop/test/pages-location.test.js`.
- **Location (phone)**: `Location.kt` (place rules, coarse two-decimal coordinates, prompt context, search query shaping, guaranteed `Looking around <place>.` or `I do not know where you are.` line, Android Geocoder plus Nominatim fallback using coarse coordinates only, `PhoneLocation`); `MainActivity` one plain permission card only on a place question (never on launch), coarse permission request, place resolution before the turn, location query used by main and helper tools and `LrwTools.webSearch`; no exact home coordinates stored or sent to pages or memory.
- **Location (desktop)**: typed city in Settings saved to `%APPDATA%/Rook/location.json`; main injects the city into the turn and `web_search` queries, with the same short line or plain unknown line. No GPS.
- **Readable dialogs**: `styleAlert` in `MainActivity` gives the permission card, share result and remove result dark palette backgrounds and light text. The first live build (`e1188acb`) showed the permission card white-on-white; this was fixed in `0a758105` and re-tested live below. `MainActivity.kt` changed; compile succeeded locally and CI passed unit tests.

## Tested artifacts

- Tested release APK: downloaded from `v1.30.0` after Android run **51968128815** at `0a75810563167c2c65687d8e316b23156cf2a3d9` (success).
  - `pocket-agent.apk`, size **5,159,137** bytes, sha256 `8e77f059943fdd2457255c137df93c1cc607f04b88805b6c6ba1dec4b91dc276`.
  - Installed with `adb install -r` on `emulator-5554`; dumpsys shows versionCode 49, versionName 1.30.0.
- Earlier run **51967014159** at `e1188acbadb34d20f6921cfcdde790a41199453f`: **success**. APK size 5,168,793 bytes, sha256 `5abf3abcb9cdf53fc86e10d997a2fe1f19d0b7a2e1f96decea0aad86d1f89d7e` (before the readable-dialog fix).
- Emulator logical screen 390x844 (physical 780x1688, density 320).

## Live proofs on the release APK

### 1. Location permission card and location-grounded answer

- Fresh install, Normal mode, no location permission. Typed: `What is the closest auto repair shop near me?`
- The app showed one plain card titled **Use your location?** with text: "Rook can use your area for questions like "near me", "closest" and "how far". It uses a rough place, not your exact address. Your location is never put on a shared page or saved to memory." Buttons: NOT NOW and ALLOW. Screenshot: `out/v1300/location_permission_card.png`. The card was readable with light text on dark card on the tested build `0a758105`.
- Tapped ALLOW; Android showed its own approximate-location permission dialog ("Allow Rook to access this device's approximate location?" with While using the app / Only this time / Don't allow); tapped While using the app.
- Rook searched with location and answered. On-screen text (`out/v1300/location_answer.png`):
  - Progress lines: `Searching for auto repair shops near Ukiah, California`, `Searching the web for: auto repair shop Ukiah California`, `Found 6 results`.
  - Answer: **`Looking around Ukiah, California.`** followed by "The closest auto repair shops right in town include: Alliance Auto Service ... DFM Auto Repair & Smog ... Redwood Service Center (Redwood Tree) ..." with source links.
- Note: the emulator's location provider reported **Ukiah, California** (39.237, -123.150 as last location in `dumpsys location`), so that is where Rook looked. `adb emu geo fix -81.7229 41.4048` (Parma, Ohio) returned `OK` but did not change the emulator location provider; Parma specifically was not seen live.

### 2. Share action, publish failure message, and saved local copy

- Long-pressed the finished answer bubble. The menu showed `Save as skill`, `Share`, `Copy`, `Delete`. Tapped `Share`.
- The emulator has no GitHub connection, so the publish failed as designed. Screenshot `out/v1300/share_publish_result.png` shows the readable dialog title **Could not publish page** and text: "Could not publish the page. GitHub is not connected on this phone. Open Tools > Connectors and tap Connect GitHub, then try again. The content is saved on this phone." Buttons: SHARED PAGES and OK.
- Tapped SHARED PAGES. Screenshot `out/v1300/shared_pages_saved.png` shows the saved page `Looking around Ukiah, California.`, `Saved December 26, 2026`, `Not published. A saved copy is on this phone.`, the plain failure reason, and PUBLISH AGAIN / DELETE SAVED COPY buttons.
- The phone's `shared_pages.json` had draft id/slug `7u45vvfd`, empty public `url`, content and date `December 26, 2026`.

### 3. GitHub Pages hosting proof (page made by manual publish, not by the phone button)

Because the emulator has no GitHub sign-in or token, the phone's own publish request could not succeed. To verify the hosting, HTML, link and removal behavior, the exact HTML for the phone's saved draft `7u45vvfd` was generated with the same page rules from the saved draft content and date, then committed to `thatscorb98-create/rook-pages` `main` as `share/7u45vvfd.html` using the GitHub integration (commit `c92abcee402979a15f700479cebbabebef533602`).

- `curl` returned 200 after GitHub Pages deployed (about 25 seconds).
- Opened `https://thatscorb98-create.github.io/rook-pages/share/7u45vvfd.html` in the emulator's Chrome browser. Screenshot `out/v1300/page_live_browser.png` shows the dark blue page, small header `CORBIN · ROOK` and `Shared page`, title `Looking around Ukiah, California.`, date `December 26, 2026`, and the answer (with `&` and text escaped and readable, no injected markup).
- Removed the file from `rook-pages` with the GitHub integration (commit `c356811c9afa4e404d5f5c7451e0f44aaf18032e`). After Pages deployed, `curl` returned **404** for the URL.
- Chrome had cached the first view, so it was opened again as `https://thatscorb98-create.github.io/rook-pages/share/7u45vvfd.html?gone=1`; `curl` returned 404 and Chrome showed GitHub Pages **404 File not found** (`out/v1300/page_removed_404.png`).
- This proves the real hosted page, its rendering in the emulator browser, and that deleting the file kills the link. It does **not** prove the phone's Publish button or Remove page button against live GitHub; see unverified below.

## CI and builds

- Android run **51968128815** at `0a75810563167c2c65687d8e316b23156cf2a3d9`: **success** (full phone unit tests including `Piece31Test`; release APK built and attached to `v1.30.0`).
- Android run **51967014159** at `e1188acbadb34d20f6921cfcdde790a41199453f`: **success**.
- Desktop local tests: `cd desktop && npm test` => **150 pass, 0 fail, 3 skipped** (piece 31 run on this VM).
- Desktop workflow dispatch on `main`: run id and artifact sizes/digests are in the final report; Electron/Windows runtime was not available on this Linux VM.
- Docs commit after this file updates changes the `v1.30.0` release APK digest because docs/assets are packed. Final docs-build run id and digest are in the final report; pending at proof time.

## What passed

- Phone local compile and CI full unit tests on final code `0a758105`, including slug randomness, HTML escaping, secret and coordinate cleanup, failed publish local save, removal DELETE request, Abliterated Share off, and location rules.
- Desktop unit tests 150 pass, 0 fail, 3 skipped.
- Live permission card on the final APK: readable, shown only after a place question, never on launch.
- Live location answer: rough place from the emulator location provider added to the turn and web search; "Looking around Ukiah, California." line shown with real nearby shops and sources.
- Live Share failure path: plain failure message and saved copy in Shared pages.
- GitHub Pages hosting: real page at a random slug rendered in the emulator browser; deleting the file made the URL return 404; Chrome showed the 404 page.

## What is still unverified

- **Phone publish success and phone Remove page against live GitHub**: the emulator has no GitHub sign-in or token. Publishing from the phone requires the saved GitHub connection; the live phone test showed the honest failure and local save. Publishing and deleting the same page were done manually through the GitHub integration for the hosting proof.
- **Parma, Ohio live location**: emulator location provider stayed at Ukiah, California despite `adb emu geo fix`; location-aware answering itself was verified live with Ukiah.
- **Denied permission / no-fix live path**: covered by unit tests; not run live on the emulator after the permission was granted.
- **Abliterated mode Share off live**: covered by unit tests; not checked by eye on the emulator.
- **Desktop Electron UI and Windows installer runtime**: no Electron or Windows runtime in this Linux VM. Desktop covered by unit tests and the Windows CI build.
- **Phone Copy link / Open link buttons with a real published link**: the phone had no published URL in its own state because publish failed; the link was opened in Chrome for the hosting proof. Clipboard copy was not verified live.
