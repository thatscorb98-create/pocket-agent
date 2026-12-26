# Piece 33 proof: Rook's own email address (phone 1.32.0 / desktop 0.16.0)

Date: 2026-12-26. Device: Android emulator `emulator-5554`, logical 390x844 (physical 780x1688), Android 15 (API 35). Build: release APK `v1.32.0` from CI run `51982452924` (commit `47431052`), installed on the emulator with the real hardwired `AGENTMAIL_API_KEY` baked by GitHub Actions. No key or token is printed in any log, screenshot, proof file or reply.

## Version and backup

- Backup branch `backup-before-p33-own-address` created first at `7a797f450a7c2080f6287fb37c976bae10265e23`.
- Phone `1.32.0`, versionCode `51`. Desktop `0.16.0`.
- Release APK `pocket-agent.apk` on `v1.32.0`: **5,191,029 bytes**, sha256 **`8a34c50629947fb9a0037f214ef6d2876fa93e72698d745226a28a3f49d6e35f`**.
- CI: Android run **`51982452924`** success on `47431052` (final source); Desktop run **`51984257642`** success on `e7064e64` (contains final `47431052` desktop code). Earlier run `51979697437` succeeded before the 403 fallback fix and is superseded.

## Live proof steps (390x844, real key)

All screenshots are in `out/v1330/`:

1. **Address card** — `02-address-card.png`. Opened menu > **My email**. The small **My email** card showed **`disturbedfear617@agentmail.to`** and **Copy**; Write an email showed `From: disturbedfear617@agentmail.to`; Inbox showed "No messages yet." UI dump: `disturbedfear617@agentmail.to`, `Copy`, `From: disturbedfear617@agentmail.to`.
2. **Approval card** — `03-approval-card.png`. Entered To `corbinjs98@gmail.com`, Subject `Rook piece 33 live test`, body `Hello Corbin, this is Rook own email live proof for piece 33.` and tapped **Review draft**. The card title was `Send this email?` and its message showed:
   - `From: disturbedfear617@agentmail.to`
   - `To: corbinjs98@gmail.com`
   - `Subject: Rook piece 33 live test`
   - the whole body
   - `This email goes out as Corbin, from Rook's own address.`
   - buttons `DENY` and `APPROVE & SEND`
3. **Sent state** — `04-sent-state.png`. Tapped **APPROVE & SEND**. Screen showed `Sent. Nothing else was sent.` and `Sent / From: disturbedfear617@agentmail.to / To: corbinjs98@gmail.com / Subject: Rook piece 33 live test`; inbox refreshed to "1 message in Rook's inbox." with the sent copy from `Rook <disturbedfear617@agentmail.to>`.
4. **Round trip and received mail** — `05-received-mail.png`. The Gmail account `corbinjs98@gmail.com` received Rook's email and replied to `disturbedfear617@agentmail.to` (Gmail message id `1a2b36bfdb4adfe9`, subject `Re: Rook piece 33 live test`, body `Got it. This is Corbin replying to Rook's own address for piece 33.`). After **Refresh**, Rook's inbox showed "2 messages in Rook's inbox." with the new unread message from `Corbin Sullivan <corbinjs98@gmail.com>`, subject `Re: Rook piece 33 live test`, time `Dec 26, 17:35`. Tapped **Read**; the opened card showed the whole plain text only:
   `From: Corbin Sullivan <corbinjs98@gmail.com> / To: Rook <disturbedfear617@agentmail.to> / Subject: Re: Rook piece 33 live test / Time: Dec 26, 17:35 / Got it. This is Corbin replying to Rook's own address for piece 33.`
   The row changed from unread to read and the button changed to **Marked read**. No HTML or remote images were loaded.
