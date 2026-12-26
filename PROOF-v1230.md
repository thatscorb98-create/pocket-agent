# Rook piece 24 proof (v1.23.0 / desktop 0.9.0)

Date: 2026-12-25

Backup branch: `backup-before-p24-terminal-box` at `307fffbbffc03b7f530d05ed4c4f20bc572a7a50` (old rounded prompt box, untouched).

Final main after cleanup: `19c45fc7758afb7618ffb94f2135b8ad8c762978`.

## What changed
Only the prompt box and its send button changed. Chat bubbles, header, side menu, cards, attach button and mic button stay as before.

### Phone (Android)
- Prompt box: flat dark fill (`p.inputFill`), thin 1dp border (`p.inputBarStroke`, accent border when focused), sharp 2dp corners, no glow or shadow. Normal is dark black-blue; Abliterated is dark red incognito; never pink.
- Monospace input text at 14.5sp. Hint is short: `type a message` in Normal and `incognito: message` in Abliterated. Long text still grows to 4 lines (`maxLines=4`) and scrolls inside the box.
- Small `>` prompt mark in front of the input in muted terminal green (`p.successText`, blue mode `#5AD38A`, red mode `#7FD69A`). The mark is a separate TextView and is not part of the message text.
- Plain block caret on Android API 29+ (`Ui.blockCursor`, 8dp x 21dp block in input text colour). Seen in the keyboard screenshot.
- Send button is now a flat square accent button (`44dp x 44dp`, 2dp corners, 1dp border) with a plain `↵` glyph, normal blue / Abliterated red; disabled state stays flat. Still easy to hit with a thumb.
- Keyboard still pushes the input bar up; no overlap at 390x844.

### Windows desktop
- The composer is a terminal-style box: flat `--input-fill`, 1px `--input-bar-stroke` border (accent when focused), 2px corners, no glow/shadow, monospace textarea with line height 22px and max-height 150px.
- Added `<span class="prompt-mark" aria-hidden="true">&gt;</span>` before the textarea in muted terminal green (`#5AD38A` normal, `#7FD69A` Abliterated); never part of the message value.
- Placeholder is `type a message` (Normal) / `incognito: message` (Abliterated).
- Send button is a flat 42px square accent button with 2px corners and a plain `↵` glyph; normal blue / Abliterated red.
- Caret colour is terminal green. `caret-shape: block` is set in CSS, but Electron's Chromium ignores it, so the desktop caret stays a green line.

## What the screenshots show
Real screenshots, phone size 390x844 (emulator 780x1688 at density 320) and real Windows Electron window (1040x860) on the Windows CI runner:
- `out/v1230/phone-normal.png`: Normal mode, terminal box with `>` mark, `type a message` monospace hint, sharp dark blue box and blue `↵` send button.
- `out/v1230/phone-abliterated.png`: Abliterated mode, same terminal box in dark red, `incognito: message` hint, green `>` mark, red `↵` send button. No pink.
- `out/v1230/phone-normal-keyboard.png`: keyboard open, input bar rises above it; block caret visible over the first hint letter; no overlap.
- `out/v1230/phone-normal-longtext.png`: long text wraps across 4 lines inside the box, box grows upward and stays above the keyboard; prompt mark stays on the first line; text scrolls inside the box.
- `out/v1230/desktop-normal.png`: real Windows Electron window, Normal mode, focused box with typed text `hello from the terminal box`, monospace font, green `>` mark, dark blue flat box with 2px corners and blue square `↵` send button. Log: prompt mark `>`, value does not contain `>`, font `Cascadia Mono, Consolas, Courier New, monospace`, radius 2px, border 1px blue, send 42px x 42px.
- `out/v1230/desktop-abliterated.png`: same window in Abliterated mode, empty focused box with `incognito: message`, dark red flat box, green `>` mark, red square `↵` button. Log: background changes from `rgb(17, 25, 38)` to `rgb(21, 14, 16)`, border accent changes from blue `rgb(46, 155, 255)` to red `rgb(194, 48, 56)`.
- `out/v1230/desktop-proof-log.txt`: proof log from the Windows runner.

## What passed
- Local Android `assembleDebug` compiled and installed on the 390x844 emulator; phone screenshots above are from that real debug build.
- Local Android UI checks at 390x844: input bar `112px` high (56dp) at rest with no overlap; with keyboard open it sits above the keyboard; 4-line long text grows to `197px` (about 98dp) and stays inside the screen; send button bounds `88px` (44dp x 44dp); prompt mark and hint present.
- Desktop focused tests: 21 pass, 0 fail (`updates`, `local-model`, `keys`, `abliterated`).
- Desktop CI run `51833914082` on `094eca8d` success (unit tests, live image proof, installer + zip build, release upload).
- Android CI run `51834350503` on `19c45fc7` success (unit tests, release APK build, release upload).
- Android release APK re-downloaded and checked with aapt: `versionCode='42' versionName='1.23.0'`, sha256 matches release digest.
- Backup branch verified: `refs/heads/backup-before-p24-terminal-box` -> `307fffbbffc03b7f530d05ed4c4f20bc572a7a50`.
- Temporary piece 24 workflows removed from main; only the existing `android.yml`, `desktop.yml`, `tmp-piece20.yml`, `tmp-piece21.yml` remain.

## Releases
- Android `v1.23.0`: `https://github.com/thatscorb98-create/pocket-agent/releases/tag/v1.23.0`
  - `pocket-agent.apk`, 4,944,881 bytes, sha256 `b02ce776473e374db33ec1f80ea4bfd74d37ae794aff79c177b0e783fb36c081`
  - Source copy saved at `out/v1230/pocket-agent-1.23.0.apk`.
- Desktop `desktop-v0.9.0`: `https://github.com/thatscorb98-create/pocket-agent/releases/tag/desktop-v0.9.0`
  - `Rook-Setup-0.9.0.exe`, 87,907,970 bytes, sha256 `794f9917f16c0b9ffcac696c6fbbbde2407fae69a846c52dd1aa03e86fd6cf3b`
  - `Rook-0.9.0-win.zip`, 121,757,589 bytes, sha256 `752c184292d312de19b75acee6747cbfed5669008af5f17297aa029191ca729d`

## Not verified
- Desktop block caret could not be shown because Electron's Chromium ignores `caret-shape: block`; the desktop caret is a green line. Android shows the block caret.
- The screenshots show the terminal box in an empty/welcome chat, not inside a populated long chat. The box is the same fixed bottom composer; only the chat list above changes.
- No real Windows install-over or phone install-over was run in this piece; the next versions keep the existing in-app update card and the previous release process. Corbin should confirm the update card shows `1.23.0` / `0.9.0` on his devices and installs over.
- Desktop screenshots were taken on the real Windows CI runner with local dummy keys (`proof-key`) so both modes could show; no live model call was needed for the box screenshots.

## How to get the old box back
The backup branch `backup-before-p24-terminal-box` points at `307fffbbffc03b7f530d05ed4c4f20bc572a7a50`, the exact state before piece 24 with the old rounded iMessage-style prompt box. To get it back without keeping piece 24, check out that branch and build (Android 1.22.0 / desktop 0.8.0), or copy these files from the branch back into main:
- `app/src/main/res/layout/activity_main.xml`
- `app/src/main/java/com/corbin/pocketagent/MainActivity.kt`
- `app/src/main/java/com/corbin/pocketagent/Ui.kt`
- `desktop/src/renderer/index.html`
- `desktop/src/renderer/styles.css`
- `desktop/src/renderer/app.js`
and rebuild/release.
