# Rook piece 19 notes (v1.19.0)

Changes:
- Main team research budget is 30 steps in Normal mode; helpers have 10 steps each.
- `read_inbox` waits are free and do not use steps.
- Agent writes a final answer when budget is reached; the old 'I stopped after N steps' return is removed.
- Repeated read_page calls on the same page and scroll bottom then scroll down are skipped.
- Helper partial findings are saved and returned if a helper runs out of time or steps.
- Helper failure reason is sent in full; prompt tells main to retry once with a smaller ask or carry on.
- Browser read_page dismisses one cookie/consent banner (Accept all, Reject, Cookie Preferences, X) before reading text.
- Telegram/UI helper step line uses the full failure text (up to 400 chars), not a cut-off fragment.

Unit tests: Piece19Test and TeamTest pass, covering out-of-steps final answer, free helper waits, timeout partial result, and cookie dismiss script.

CI: Android build 51791374285 success; Desktop build 51791374419 success.
Release APK: out/v1190/pocket-agent.apk, 4,931,077 bytes, sha256 a2cd41aaaa6c8a12fb6565f4fbfe539acf262b665396677224708a937d4702b1.

Not yet done: live emulator run of Corbin's exact Instagram prompt and saving its full step list, helper results, page text and final answer. App v1.19.0 is installed on emulator-5554 and launches Online in Normal mode.
