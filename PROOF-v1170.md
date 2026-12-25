# Rook piece 17 proof (v1.17.0, 2026-12-25)

## Release

- Phone tag `v1.17.0`: `pocket-agent.apk`, 4,905,421 bytes, sha256 `ee35f1dfbab2dcaedd90c2bd20c8c728991f49f1c1da47f79ec17b05e81ff511`, versionCode 29, versionName 1.17.0, signer `CN=Pocket CI`.
- Desktop unchanged: `desktop-v0.7.0`.
- CI: Android build run 51785875392 success; Desktop build run 51784800177 success (main commit 92d521f).
- Unit tests: new guard tests in `RealImagesTest.kt` pass. Local full run had one unrelated timing flake in `TeamTest`; the focused rerun of `RealImagesTest` passed and CI passed on rerun.

## 1. Live picture question (release v1.17.0)

- Picture: `receipt.jpg` (47,349 bytes), shared into Rook with `shared-proof.txt` from the system Files app.
- Asked in Normal chat: "what is in this picture".
- Real log lines (`vision_live.log`):
  - `RookVision: VISION_REQUEST provider=gemini model=gemini-3.5-flash-lite images=1 mime=image/jpeg bytes~=35739 question=TOOL RESULT (read_image {"name":"receipt.jpg","question":"What is in this picture?"}):`
  - `RookVision: VISION_RESPONSE provider=gemini model=gemini-3.5-flash-lite answer=The picture shows a wooden table with two stacks of white paper, one in the foreground and one further back, with some areas of the image softly blurred.`
- Screenshot: `06_live_picture_answer.png`. The answer matches the real picture (wooden table, white papers in front and back, soft blur).

## 2. Forced failure (bad key test build)

- Built a debug test APK with `GOOGLE_GEMINI_API_KEY=bad-test-key` and `ROOK_VISION_FORCE_FAILURE=true`.
- Attached `receipt.jpg` and asked "what is in this picture".
- Chat showed: `I could not read that image. Gemini error 400: API key not valid. Please pass a valid API key. No image-capable fallback is available.`
- No crash, no invented answer. Screenshot: `03_forced_failure.png`.

## 3. Abliterated hash proof

Baseline taken in Abliterated mode after a clean install and clearing app data. Then, in Abliterated, asked a picture question (receipt.jpg) and shared `share-test.txt` by an explicit SEND intent with Rook's FileProvider read grant, staying inside the app. Then exited Abliterated.

| Item | Before | During (after question + share) | After exit |
| --- | --- | --- | --- |
| `databases/fixer_memory.db` | `5a5d4d1364add755990675cc21d7cc7bf3a2156a38dadb24b51266754e105057` | same | same |
| `databases/fixer_memory.db-journal` | `e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855` | same | same |
| `Documents/share-test.txt` | `99ebe982891607151a852fef0ad5969d49cb1664091c9dc55aa56a15ed48dd9c` | same | same |
| Sync store `files/sync/*` | none (`files/sync` did not exist) | none | none |

`diff` of `hashes_abl_before.txt` vs `hashes_abl_during.txt` and vs `hashes_abl_after_exit.txt` was empty (MATCH). After exit, the temp folder `cache/incognito_files` did not exist. Screenshots: `08_abliterated_question.png`, `09_abliterated_share.png`, `10_after_exit_abliterated.png`.

Note: leaving Rook to use another app ends the Abliterated session by design, so the share inside Abliterated was delivered with an explicit SEND intent to the running activity. A share sent from the system Files app while Rook was in Abliterated opens a fresh Normal session because the Abliterated session was already wiped when Rook went to the background.

## 4. Real share into Rook (system Files app UI)

- Opened the system Files app (DocumentsUI) Downloads folder.
- Long-pressed `receipt.jpg`, selected `shared-proof.txt` too (2 selected), tapped Share, then Rook.
- Rook chat line: `Saved 2 files to Files. receipt.jpg, shared-proof.txt`, with both files attached.
- Files screen listed both `shared-proof.txt` and `receipt.jpg` with View/Share/Delete.
- Screenshots: `04_share_selected_two_files.png`, `06_live_picture_answer.png` (chat line visible), `07_files_after_share.png` (both files listed).

## 5. Small hardening

- Share read time cap: 20 seconds (`withTimeoutOrNull` + `runInterruptible` around `readSharedBytes`), plain line "it took too long to read (over 20 seconds)." The 25 MB cap is unchanged.
- Stray files removed from `proof-v1160`: `proof/v1160/.keep`, `proof/tmp.png`, `proof/14_share_into_rook.png`.

## Unverified

- The CONTENT_FILTERED / blank-JPEG guard was tested with a stub response and blank 1x1 image bytes, not against the live NVIDIA endpoint (NVIDIA is not offered as a choice).
- Desktop code was not changed; desktop CI is green, but piece 17 live proofs were run on the phone emulator only.