5. **Reopen keeps the same address** — `06-reopen-same-address.png`. Force-stopped and relaunched the app, opened **My email**: same card **`disturbedfear617@agentmail.to`**, same 2 messages in Rook's inbox.
6. **Reinstall keeps the same address and makes no second inbox** — `07-reinstall-same-address.png`. Uninstalled the app and installed the same APK again (fresh local data). Opened **My email**: same card **`disturbedfear617@agentmail.to`**, same 2 messages. No new inbox was created.
7. **Abliterated email off** — `08-abliterated-email-off.png`. Switched to **Abliterated** in the app and opened **My email**. The screen showed only `My email`, **`Email: off`**, and `Abliterated mode: email is off. Rook has no address here, creates no inbox, reads no mail and sends nothing.` No address, inbox list, Write card or Copy button was shown. Code returns before any API or file write in Abliterated.
8. **Real API inbox list and messages** — sanitized workflow output in `out/v1330/api-inbox-list.txt` and `out/v1330/api-create.txt` (run `51982187005` attempt 2, and diagnostic run `51981978242`; key never printed). The real `GET /v0/inboxes?limit=100` and `GET /v0/inboxes` both returned HTTP 200 with **3** inboxes:
   - `disturbedfear617@agentmail.to` — display name `Rook`, `client_id: rook-own-inbox-v1`, created `2026-12-26T17:23:11.986Z` (Rook's one inbox)
   - `rivetbot@agentmail.to` — display name `Rivet`, created `2026-12-12T11:02:53.859Z` (existing, untouched)
   - `localreachworkshop@agentmail.to` — display name `AgentMail`, created `2026-11-29T17:17:04.182Z` (existing, untouched)
   `own matches 1`. The messages endpoint for Rook's inbox returned HTTP 200 with **2** messages: the received Gmail reply (`from: Corbin Sullivan <corbinjs98@gmail.com>`, `labels: ["received","read"]`) and the sent copy (`from: Rook <disturbedfear617@agentmail.to>`, `labels: ["sent"]`). No messages endpoint was called for either existing inbox.

### Fresh-create note (honest)

The first release build launched before the fallback fix and hit AgentMail HTTP **403** `IsTakenError / resource_taken / Inbox is taken` when requesting username `rook`; that build showed `Email is not available right now` and created nothing. The fix adds HTTP 403 to the safe retry list and retries once with the same `client_id` and no username. The live inbox `disturbedfear617@agentmail.to` was then created with the real key by CI diagnostic run `51981978242` using the exact fallback create body `{"display_name":"Rook","client_id":"rook-own-inbox-v1"}`; the response is in `out/v1330/api-create.txt`. The final release APK was seen reusing that inbox on update, force-stop/reopen and uninstall/reinstall. The fresh-create-from-zero path in the final APK itself was not re-run because the one inbox already existed; it is covered by `Piece33Test` (username 403 -> fallback success, one create, no duplicate).

## What passed in automated checks

- Phone unit tests: `Piece33Test` + `Piece27Test` 20 tests pass. `Piece33Test` covers create once with `client_id`, ignoring other inboxes, reuse from local, reinstall reuse by `client_id`, list without `client_id` matched by exact display name `Rook`, username 403 retry, Abliterated off with zero HTTP calls and no writes, plain-text only (HTML ignored), approval card contents, 5-per-hour send limit with draft kept, API failure plain line with draft kept, and reserved sync record id. Full Android unit test suite passed inside CI run `51982452924`.
- Desktop `npm test`: 168 tests, 165 pass, 3 skipped (existing live smokes), 0 fail. Desktop build workflow `51984257642` succeeded and publishes `desktop-v0.16.0` assets.
- CI Android run `51982452924` succeeded and attached the release APK above.

## What is still unverified and why

- **Desktop runtime**: no Windows/Electron environment in this VM. Desktop changes were verified by unit tests and the Windows CI build only; the Settings **My email** card and desktop inbox/approval flow were not clicked live.
- **LRW live approval card**: LRW `lrw_save_draft` storing `from` and the LRW approval card showing From + goes-out-as-Corbin are covered by unit tests (`Piece27Test`, `Piece33Test`, desktop tests), not by a live screenshot.
- **Delete and rate limit live**: the Delete confirm dialog and the 5-per-hour limit were verified by code/tests only; they were not exercised against the live inbox (no test message was deleted, and only one real email was sent so the limit was not reached).
- **Fresh inbox creation in the final APK**: see the fresh-create note above; live creation used the same API body via CI diagnostic, and the final APK was seen reusing it.
