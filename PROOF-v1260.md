# Piece 27 proof: Local Reach Workshop money and memory (phone 1.26.0 / desktop 0.11.0)

## Git and CI
- Backup branch `backup-before-p27-lrw-money` at `8dbeb902b902f9cbd91d5bfcff9a39ff005ac47e` (main tip at start).
- Final docs/proof commit: `88fde4ee2868a63898cf3004fb88127205c69812`. Code commit before proof docs: `bd7849b89fb6f6e341fa25e056276e4c1422a0a4`. Prompt docs added in `4eda70e2d5cb85a8064f635a7d41bd0fd81f7a69`.
- Final Android CI run `51922274949` on `88fde4ee`: success (unit tests, release APK built, APK attached to `v1.26.0`, secret presence checks passed).
- Earlier Android runs: `51921644861` on `8134b792` success; `51919853712` on `bd7849b8` success (the APK from this run was installed for the live emulator proof: 5,034,417 bytes, sha256 `4dd531b208442cd72e94b871ff77bb63c1c15c1b07dc32c1690e00141e27bdfd`); `51918239875` on `4a7c3dd9` success.
- Desktop CI run `51917147644` on `d887bebb` success; built desktop 0.11.0 and attached assets to `desktop-v0.11.0`.
- Release tag repo mismatch: `thatscorb98-create/local-reach-leads` returned 404, so LRW reads `thatscorb98-create/local-reach-workshop` (website $349, review replies $99, social $199/month, design $149, Cleveland and northeast Ohio).

## Release assets
| File | Bytes | SHA-256 |
| --- | ---: | --- |
| `pocket-agent.apk` (v1.26.0, versionCode 45, final attached build run `51922274949`) | 5,034,417 | `1a1c60fd6760aef690b0860ec776f8ac71f90ad25d0bed2a1d5592fe83c508ab` |
| `Rook-Setup-0.11.0.exe` | 87,935,452 | `0347034f0c80b526786342221c610719db15b9726f81dc88fee3ea1c84bd2c11` |
| `Rook-0.11.0-win.zip` | 121,790,453 | `65411bedf131d919d952706297d3c9ccb1301a13715ecf74d2ed76b81a3b11b8` |

## Live proof on the release APK (Android emulator, 390x844 logical screen)
Installed the `bd7849b8` build (5,034,417 bytes, sha256 `4dd531b2...`; code identical to final build, only later proof-doc commits differ), cleared app data, set daily time from 09:00 to 07:00, then returned to chat. Auto-start fired on its own with the line: "Local Reach Workshop started on its own: the daily run at 07:00 was due."

Run steps and results (real keys, Normal mode, nothing approved/sent):
- Real Tavily searches ran: Cleveland auto repair searches -> Found 6 results (twice).
- Three real Cleveland leads saved:
  1. Westside Tire And Auto Repair, 12715 Lorain Ave, Cleveland, OH 44111, phone (216) 417-4614, https://westside-tire-and-auto-repair-cleveland.localtireshops.net - directory placeholder site.
  2. 2 Kings Automotive, 1875 Haldane Road, Cleveland, OH 44112, phone (216) 862-4076, https://www.1clickautomobile.com/auto_services/oh_cleveland_auto_services.shtml - directory listing only.
  3. Benson Truck & Auto, 3345 W 67th Pl, Cleveland, OH 44102, phone +1 216-281-8000, https://autorepair-usa.nears.me/business/united-states/ohio/cleveland-3/benson-truck-auto-cleveland-oh - directory listing only.
- Demo built: `lrw-demo-westside-tire-and-auto-repair.html`, title "Westside Tire And Auto Repair - Website in Cleveland". Opened in the in-chat browser card: step "Demo page opened in the browser card" and card "Rook is browsing: file:" with the demo visible.
- Draft saved for approval: to "no email yet" (no public email in results), subject "New website for Westside Tire And Auto Repair", status pending. Run summary says plainly "Nothing was sent."
- Workspace after run: Earned $0.00, Pending $0.00, Leads 3, Demos 1, Drafts 1; keys live line shows Tavily/Stripe/Stripe webhook/AgentMail present; workflow stored as 9 nodes and 8 links.
- Draft "Approve & send" on a no-email draft refuses and shows the full draft text without sending.

