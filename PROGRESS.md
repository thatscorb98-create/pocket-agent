# Progress notes

Newest first. Each entry says what changed, what passed, and what is open.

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