## Live read-only tool checks on the release APK
- `mail_inbox limit 3` returned 2 real messages from Rivet <rivetbot@agentmail.to> in Rook's own inbox; `stripe_list_payments limit 3` returned "No payments found. Earned and pending stay $0.00."
- Stripe approval card live: asked to use `stripe_payment_link` for $349 for a one-page website demo. Card showed "Approval needed", "Create payment link for $349.00: One-page website for local business demo", "Amount: $349.00 USD", "For: One-page website for local business demo", Approve/Deny. Tapped Deny: step cancelled, reply "The payment link creation was denied and cancelled, so no link was created." No link and no charge.
- Abliterated screen: Local Reach Workshop shows "Abliterated mode: Local Reach Workshop is off. Nothing is read or written. Switch to Normal to open the workshop."

## Automated checks
- Phone: `Piece27Test` 12 tests and `Piece26Test` passed locally on final code; full `testDebugUnitTest` passed earlier; final CI run `51922274949` unit tests passed. Covers key masking, Abliterated refusal saving nothing, approval gating, workspace zeros, workflow nodes/links, schedule rules, demo HTML, record sync rules.
- Desktop: `npm test` 126 tests (123 pass, 0 fail, 3 skipped); desktop CI run `51917147644` passed and built `Rook-Setup-0.11.0.exe` and `Rook-0.11.0-win.zip`.
- Keys: presence-only checks in both workflows succeeded; keys are not committed, printed, logged, or stored in files.

## Screenshots in `out/v1260/`
- `phone-workshop-schedule-changed.png`, `phone-autostart-final.png`: schedule change to 07:00 and auto-start line.
- `phone-steps-to-browser-card.png`, `phone-demo-browser-card.png`, `phone-browser-card-and-draft-step.png`: run steps, in-chat browser card with real demo, draft-saved step.
- `phone-summary-nothing-sent-final.png`, `phone-workshop-money-final.png`, `phone-workshop-leads-final.png`, `phone-workshop-draft-final.png`, `phone-workshop-workflow-nodes.png`: summary "Nothing was sent.", money zeros and counts, real leads with URLs, pending draft, 9 nodes/8 links.
- `phone-live-mail-and-stripe-read.png`: real inbox messages and Stripe no payments / $0.00.
- `phone-approval-card-stripe-349.png`, `phone-stripe-approval-denied.png`: Stripe $349 approval card and Deny result.
- `phone-abliterated-lrw-off.png`: Abliterated workshop off message.
- `phone-draft-no-email-not-sent.png`: earlier run no-email draft guard.

## Unverified / not done
- Desktop visual UI and live desktop run were NOT run: no Windows/Electron display with GTK libs in the cloud VM. Desktop tests and CI build pass, but no desktop screenshot or live desktop LRW run was captured.
- AgentMail send approval card and mail draft were not exercised live (no lead had a public email; draft stayed "no email yet" and no mail was sent). Unit tests cover the send approval gate and own-inbox restriction.
- Stripe refund and payment link creation after Approve were not exercised live (deliberately: no charge or link should be made). Only read-only list and Deny path were proven live.
- Auto-start was proven live while the app was open (schedule edit + return to chat). It does not run when the app is closed; cold start with no network was not exercised on-device, only by schedule rules/unit tests.
- Phone screenshots are 780x1688 physical pixels at density 320, which is 390x844 dp logical screen. Video frames from `screenrecord` are the same resolution.

## Needs from Corbin
- Confirm the real business repo: `local-reach-leads` does not exist publicly; piece uses `local-reach-workshop`. Tell Rook if there is a private repo to read instead.
- Real leads found have no public email address in Tavily results; to send outreach, Rook needs a real email address for a lead (or approval to call/use a contact form). The draft waits at "no email yet".
- Desktop visual check needs a Windows run.
- Auto-start while the app is closed would need a real background scheduler (WorkManager/AlarmManager); current schedule checks run only while Rook is open. Say if piece 28 should add background start.
