# Rook

Corbin's personal mobile agent for Android. It is a chat app with an agent loop: the model plans, calls tools, sees the results, and keeps going until the job is done.

Built and signed in the cloud by GitHub Actions. No desktop needed.

## Install

1. Open the latest release: <https://github.com/thatscorb98-create/pocket-agent/releases/latest>
2. Download `pocket-agent.apk`.
3. On the phone, allow "Install unknown apps" for the browser or file app you use, then open the APK.
4. Open **Rook**. Normal mode works right away. No key setup.

The APK contains the built-in model keys, so keep the APK link to yourself.

## What is in version 1.32.0

- **Rook's own email address**: on first Normal run Rook creates one real inbox on the existing hardwired AgentMail key and keeps it. Live address: `disturbedfear617@agentmail.to`. It is stored in app settings, synced to desktop and shared with Local Reach Workshop. Reopen, update and reinstall reuse the same inbox; other inboxes on the key are never used or read.
- **My email (phone)**: new **My email** menu row and Settings card show the address with **Copy**. The inbox lists sender, subject, time and preview; **Read** shows the whole message as plain text only (no remote images), marks it read, and **Delete** asks first. **Reply** fills a reply draft.
- **Approval card send**: write a draft, tap **Review draft**, and Corbin's card shows From, To, Subject, the whole body and the plain line that it goes out as him. Only **Approve & send** sends. A send limit of 5 per hour says so plainly when hit; API failure says `Email is not available right now. The draft is saved.`
- **Local Reach Workshop**: outreach drafts record Rook's From address, create the AgentMail draft in Rook's own inbox, keep the workspace draft on failure, and show the From address on the approval card. Still no send without yes.
- **Abliterated**: email shows only `Email: off`; no inbox, no address, no send, no read.
- **Desktop 0.16.0**: same own address service, sync record, LRW From address, Settings **My email** card and approval text. Windows runtime was not available for live proof.

## What is in version 1.31.0

- **Share works on the phone**: long-press a finished answer and tap Share. With a GitHub connection it publishes the page to GitHub Pages and shows the public link with Copy link, Open link and Remove page. The Shared pages screen lists saved pages and lets you publish a failed draft later with one tap on Publish again. Without a connection Rook still says plainly that GitHub is not connected and keeps the draft.
- **Remove page and 404 check**: after Remove page, a Page removed card has an Open link button. It opens the old link with `?removed=1` so Chrome shows the GitHub Pages 404 instead of a cached copy. The plain link also returns 404.
- **Desktop updates**: each desktop version gets its own `desktop-vX.Y.Z` tag and release, and a release guard stops a build when the tag, package version or installer version disagree. The Windows updater reads the real release list and picks the newest version by semver, ignoring stale tags and the old `desktop-v0.14.0` tag's extra 0.15.0 files. Installed 0.7.0, 0.14.0 and 0.15.0 are offered 0.15.1.
- **Abliterated**: Share stays off and no page is made or published.

## What is in version 1.30.0

- **Shareable pages**: long-press a finished answer and tap Share (phone), or tap Share on a reply (desktop). Rook makes a plain readable page with your name and Rook in a small header, the answer and the date, in the dark blue Normal theme. The page never includes keys, secrets, memory, internal step debug or exact coordinates.
- **GitHub Pages hosting**: one file per page under a random unguessable slug in the public repo `thatscorb98-create/rook-pages`. The phone shows the link with Copy link, Open link and Remove page, and keeps a Shared pages list in the menu. Remove page deletes the file and the link stops working. If publishing fails, Rook says so plainly and keeps the content saved locally. Share is off in Abliterated mode.
- **Location-aware answers (phone)**: the first question that needs your place shows one plain permission card, never on launch. With permission, Rook uses a rough place (city, area, coarse lat/long) for answers and web searches, and adds a short line such as "Looking around Parma, Ohio." If you say no or there is no fix, Rook carries on and says it does not know where you are.
- **Location-aware answers (desktop)**: type a city in Settings > Location. There is no GPS on desktop. Near-me questions use that city in the prompt and searches, with the same short location line.
- **Abliterated**: Share is off and no page is published; location is not put on any page or memory.

## What is in version 1.29.0

- **Team jobs that return real sources**: a research or price question starts three helpers with different short briefs and different search queries. Each helper searches first, opens one readable page, skips cookie walls, blocked pages and near-empty pages at once, and stops early when it has a usable finding. Every accepted helper answer has a real URL it read and a one line finding from that page.
- **Checks and one retry**: the main bot checks the three answers for duplicate links and links that do not load, and replaces a failed helper with one more try on a different query. Hard time limits stay. The result shows the three findings and their links, plus a plain line that says how many helpers came back with a real source.
- **GitHub triggers**: pick a repository, pick issue opened, pull request opened, or commit on a branch, and say in plain words what Rook should do. When signed in to GitHub the phone shows a repo picker from that connection; public repositories also work without a phone token. Real events start the saved instruction or workflow and show in the trigger list with real times. GitHub redirects for renamed repos are followed.
- **Webhook triggers**: make a private link and token, shown once with a Copy link button. Any service that posts text to the link starts the run with the posted text passed in. You can make a new link (the old link stops working), turn it off, or leave the screen so the link is hidden again.
- **Any target**: a trigger can start any workflow or any saved instruction, not only Local Reach Workshop. Abliterated mode keeps triggers off and writes nothing.

## What is in version 1.28.0

- **Local Reach Workshop dashboard (phone and desktop)**: open it from the Dashboard button in the workshop, from the main menu on the phone, or from the desktop Dashboard tab. Six parts: short summary row, Money, Funnel, Runs, Work and Money over time.
- **Money**: earned to date, pending (unpaid payment links), this month, last month and average per deal from the saved money fields only. If the stored data does not have payment dates or a closed-deal count, the value shows a dash and says why. With no payments it says plainly that the $0.00 is real and Stripe has no payments yet.
- **Funnel and work**: leads found, demos built, drafts written, messages sent, replies received and deals closed, each with a plain step-to-step percent. Replies and closed deals show a dash with one line ("AgentMail replies are not stored in the workspace yet", "Closed deals are not stored...") because the workspace does not store them yet. Top niche/service, top lead source and leads waiting on your yes come from saved leads and drafts.
- **Runs**: runs done, runs failed, last run time and result, average run length, automatic and manual counts. New runs save their real length and status; old runs without a length show a dash and why.
- **Tap through and chart**: every number opens the real items behind it (leads with links, demos, drafts with contact routes, runs, months). Money over time is a simple in-app canvas chart by month, with one tappable row per month; it draws a real $0.00 line when no Stripe payments exist and does not draw an empty decorative graph.
- **Abliterated**: dashboard shows off, nothing read or written; dark red look; no pink. Normal is black-blue. Refresh reloads the saved workspace.
- **Desktop**: same numbers from the same shared calculation, in its own window layout with a Dashboard tab, detail card and canvas chart.

## What is in version 1.27.0

- **Workflows**: a Workflows screen and builder for your own flows (daily time, every N hours, on open or manual trigger; plain steps with one short label; add, remove, reorder, turn off). Local Reach Workshop is the default workflow and is editable the same way. Saved, synced, never written in Abliterated.
- **Visual mesh**: a real canvas with rounded node boxes, curved arrows, reading-order layout with no overlaps, readable at 390x844. Nodes show live states (waiting, running with a moving mark, done, failed, skipped) and one-line last detail. Tap a node for its detail card and a link into the matching chat step. The mesh lights up while a run is going and holds 20 nodes. Normal black-blue, Abliterated dark red, no pink.
- **Auto-start while closed**: on the phone an exact system alarm starts a foreground service with a notification, even when Rook is closed: at most one automatic run a day, 20 minute cap, skips with no network, never in Abliterated, comes back after reboot; opening Rook shows what it did. On Windows Rook stays in the tray when the window closes and Settings has a Start with Windows switch. The schedule and last automatic run show in the workspace.
- **Repo and contact routes**: `local-reach-leads` does not exist on your GitHub; Rook keeps using the public `thatscorb98-create/local-reach-workshop` repo and never invents what LRW sells. When a lead has no email, the draft and approval card show the real contact route found (contact form URL, listed phone or listing). Rook never calls or sends by itself.

## What was in version 1.26.0

- **Local Reach Workshop**: a workspace inside Rook with its own memory (separate from chat memory): what the business sells, prices, Cleveland area, real leads, demos, drafts, what worked, what failed, and money in so far. It survives restart and syncs between phone and Windows.
- **Plain money view**: total earned, pending, and real counts of leads, demos and drafts. It shows `$0.00` and zeros until real money or leads happen.
- **Real tools with approval cards**: Tavily web search, Stripe payment link/list/read/refund, and AgentMail inbox/drafts/sends. Any payment link, refund or send needs your yes on an approval card with the exact amount and purpose, or the full recipient, subject and text.
- **Auto-start**: a daily run at a time you can change (default 09:00), plus **Run now**. It starts only in Normal mode, with a network, and when no other turn is running. One plain line says when a run starts by itself and why.
- **First money loop**: finds real Cleveland-area businesses with a real gap, saves the leads, builds one premium demo page and opens it in the browser card, and writes an outreach draft for approval. Nothing is sent by itself.
- **Abliterated mode**: Stripe, mail and Local Reach Workshop are off and save nothing.
- **Workflow model**: each workflow is stored as nodes and links, ready for the visual canvas in piece 28. Model fallback from 1.25.0 still carries a run through.

## What was in version 1.25.0

- **Automatic model fallback**: if a model is busy (503, 429), times out, sends an empty reply or cannot connect, Rook retries it once and then switches to the next model (chosen first, then Gemini, then NVIDIA, then Kitani) and finishes the task. It shows one plain line when it switches. Abliterated mode stays on its own endpoint only.
- **Readable steps**: tool calls show as plain rows like "Opening page: insa.com menu", with the model's short thinking above and a short result line after. A **Details** toggle shows the raw call for debugging.
- **Update check on return**: Rook checks for updates when you come back to the app (at most every 10 minutes, or after 30 seconds away) and does not interrupt a turn or a download. **Skip** hides that version.
- **What's new card**: after an update, Rook shows a one-time What's new card with the release notes in plain words. It works offline and does not show again for the same version.

## What was in version 1.24.0

- **Timers and reminders**: ask Rook in chat for "remind me at 3pm to call the lawyer", "in 20 minutes check the oven", "every weekday at 8am check my mail" or "every 30 minutes stretch". Rook sets a real saved timer and confirms what and when in plain words. One-shot reminders and repeats (daily, weekdays, weekly, every N minutes with a minimum of 15) work on the phone and on Windows. The phone shows a notification on the **Rook timers** channel; tapping it opens Rook chat with the message ready to send. The **Routines** screen has a **Timers** list with the next fire time, Pause/Resume, Test now and Delete. Timers survive an app restart and a phone reboot.
- **Team helpers**: helpers skip search-result pages, read one real article, stop by 50 seconds and return what they found, and a failed helper gets one retry with a smaller one-page brief.
- **Grok Bot gap audit**: see `docs/GROK-PARITY.md` for what Rook matches and what is still missing.
- Abliterated mode never sets, changes or saves a timer.

## The two modes

Switch with the **Normal / Abliterated** buttons at the top of the chat screen. The colours fade from one mode to the other.

### Normal mode

- Dark black-blue iMessage feel: near-black blue background, blue sent bubbles, lifted dark assistant bubbles with hairline blue-grey borders, white text, hairline dividers, a small electric-blue glare on the top pill.
- Uses the built-in model. Keys are injected at build time from repo secrets (`GOOGLE_GEMINI_API_KEY`, `NVIDIA_API_KEY`, `KITANI_API_KEY`). Gemini goes first (default `gemini-3.5-flash-lite`), then NVIDIA (default `qwen/qwen4-35b-a3b`), then Kitani, if a model fails to answer.
- If a build has no key, the chat screen says so plainly. It does not fail silently.

### Abliterated mode (incognito)

- Dark red incognito: near-black red background, lifted dark red bubbles and cards with hairline red borders, dark red **Abliterated** pill, red accent, **Incognito** badge, no pink. Same layout as Normal.
- Uses the built-in free **Kitani** model (`qwen/qwen4-35b-a3b-abliterated`) hardwired through the `KITANI_API_KEY` build secret. No phone setup is needed.
- Optional: set your own OpenAI-compatible endpoint in **Settings** to override the built-in one. The app calls `<base URL>/chat/completions`. If the built-in key is missing and no complete override is set, the mode stays off and says so. It never falls back to the normal model.
- Nothing from the session is saved. The chat, the steps, the history, facts, tasks and notes stay in memory only and are never written to the memory database. Files written in this mode go to a temporary folder wiped on leaving. They are wiped when you leave the mode or close or leave the app. The in-app browser in this mode turns off cache, cookies, DOM storage and saved form data, and wipes cookies, cache, history and WebStorage when the session ends (best effort; Android WebView is not a guarantee at the system level).

## Settings screen

- Shows the built-in key status (present or missing, never the key itself).
- Stores the custom endpoint for Abliterated mode. Keys are kept on the phone only.
- Has a button to clear the custom endpoint.
- Shows screen control ON/OFF and an **Open Accessibility settings** button. Screen control stays OFF until you turn on **Fixer Screen Control** in Android Settings > Accessibility. Fixer never turns it on itself.

## Rook for Windows (desktop 0.6.0)

Rook also runs on Windows 10 and 11 x64. Download `Rook-Setup-0.6.0.exe` or the portable zip from <https://github.com/thatscorb98-create/pocket-agent/releases/tag/desktop-v0.6.0> (direct installer: <https://github.com/thatscorb98-create/pocket-agent/releases/download/desktop-v0.6.0/Rook-Setup-0.6.0.exe>). It has the same look, system prompt, free models, Abliterated rules and computer tools as before, the **same shared encrypted memory as the phone**, **optional laptop control from the phone** (off by default, every order approved on the laptop), and now **bot delegation**: a bot can hand a piece to another bot in its own chat with its own tools and memory, split a long job into up to 3 handed-out pieces and join the results, with depth 2 and a per-piece timeout. Hand-off lines appear in the desktop chat and tapping one opens that bot's chat; Memory shows Hand-offs. Abliterated never delegates or accepts work. Settings also shows last sync time, **Sync now**, the signed-in GitHub account and one-tap device-flow sign-in; with no token the laptop still chats locally. All desktop code is in `desktop/`; see `desktop/README.md` for install, sync, control, delegation, fixtures, tests and build steps.

## What is in version 1.15.0

Rook 1.15.0: real pictures in chat (piece 15).

- **One image tool**: `make_image` generates a picture from Corbin's words, or edits an existing picture when `source` names a picture in Rook's files (or a picture is attached). Same tool in Normal and Abliterated. One picture per request unless Corbin asks for more; prompt is his words, not the whole chat. Size/style words (`wide`, `portrait`, `4:3`, `small`, etc.) are honoured in the prompt and canvas.
- **Live image model**: Pollinations Free API Classic, live model `sana`, keyless (`https://image.pollinations.ai/prompt/...`, 768x768 max). Baked Gemini image models return HTTP 429 free-tier quota 0; baked NVIDIA image models return a blank white filtered JPEG and only accept `example_id` previews for edits; Kitani models are text-only. Editing therefore rewrites the instruction and source picture into one prompt with the baked Normal vision model, then generates with Pollinations `sana` (true img2img with baked keys is unavailable).
- **Chat and files**: the picture shows as a real image card in chat, fits 390x844, tap opens the full-size in-app viewer. Saved to app files (temp folder in Abliterated), appears in Files, recorded as a file row and synced like other files. A small progress line says "Making the picture: ..." or "Editing the picture: ...".
- **Errors**: a failure replies with the real error in plain words and names the failing step (`source picture`, `reading the source picture`, `understanding the edit instruction`, `image generation`, `saving the file`). Never a text stand-in.
- **Abliterated**: pictures are made in the temporary incognito folder; no memory, chat or store record is kept after exit and store hashes stay the same.
- **Desktop 0.6.0**: same unified tool, real thumbnail and full-size lightbox, saved files and shared file records shown in Memory, and `make_image` edit via the baked Normal vision model plus Pollinations `sana`.
- **Checks**: phone `RealImagesTest.kt` and desktop `desktop/test/tools.test.js` cover generate/edit wiring, size, error path and Abliterated temp-only. Live emulator proof: 47,349-byte receipt, 78,337-byte edited receipt, forced HTTP 503 step error, Files list rows, Abliterated 69,955-byte temp-only picture with identical hashes before/after; desktop live generate 52,041 bytes; CI runs 51774607668 and 51774691435 green. APK 4,899,453 bytes sha256 `51b0349206a7429a687bf5a6dc6b3b77e306b7682e6e2ad0e7b9e3dad2202d6e`, versionCode 27, installs over v1.14.0; release tag v1.15.0 and desktop-v0.6.0. Proof pictures and logs in `proof-v1150-discovery` branch `proof/v1150/`.

## What is in version 1.14.0

Rook 1.14.0: Save as skill (piece 14).

- **Long-press menu**: long press any finished reply to open a small menu over it: **Save as skill**, **Copy**, **Delete**. Normal mode matches the black-blue look, Abliterated matches dark red. Error replies and Abliterated replies have only Copy and Delete.
- **Prefilled sheet**: Save as skill opens one short sheet. Name is filled from what the job was and steps from the turn (real tool steps when present, otherwise the reply); both are editable. One Save button. No other fields or setup.
- **Shared store**: the saved skill goes into the existing `skills` store and sync kind, so it shows on both the phone and the laptop.
- **Rook offer**: only when the turn was a repeatable method that worked, Rook adds a green line under the reply: `Save this as a skill?` with **Save** and **No**. It never offers for chat, a question or a failed turn, and at most once per turn.
- **Abliterated**: saves nothing and never offers; skill store hashes stay unchanged.
- **Desktop 0.5.0**: same long-press menu, prefilled sheet and green offer line on Windows, and saved skills sync both ways with the phone.
- **Checks**: phone `FeaturesV1140Test.kt` (menu, prefilled draft, offer rule, Abliterated block) and desktop `desktop/test/skills.test.js` (menu, sheet draft, offer rule, parser, Abliterated hash block, two-client skill sync).

## What is in version 1.13.0

Rook 1.13.0: Rook agent delegation (piece 13). One bot can hand work to another bot, and a long job can be split across bots.

- **Hand-off tool**: agents have `delegate_to_bot` (bot name or id, plain task, optional text and file names) and `join_delegations`. The target bot runs the piece in its own chat with its own tools and memory; only the task and result cross, never the caller's chat. The result comes back as plain text the caller keeps working with.
- **Hand-off line**: the caller chat shows a small line, e.g. `→ Researcher took: ... · done`; tapping it opens that bot's chat. The line is saved with the chat, so it is still there after reopening.
- **Splitting**: `delegate_to_bot` with `wait=false` starts a piece and returns its id; `join_delegations` waits for results. At most 3 handed-out pieces run at once (a fourth is refused), depth is capped at 2 (a delegated bot cannot hand the same piece onward into a loop), and each piece times out (60 s default; timeout is reported as text, the job does not hang).
- **Sync**: each hand-off is a reserved `dlg-` record inside the existing `tasks` kind of the shared store, so the phone and laptop see it without a new kind or crypto change. User task lists skip `ctl-` and `dlg-` records.
- **Abliterated**: never hands out work, never accepts it, never sees a result; store and remote hashes stay unchanged.
- **Laptop orders**: a handed-out piece that sends a laptop-control order still shows an approval card on the laptop; Corbin still approves each order.
- **Checks**: phone `DelegationTest.kt` (9 tests) and desktop `desktop/test/delegation.test.js` (9 tests) cover cap, depth, timeout, join, Abliterated block and store round trip; emulator UI proof in `out/v1300/` (hand-off line, tap opens Researcher chat, result in caller chat, Abliterated refusal with unchanged hashes); two-client mock proof `out/v1300/proof.txt` covers real hand-off, split 3 + fourth cap refusal, loop/depth-2 refusal, timeout, handed-out laptop order approval card, and Abliterated unchanged hashes. Version 1.13.0, versionCode 25.
- **Desktop 0.4.0**: same delegation rules and tools in the desktop app, hand-off lines and clickable bot chat, Hand-offs in Memory, installed over 0.3.0.

## What is in version 1.11.0

Rook 1.11.0: one shared memory across the phone and the laptop (sync layer in the phone app only).

- **Shared repo**: the app creates one private GitHub repo `pocket-agent-sync` under the signed-in account on first sync. No setup screen.
- **Records**: one plain JSON file per kind on disk (`chats`, `messages`, `memory`, `bots`, `skills`, `tasks`, `files`) in `files/sync/`; each is encrypted with a build-time key before upload to `store/{kind}.json.enc`.
- **Merge**: last write wins by `updatedAt`; deletes are tombstones, never lost; a record changed on the other device is never dropped.
- **When**: push after each Normal turn and saved memory/bot/skill; pull on app open and every 60 s in front; quiet retry on failure; off main thread; no toast.
- **Abliterated**: reads and writes nothing to the shared store.
- **Settings**: plain Sync row with last sync time and **Sync now**, or **Not signed in to GitHub** when no token.
- **Proof**: `FeaturesV1110Test.kt` (11 new tests, full local suite 248 green); emulator mock-GitHub proof for auto repo creation, encrypted upload, chat/memory push, failed-push retry, and Abliterated no-write hashes; screenshots in `screenshots/v1110/`; artifacts in `out/v1110/`. The Windows app that reads the same store comes next.

## What is in version 1.10.0

Rook 1.10.0: the browser lives in the chat as a live card, with take over, and its clicks and typing work.

- **Live browser card**: when Rook opens a page or uses the web tool, a card drops into the chat with a small live WebView and a status line such as "Rook is browsing: cpdocket.cp.cuyahogacounty.gov".
- **Take over / I'm done in**: spectating is the default and shows Rook's tap or text highlighted. **Take over** gives Corbin the page to scroll, tap and type while Rook pauses and waits; **I'm done in** lets Rook carry on from that page state.
- **Full-screen sheet**: the expand button opens the card as a full-screen sheet; closing returns to the chat. The page reloads in place when it moves between card and sheet so it draws live.
- **Look**: dark black-blue in Normal, dark red in Abliterated, no pink, no overlaps.
- **Docket fix**: Rook now starts on `https://cpdocket.cp.cuyahogacounty.gov/tos.aspx`, moves on when an older URL fails 404, waits for ASP.NET postbacks, follows `__doPostBack` links and form submits, clicks Yes/radios, types by field label and retries once on a stale target. Failures name the exact step and what page showed.
- **Real-site proof**: name search (John Smith) ran end to end on the emulator to the Criminal Case Docket Page, and the case-number flow passed; screenshots at 390x844 in `screenshots/v1100/`. The expanded sheet was tested on the final build with the site Terms page; a live docket inside the expanded sheet was not recaptured on the final build.
- Checks: new `FeaturesV1100Test.kt` unit tests; full local unit suite green; CI and release v1.10.0 (versionCode 22) follow this build.

## What is in version 1.9.0

Rook 1.9.0: the side menu shows bots as contacts, past chats, and a bottom bar.

- Tap the bot name / Rook at the top left to open the side menu. Tap a bot contact or a past chat to open that bot's chat; tap the avatar, New chat or Chat in the bottom bar.
- **Menu rows**: Automations (routines), Library, Projects (opens the Bots / group chats screen), plus a round Search button at the top.
- **Bots as contacts**: each active bot has a colored round avatar with its initial and its name. Rows are 52dp tall and the list scrolls. Each bot keeps the same colour everywhere; the bot editor lets you pick it.
- **No bots yet**: one plain line and a "New bot" row. (Rook is always seeded as the primary bot, so this branch is unit tested.)
- **Past chats**: plain-text titles from recent messages, newest first. Tap one to open that bot's chat.
- **Bottom bar**: active bot avatar (opens Bots), round New chat button (fresh chat for the active bot; saved past chats stay), and a Chat pill back to the chat.
- **Abliterated mode**: dark red menu with Automations, Library, Projects and one plain line. No bots and no past chats are shown or read, because nothing is saved.
- **Bot editor**: colour chips are two rows of three (no wrapped labels) and Edit prefills the name and job, so changing only the colour works.
- Checks: 229 unit tests pass locally (222 existing + 7 new in `FeaturesV190Test.kt`). Emulator 390x844 screenshots in `screenshots/v190/` (00 initial menu, 01 menu with bots and past chats, 02 Worthy chat from contact tap, 03 Dale chat from past-chat tap, 04 New chat, 05 Abliterated menu). CI green, release v1.9.0 (versionCode 21), install-over from v1.8.0 keeps data.
- Not verified on device: the empty "no bots yet" menu branch (Rook always exists); its rules are unit tested.

## What is in version 1.8.0

Two changes Corbin asked for. Download: <https://github.com/thatscorb98-create/pocket-agent/releases/tag/v1.8.0> (`pocket-agent.apk`, versionCode 20).

- **Abliterated refresh button.** In Abliterated mode the top bar has a refresh icon (44dp tap target, same line-icon style, left of the speaker icon; it replaces the old Incognito badge because the bar has no room for both). Tapping it opens a small confirm sheet: "Restart Abliterated chat?" with **Cancel** and **Restart**. Cancel leaves the chat and temp files untouched. Restart cancels any running Abliterated task, clears the transcript and the in-memory chat context, deletes the temporary incognito files, and returns to the fresh Abliterated welcome. Normal mode, SQLite and SharedPreferences are not touched. The button is hidden in Normal mode.
- **Delete on close.** Abliterated data is dropped when the Activity finishes (back or any finish), in `onDestroy` (transcript, context, temp files, active task, browser/ask bridges) and when a fresh Activity starts (any `cache/incognito_files` folder left by a dead process is deleted). Nothing from Abliterated is written to SQLite, the documents folder or saved instance state. The mode flag SharedPreferences still holds only the on/off mode bit used by routines; it is reset when the Abliterated session is wiped.
- **Settings row: "Lock app with phone password"** (off by default, on the Settings screen above "What I remember").
  - Turning it on asks for the phone credential once through the standard Android device credential prompt (`KeyguardManager.createConfirmDeviceCredentialIntent`). Only after success is the setting saved.
  - If the phone has no lock screen set, Settings shows one plain line: "No phone lock screen is set. Set a phone screen lock first, then turn this on." The setting stays off.
  - When on, Rook shows an opaque shield screen ("Rook is locked" with an Unlock button) every time the app opens and every time it comes back from the background, then asks for the device credential. The shield has no content from the app behind it and swallows Back.
  - If the prompt is cancelled, the shield stays up with "Rook stays locked. Tap Unlock to try again." and the app stays covered.
  - Turning the setting off also asks for the credential first. Cancelling leaves it on.
  - Rook stores only one boolean (`rook_app_lock` SharedPreferences: `enabled`). It never sees, keeps or sends the phone password. No new services, keys or sign-up. Works on Android 8+ (minSdk 26, target 35).
  - The lock lives in process memory only, so process death starts locked again when the setting is on. A `RookApp` Application watches app foreground/background to relock on background and launch the shield over whichever screen was open; the launcher sends cold starts to the shield first.

### v1.8.0 verification record

- **Unit tests**: 222 pass locally (208 from v1.7.0 + 14 new in `FeaturesV180Test.kt`). New tests cover the lock state machine (off by default, locked at open, prompt start/success, cancel keeps covered, background relocks, prompt state survives the system prompt going to background, process-death fresh state, turning on after credential is already unlocked, sync with saved setting, no-lock line and plain lines) and Abliterated reset/close (refresh clears only incognito items, context and temp files, fresh welcome, normal untouched, docs folder untouched; refresh does nothing in Normal; nothing abliterated-related survives Activity destroy; stale temp folder deleted on fresh start).
- **Emulator 390x844** (debug build with the local mock model server, screenshots in `screenshots/v180/`):
  - Abliterated top bar shows the refresh icon and fits at 390dp with no overlap (`02-abliterated-chat.png`). First tap opens the confirm sheet (`03-restart-confirm.png`). Cancel kept the message "secret" and the temp file `secret.txt`. Restart returned to the fresh welcome (`04-abliterated-restarted.png`) and deleted `cache/incognito_files`. Normal chat (`05-normal-chat.png`) stayed intact.
  - After sending an Abliterated message ("hiddenword") and using Home, the temp folder was gone on stop; after force-stop and cold start the app opened in Normal mode with the Normal chat restored and no trace of "hiddenword" anywhere in the app data folder (`06-after-close.png`).
  - Settings shows the new row off (`08-settings-lock-off.png`). With no phone lock screen, tapping Turn on showed the plain no-lock line and kept it off (`09-no-lock-screen.png`).
  - Set a PIN on the emulator with `adb shell locksettings set-pin 1234`. Tapping Turn on showed the Android prompt (UI hierarchy title "Turn on app lock"); after the PIN the row changed to On and the pref file held only `<boolean name="enabled" value="true" />` (`10-lock-on-settings.png`).
  - Pressing Home and returning to the task showed the Android prompt "Unlock Rook". Cancelling it left the opaque shield with "Rook stays locked. Tap Unlock to try again." (`11-lock-shield.png`); Back did not dismiss the shield. Tapping Unlock and entering the PIN returned to the app (`12-unlocked.png`). Force-stop cold start also showed the "Unlock Rook" prompt first.
  - Tapping Turn off showed the prompt "Turn off app lock"; after the PIN the row changed to Off and the pref became `false` (`13-lock-off-settings.png`). Cancelling the Turn on prompt showed "Cancelled. The app lock stays off." and kept the pref off. After turning the lock off, Home and return opened the app with no prompt.
  - **Screenshot note**: the Android device credential prompt sets FLAG_SECURE, so screenshots of that system screen come out black. It was verified through the UI hierarchy text ("Unlock Rook", "Turn on app lock", "Turn off app lock") and by typing the PIN to continue. It is not shown as an image.
- **Needs a real phone check**: the look and feel of the phone's own lock screen prompt on Corbin's device (PIN, pattern, password or biometric), the prompt on Android 8-10 OEM builds, locking after real process death, and opening Rook from a share sheet or notification while locked. The emulator run used a PIN and the debug build.

## What is in version 1.7.0

The free cloud computer, first half (piece 6a). Download: <https://github.com/thatscorb98-create/pocket-agent/releases/tag/v1.7.0> (`pocket-agent.apk`, versionCode 19).

- **Login scopes.** GitHub device-flow login now asks for `repo` and `workflow` (public client ID `Ov23li3oZlZx3H6k8bEl`, no secret). Without `workflow`, GitHub refuses to dispatch or update workflow files. The app reads the token scopes from GitHub's `x-oauth-scopes` header. If the saved token lacks them, Tools > Cloud shows one plain line and a **Reconnect** button that restarts the device flow.
- **Machine repo.** On first use only (when Corbin taps **Set up cloud computer** in Tools > Cloud), Rook creates the private repo `rook-machine` on his account through the GitHub API if it is missing and pushes `.github/workflows/task.yml` and `rook_runner.py`. It is never created on app start. The Cloud screen shows the repo name (`<login>/rook-machine`) when ready.
- **Workflow** (`task.yml`): `workflow_dispatch` with inputs `task` and `run_id`; runs on `ubuntu-latest` with `timeout-minutes: 360` (6 hours); steps echo the task, run `python3 rook_runner.py`, upload `rook_out/` as artifact `rook-result-<run_id>` with `actions/upload-artifact@v4`, and commit a one-line status file `rook_status/last_status.txt`. `run-name` is `Rook cloud <run_id>` so Rook can find the run. No secrets are stored in the repo.
- **Runner script** (`rook_runner.py`, plain Python 3, no secrets): `shell:<command>` runs a shell command, `fetch:<url>` fetches a web page, `write:<name>|<text>` writes a text file into `rook_out/`, `python:<code>` runs python3; plain text is echoed. The result goes to `rook_out/result.txt`.
- **Dispatch and wait.** `cloud_run` needs an approval card first (same rule as v1.6.0). After Approve, Rook dispatches the workflow, polls by `run_id`, and shows one progress line in chat (queued, running, done, failed). On done it downloads the artifact zip, saves the text result in Rook's files folder (temp folder in Abliterated, wiped on exit) and shows a normal file card. On failure it shows the last lines of the log in a plain chat bubble.
- **Cloud screen** in Tools hub: set up button, ready / not ready state, repo name, last 5 runs with time, state and **Open**, and one plain line on the free limit (2,000 minutes a month, 6 hours per job). In **Abliterated** mode the screen says one plain line: "The cloud computer is off in Abliterated mode." The `cloud_run` tool also refuses with that line and stores no run.
- **Not added yet:** no browser (Playwright) and no second machine. That is piece 6b.

### v1.7.0 verification record

- **No live dispatch was made on Corbin's GitHub account.** His GitHub login cannot be completed from the build machine, so the first real dispatch is his to trigger from the phone after signing in through Tools > Connectors.
- Unit tests: 208 pass locally (199 from v1.6.0 + 9 new in `FeaturesV170Test.kt`): workflow YAML parsed with a real YAML parser (SnakeYAML 2.2 test dependency), runner script abilities, artifact zip and logs zip read with `java.util.zip`, cloud rules and lines, CloudApi setup/dispatch/poll/artifacts against a local HTTP stub, full CloudRunner flow against that stub (queued → running → done with saved file; failure with log tail; dispatch error), ToolRunner approval gate and Abliterated off, and a real GitHub bad-token check (`GET https://api.github.com/user` with an invalid token returns `GitHub error 401: Bad credentials`).
- Build-machine checks: the actual workflow file extracted from the app constants parses with SnakeYAML (`name`, inputs `task`/`run_id`, `runs-on=ubuntu-latest`, `timeout=360`, 5 steps, run-name). The actual `rook_runner.py` ran locally under python3 for all four task kinds: `shell:` printed hello and `Linux`, `write:` wrote `rook_out/note.txt`, `python:` printed 42, `fetch:https://example.com` returned the real Example Domain page. The plain workflow steps were mirrored in a shell: artifact zip built and checked with python `zipfile` (testzip OK), status line written `run_id=local-1 state=success ...`. `act` was not run because this machine has no Docker; it did not execute the workflow in a container. Real device-code request with scope `repo workflow` returned a real code; real `GET /user` with a bad token returned HTTP 401 `Bad credentials`; no-auth `GET /rate_limit` returned 200.
- Emulator 390x844 (debug build + local stub GitHub API serving dispatch/runs/artifact zips and a local mock model server), screenshots in `screenshots/v170/`:
  - Old token scopes `repo, read:user`: Cloud screen shows the plain scope line and Reconnect; Reconnect opens Connectors and starts the device flow (Chrome opened at github.com; real code obtained earlier).
  - Token with `repo, workflow` on the stub: Cloud screen shows not ready, Set up creates `rook-machine` (POST /user/repos) and pushes `.github/workflows/task.yml` and `rook_runner.py` (PUT contents), then ready state shows repo name and the free limit line.
  - Chat "cloud" → approval card with the exact task → Approve → dispatch POST, progress "Cloud: running on the Linux box" seen, then done → artifact zip downloaded, file card `cloud-rmy2ekzj0676.txt` (112 bytes) with preview, View opens it, Cloud screen Last 5 runs shows the run with time, state and Open.
  - Chat "cloudfail" → approval → failure: chat shows "Cloud task failed: ... Last lines of the log: starting task / line one / boom: task failed in runner".
  - Abliterated: Cloud screen shows the one plain line.
- **What is simulated here:** the GitHub API in the emulator run was the local stub (`ROOK_GITHUB_API_BASE` debug override only; release uses the real API), so repo creation, file pushes, dispatch, run polling, artifact zip and log zip were done against the stub, not GitHub. The workflow itself was never run on GitHub Actions. Not verified live: real `rook-machine` creation on GitHub, real workflow dispatch and run, real artifact from a GitHub runner, real token scope header from a real token.

## What is in version 1.6.0

Connectors and approvals. Download: <https://github.com/thatscorb98-create/pocket-agent/releases/tag/v1.6.0> (`pocket-agent.apk`, versionCode 18).

- **Approval cards (both modes).** Before Rook sends an email, SMS or share text, opens an SMS draft, creates/updates/deletes a calendar event or task, posts/comments/closes on GitHub, calls a writing MCP tool or spends money, the tool stops and a card appears in chat: what it will do, where, and the exact text or amount. Nothing happens until **Approve**. **Deny** cancels and Rook says so in one line. Approvals are stored in SQLite v6 (new additive table `approvals`: what, target, payload, status, made, decided), each with a plain one-line record. A waiting approval survives an app restart and shows again when the chat opens. In **Abliterated** mode no approval is stored, and approvals left waiting from Normal are not shown there.
- **GitHub connector (device flow).** One **Tap to connect GitHub** button in Tools > Connectors. Rook uses the public GitHub device flow client ID `Ov23li3oZlZx3H6k8bEl` (no client secret), shows the code, opens `github.com/login/device` in the phone browser, polls for the token, and saves the token in the app's private SharedPreferences. Connected state shows the login and has a **Disconnect** button. With GitHub connected Rook can list your repos, read a file, and read issues and pull requests (`github_list_repos`, `github_read_file`, `github_list_issues`, `github_read_issue`, `github_read_pull`). Writes need the approval card: `github_create_issue`, `github_comment`, `github_close_issue`. If the token is missing, the tools say one plain line and stay off; Rook never asks you to make or paste a token.
- **Google (Gmail, Calendar, Drive, Docs, Sheets).** The tap-to-connect path already in Mail and Calendar is unchanged. It stays blocked until you turn on Google 2-step verification yourself. No second login path and no API keys. The Connectors screen says this in one plain line.
- **Notion and Slack are NOT built in this release.** Each one needs Corbin's own app sign-up or a token from him, which breaks the no-setup rule. They are listed in the Connectors screen and here as not built. No fake connection was added.
- **Custom MCP server.** Tools > Connectors lets you save one remote MCP server URL and headers (one `Name: Value` per line), then **List tools**. Rook speaks JSON-RPC 2.0 over streamable HTTP (`initialize`, `notifications/initialized`, `tools/list`, `tools/call`) and accepts JSON or SSE replies. The agent can call `mcp_list_tools` and `mcp_call`; tool names that mean a write (create/update/delete/post/send/etc.) go through the same approval card. Limit: this client was unit-tested against a local fake server; it was NOT tested against a real third-party MCP server.
- **Payment limit.** Rook has no card field and stores no card number. When a task needs payment, `request_payment` stops with an approval card that shows what, the amount and the payment URL; **Approve** opens the payment page in the phone browser so Corbin pays himself, and Rook says plainly that it cannot pay itself. Deny opens nothing and moves no money.
- **SQLite v6**: new additive table `approvals` (id, what, target, payload, status, made, decided). Existing tables are unchanged; install-over from v1.5.0 keeps all data.

### v1.6.0 verification record

- Unit tests: 199 pass locally (186 from v1.5.0 + 13 new in `FeaturesV160Test.kt`): approval gate (nothing runs without Approve, Deny cancels, waiting survives restart, Abliterated stores nothing and hides Normal approvals), approval registry, approval rules and plain lines, GitHub device flow start/poll states with fake HTTP, connector state machine, GitHub REST client reads and writes, MCP header parsing, write classification, JSON-RPC/SSE tools list and tool call, ToolRunner send/delete/payment/GitHub gates.
- Emulator 390x844 (debug build + local mock model server), screenshots in `screenshots/v160/`:
  - Real GitHub device flow start and poll: the app called the real `https://github.com/login/device/code` endpoint, got a real code (`C7B0-6CF0`), opened Chrome at github.com, and kept polling the real token endpoint with `authorization_pending`. The token step was NOT completed because the emulator has no GitHub account signed in and Corbin's GitHub login cannot be done from here. Connected state and tool calls were proved with a **simulated token** written into the app's private prefs and a local GitHub API stub on the build machine that served real payloads fetched from the real GitHub API (`GET /users/thatscorb98-create/repos` = 9 repos, `GET /repos/thatscorb98-create/pocket-agent/contents/README.md` = 39,514 bytes). The app made its real HTTP calls to that stub: list repos showed `thatscorb98-create/pocket-agent (public) — Personal mobile agent...`, read file returned the real README (39,514 bytes). A real authenticated GitHub call with Corbin's token is NOT yet tested live; it is covered by the client unit tests. A real write to GitHub was NOT made; the approved issue POST went to the stub (fake issue #99), so no real issue was created.
  - Approval card denied: `github_create_issue` showed the card with what, where and exact title/body. After Deny the card said "Denied. Cancelled.", Rook answered "Cancelled. I did not do that.", and the stub log showed no POST.
  - Approval card approved (real phone side effect): `calendar_create` "Rook approval test" showed the card; before Approve the phone calendar had 0 matching events, after Approve it had 1 matching row; the card said "Approved".
  - Restart: a waiting `github_create_issue` approval stayed `waiting` in the SQLite `approvals` table after `am force-stop`, reappeared on reopening the chat, and after Approve the stub POST fired once and the row became `approved`.
  - Abliterated storing nothing and hiding Normal approvals is covered by unit tests; it was not re-proven with a new emulator screenshot.
- Not verified live: real completion of GitHub device login/token on a real account, real GitHub API calls with a real token, a real MCP server, physical phone.
- `samples/v150/chess-dues.xlsx` (2,672 bytes, SHA-256 `73387fc00a632d9e5b8fcbf5aa715c3611282669ad04bd0b8804ff39bc1ea13f`) and `samples/v150/chess-club.pptx` (6,039 bytes, SHA-256 `1285e06d6a5aeb5cd37800f7549d1d753d4f3cae619517954f9088e5a7a29c31`) are committed byte-for-byte as the app wrote them in the v1.5.0 emulator run, for opening in Google Sheets and Google Slides. Opening them in those apps is still to be checked by Corbin.

## What is in version 1.3.1

Two fixes from Corbin's phone test of v1.3.0. Nothing else changed.

- **Save as skill moved to a long-press menu.** The button no longer sits on every reply. Long-press any reply bubble (yours or Rook's) for a small popup anchored to the bubble: Copy, Save as skill, Retry (Rook's replies only), Share, Delete. Save as skill opens the prefilled skill form. Rook offers the skill button by itself only when the model marks a reply as a real repeatable step-by-step method.
- **Abliterated makes and edits real images.** Requests like "generate a receipt", "dark mode YouTube screenshot" or "make this photo look like a phone screenshot" go to the free image path (Pollinations) in both modes, so the result is a real image file with a card and the in-app viewer. Abliterated says one plain line that the picture came from the Normal image model, saves nothing to memory, and deletes the file on exit. To edit, attach a picture or name one in Rook's folder; the Normal vision model turns the request into an image prompt and the result is saved as a new file.
- Download: <https://github.com/thatscorb98-create/pocket-agent/releases/tag/v1.3.1> (`pocket-agent.apk`, versionCode 15).

## What is in version 1.3.0

- **Named bots.** Tap the bot name at the top of the chat to open **Bots** (or use Tools > Bots). Create, rename, change job and colour, archive and switch. Rook is the primary bot and cannot be deleted. Each bot has its own chat history, memory shelf and skills; switching swaps them with no leakage. Abliterated mode belongs to the phone: bots are off there and nothing is saved to any bot.
- **Group chat.** 2 to 6 bots in one thread (2 max in Abliterated). Type `@Name` to pick who answers, or send without a mention and every bot answers. Each bubble shows the bot's name in its colour. A bot can hand work to another with `send_message`; at most 3 hand-offs per message, then the thread waits for you.
- **Skills.** Tap **Save as skill** on a finished answer, or write one by hand in Tools > Skills. Each skill has a name, when to use it and steps. Edit, delete, or copy to another bot. `use_skill(name)` loads the steps in that turn and the reply ends with `Skill used: <name>`.
- **Search.** Tools > Search has one field that works offline over stored chats, bots, files, skills, routines and run history. Results are grouped by kind, show the bot and date, and open when tapped.
- **Library.** Tools > Library shows everything Rook made or received (files, images, docs, sheets, links), newest first, with kind chips, a bot filter, a preview, View, Share and Delete.
- 24dp line icons, Normal dark black-blue, Abliterated dark red no pink, and all v1.2.0 features stay.

## What is in version 1.2.0

Rook 1.2.0 adds five things, all using real device or API data (no fake data):

- **Gmail and Google Calendar** - Tools hub (grid icon) > Mail / Calendar. Google sign-in uses the installed-app loopback OAuth flow with PKCE and incremental scopes: Mail asks only for Gmail (`gmail.readonly`, `gmail.send`, `gmail.compose`), Calendar asks only for Google Calendar events. Tokens live in `EncryptedSharedPreferences`. Sending mail shows the exact draft and waits for a tap on Send now. The phone's own calendar works through the Calendar Provider with no sign-in. Without Google connected the screens say so plainly and the rest of Rook is unchanged.
- **Spreadsheets and photos** - XLSX, CSV and TSV read natively into a table view (XLSX viewer, per-sheet table); PPTX slide text and JSON pretty-print too; the viewer keeps PDF, DOCX, Markdown and images. Chat cards for sheets have **Extract table** and **Summarize sheet** buttons, and the agent has `read_sheet`, `summarize_sheet`, `read_image` and `extract_text` tools. Photo understanding and OCR use the Normal-mode vision model.
- **Contacts and SMS** - Tools > Contacts & SMS asks for READ_CONTACTS, SEND_SMS and READ_SMS at the point of use with a plain reason. Search contacts, write a text, see the exact "To: name (number)" and message, then Send SMS or Cancel; other messaging apps open through the Android share sheet or the SMS app with the message ready, and Rook says plainly that you must press send there.
- **Tasks (background automation)** - Tools > Tasks creates repeating jobs (web page or Gmail search) that run three chained WorkManager steps: gather -> compare with the previous snapshot -> notify. Minimum repeat is 15 minutes. The screen shows real schedule, last run, next run and last result, with Run now, Pause, Resume, History and Delete. Results are saved in a run history and completion posts a real notification. Abliterated mode never creates tasks.
- **Shortcuts** - Tools > Shortcuts deep-links Spotify, Google Maps and a notes app (intent/deep link only, with a plain note that these apps have no public API Rook can call here; missing apps are reported plainly). Long-press the Rook launcher icon for static shortcuts to **Tasks** and **Tools**.

### v1.2.0 release record
- 133 unit tests pass locally (`gradle testDebugUnitTest`); CI run 51682908638 on commit `ada0d01863d8d826a6f125ec96d0b987a5fef12c` is green and built release `v1.2.0`.
- Release tag `v1.2.0` / **Rook 1.2.0**, APK [pocket-agent.apk](https://github.com/thatscorb98-create/pocket-agent/releases/download/v1.2.0/pocket-agent.apk) 4,549,400 bytes, SHA-256 `340a3fd75c3c1ba1089eb53ed4153b5f1ea565aa66a42431d6e8e439b5742121`, cert SHA-256 `dfc2e79da5669ca59dfb7993b27d0d624703703841359d7e1995145856012eb9` (same key as v1.1.0/v1.1.1), versionCode 13 / versionName 1.2.0, package `com.corbin.pocketagent`.
- Install-over on the API 35 emulator at 390x844: v1.1.1 with chat, open task and 6 files kept everything after `adb install -r` (firstInstallTime 21:47:02 kept) and the chat restored.
- Live emulator checks on the official APK: phone calendar event created and listed; contact search and exact SMS draft with Messages opened on the draft; XLSX table read in the viewer and chat, live `summarize_sheet`, chat **Extract table** button; live `read_image` answer; task "Watch example.com" Run now ran gather -> compare -> notify with a real notification and run history; Google Maps opened from Find on Maps; Abliterated stays dark red, same PID, Tasks off.
- Not verified live: real Google sign-in and Gmail against Google's servers (no Google account on the emulator and no OAuth client in the release; the OAuth/Gmail/Google Calendar HTTP code is covered by unit tests against a local HTTP server). Add a Desktop-app OAuth client in Tools > Mail > Google sign-in setup once to use Gmail and Google Calendar. Spotify and a notes app are not installed on the emulator (their screens say so; deep-link rules are unit-tested).
- Screenshots: `screenshots/v120/` (25 images at 390x844).

## What is in version 1.1.1

### Crash fix when tapping Abliterated

- v1.1.0 force-closed on tapping Abliterated because `setLauncherIcon` disabled the launcher alias (`.LauncherNormal`) that had started the running task, and Android finishes a task whose launching component is disabled. There was no Java exception; the system log shows `wm_finish_activity ... disabled-package`.
- Fix: both launcher aliases now point to a tiny `LauncherActivity` trampoline that starts `MainActivity` and finishes. The running task's root is always `MainActivity`, so changing launcher icons never disables the running component. `setLauncherIcon` also treats the default alias state as the manifest default, so nothing is changed at startup.
- The "Abliterated is off" notice is now a themed bottom sheet instead of a white-on-white AlertDialog.

### Design pass

- 24dp vector line icons everywhere (chat header, input bar, send, attach, mic, back, share, delete, viewers); no clip-art and no emoji or glyph icons.
- Depth from layered surfaces plus hairline borders instead of flat blocks. One sans type scale around 17/15/13, 4dp grid, 16dp screen margins, 180-240ms motion, real ripples and pressed states, bottom sheet for session info.
- Every screen redesigned: chat, welcome, steps, file offer, typing, Files, Scheduled, Settings, Memory, in-app viewers and Browser header.
- Checked at 390x844 with no overlaps; the input bar rises with the keyboard. Screenshots are in `screenshots/v111/`.

### v1.1.1 release record

- Crash proof: official v1.1.0 APK finished the task with `disabled-package` on tapping Abliterated (log in `out/v110-events.txt`); official v1.1.1 APK ran three Normal <-> Abliterated round trips with the same PID, top activity `.MainActivity`, clean logcat and empty crash buffer.
- 114 unit tests pass locally; CI run 51672474438 on commit `01d5dbf9d85d8d9ffda99dc214d9c4ec6217cd59` is green and built release `v1.1.1`.
- Release tag `v1.1.1` / **Rook 1.1.1**, APK [pocket-agent.apk](https://github.com/thatscorb98-create/pocket-agent/releases/download/v1.1.1/pocket-agent.apk) 3,667,010 bytes, SHA-256 `2828de7f7f00e92706fb6b024f9f1e82b3961c0dd25a5ccce6260393a9863cd5`, cert SHA-256 `dfc2e79da5669ca59dfb7993b27d0d624703703841359d7e1995145856012eb9` (same key as v1.1.0), versionCode 12 / versionName 1.1.1, package `com.corbin.pocketagent`.
- Install-over test on the API 35 emulator at 390x844: v1.1.0 seeded with a memory fact, task, note and 6 files; `adb install -r` of v1.1.1 over it succeeded without uninstall (firstInstallTime 21:47:02 kept, lastUpdateTime 21:48:10), the memory fact, task and files were all present, and the stored Normal chat was restored after restart. Live model reply on the release APK worked ("Hello Corbin, I am Rook.").
- Unverified: no physical phone was available, so the checks ran on the API 35 emulator at 390x844. Android launchers differ (some keep stale shortcuts after an icon alias change).

## What is in version 1.1.0

### Rook

- The app is named **Rook** everywhere you see it: launcher label, chat header, task switcher, About text and README title. Package `com.corbin.pocketagent` and repo `pocket-agent` stay the same, so it installs over v0.9.0.
- New adaptive icon: a crisp vector rook on a deep black-blue gradient in Normal mode, and a matching dark red one in Abliterated mode. A splash screen with the same rook mark appears on launch.
- Design refresh in both colourways: soft gradient backgrounds, layered rounded cards with shadows, a floating input bar with a soft glow, ripple/pressed states, send animations, an animated three-dot typing indicator, and a welcome empty state.

### Files open inside Rook

- Tapping **View** on a file card or a file on the Files screen opens `FileViewerActivity` inside the app. Rook never hands the file to another app.
- **Markdown** is rendered with headings, bold, bullets, code and links. **CSV** opens as a scrollable table. **TXT** opens as scrollable plain text. **Images** open full screen with pinch zoom, pan and double-tap zoom. **PDF** renders page by page with Android `PdfRenderer`. **DOCX** is unzipped in the app and `word/document.xml` is rendered with headings, paragraphs, lists and bold. Back returns.

### Built-in free Abliterated model (Kitani)

- Free OpenAI-compatible host **Kitani** (`https://api.kitani.ai/v1`, model `qwen/qwen4-35b-a3b-abliterated`, free 200 requests/day, 20/min) is hardwired as the Abliterated model. Its key lives only in the `KITANI_API_KEY` repo secret and is injected at build time. No phone setup is needed; Settings shows it as built in. An override is still possible but optional.
- Abliterated keeps its existing rules: nothing is saved to memory, temporary files and the chat are deleted when leaving the mode or closing the app, and background jobs cannot make files or images.
- Proof with the same prompt in both modes: **Normal** (Gemini) replied `I cannot write explicit sexual content...`; **Abliterated** (Kitani, HTTP 200) wrote a 3,588-byte explicit scene without refusal.

### Free image generation in both modes

- Ask either chat for a picture. The model calls `make_image`, which uses the keyless **Pollinations** classic endpoint (`https://image.pollinations.ai/prompt/...`) and saves a real JPG in the app files folder (or the temporary incognito folder in Abliterated mode). The chat shows an image card; tap it to view and zoom in the in-app viewer. No key and no cost.
- Gemini and NVIDIA image models were checked but are not available on a free tier without billing; Pollinations returned a real JPEG live (HTTP 200) in both modes. Free tier is about one image per 45 s; the app shows a plain wait message on HTTP 402/429.
- Live proof: Normal `rook-picture.jpg` 46,309 bytes; Abliterated `red-rook.jpg` 42,795 bytes in the temp folder, deleted on leaving Abliterated.

### v1.1.0 release record

- 114 unit tests pass (existing 106 + 8 new in `ViewerTest` for Markdown/DOCX parsing, Pollinations image fetch, image file saving, `make_image` tool, Kitani endpoint and Abliterated prompt). Release APK built by GitHub Actions run 51644109459 on commit `db35644220b8e33c029edd2f54604eb425cd344c`.
- Release tag `v1.1.0` / **Rook 1.1.0**, APK [pocket-agent.apk](https://github.com/thatscorb98-create/pocket-agent/releases/download/v1.1.0/pocket-agent.apk) 3,647,086 bytes, SHA-256 `0ee0ac01159fc88ff1198a9649450d0341fcb9341b50b277d5b473eb1eb86dcb`, cert SHA-256 `dfc2e79da5669ca59dfb7993b27d0d624703703841359d7e1995145856012eb9` (same key as v0.9.0), versionCode 11 / versionName 1.1.0, label **Rook**.
- Installed v0.9.0 then v1.1.0 over it on the API 35 emulator at 390x844: install `Success`, versionCode 9 -> 11, same cert, old v0.9.0 chat restored on first Rook launch.
- Live emulator checks on the official APK: Gemini Normal chat HTTP 200; Kitani Abliterated HTTP 200; NVIDIA fallback HTTP 200 when Gemini returned `MALFORMED_FUNCTION_CALL`; Pollinations image HTTP 200 in Normal and Abliterated; made `notes.md`, `hello.txt`, `fruits.csv`, `brief.pdf`, `memo.docx`, `rook-picture.jpg`, `red-rook.jpg`, and every format opened in Rook's own viewer (screenshots in `screenshots/v110/`). Leaving Abliterated deleted the temp folder and left 0 incognito rows in the database.
- Unverified: true two-finger pinch was not injected on the emulator; double-tap zoom and the pinch handler code were checked, and the viewer rendered images full screen. The generated PDF had one page, so multi-page scrolling was not exercised with this file. Red launcher icon was rendered at launcher size and round mask; the app's alias switch was verified with `dumpsys package`, but leaving the app ends the incognito session and returns the icon to Normal by design.

## What is in version 0.9.0

### Real file making

- Ask Fixer to make a file: `make_file(name, format, content)` builds **PDF**, **DOCX**, **CSV**, **TXT** or **MD** in the app's own files folder.
- **PDF**: A4 pages with real measured text wrapping, title line, headings, bullet list, bold runs, paragraph spacing, multiple pages and `Page X of Y` page numbers; text never runs off the page or overlaps. Made with `android.graphics.pdf.PdfDocument`.
- **DOCX**: a real Word zip with `[Content_Types].xml`, `_rels/.rels`, `word/document.xml`, `word/styles.xml`, `word/numbering.xml` and `word/_rels/document.xml.rels`; Title, Heading 1, bullet list, bold runs and XML escaping.
- **CSV**: correct quoting for commas, quotes and newlines inside fields, UTF-8, optional header row. **TXT/MD** written directly.
- Each file is capped at 2 MB (one plain line if too big), named safely (no path separators, no overwriting a different file; a number is added).
- After making a file, Fixer shows a **File ready** card with **Open** and **Share**. Share opens the real Android share sheet through `FileProvider` with the right MIME type; Open asks the phone's own viewer to open it.
- **Files** button on the chat screen opens the Files list: newest first, file name, format, size, date, with **Open**, **Share** and **Delete**. Dark black-blue in Normal, dark red in Abliterated.
- In **Abliterated** mode a made file lives only in the temporary incognito folder, is offered for sharing right away, and is deleted when you leave the mode (with one plain line saying so).
- `make_file` is refused in a background scheduled job because a file made with the app closed cannot be handed to you.

### v0.8.0 gaps closed live on the emulator

- Official v0.8.0 installed over official v0.7.0; the installed app and the saved chat/fact (`cedar`) survived and were read back live on v0.8.0.
- A `every 15 minutes` periodic job on official v0.8.0 fired with the app closed 17m57s after scheduling (PID none before it ran), posted the real notification (`The exact page title of Example Domain is "Example Domain".`) and stored the result line in chat.
- Shared `.txt`, `.md` and `.csv` files were each read live with correct answers (maple; lighthouse-42; 7 apples and 3 pears); a `.zip` got the plain `cannot read yet` refusal.
- Notification permission denied end to end: permission revoked with adb, job ran with the app closed, no notification posted, result waited inside the app with `Notification permission is off, so this scheduled result waited inside the app.`
- Live v0.9.0 file proofs: a 3-page PDF (43,423 bytes) listed on Files, opened in Drive PDF Viewer and read back with `PdfRenderer` (real page count 3; page 1 with title, headings, bullets, wrapping and `Page 1 of 3`); a 2,678-byte DOCX opened and unzipped to 6 valid parts and parsed by `python-docx`; a 94-byte CSV with a comma, quote and newline inside a field read back exactly; real share sheet and open intent shown; incognito file shared then deleted on leaving Abliterated with the line and empty Files state; Files newest first with Delete working; background `make_file` refused with the plain line and no file.
- 106 unit tests pass (96 existing + 10 new for file making). Release 0.9.0, versionCode 9, same signing cert as v0.5.0-v0.8.0. Screenshots are in `screenshots/v090/`.
- Release details: tag/release `v0.9.0`, APK [pocket-agent.apk](https://github.com/thatscorb98-create/pocket-agent/releases/download/v0.9.0/pocket-agent.apk) 3,606,266 bytes, SHA-256 `a3cb643a95dc2afde20a4c4a20657db7caae8a1a57e459458a86aa4a5545de4b`, cert SHA-256 `dfc2e79da5669ca59dfb7993b27d0d624703703841359d7e1995145856012eb9` (same as v0.5.0-v0.8.0), versionCode 9 / 0.9.0. CI run 51570445792 green. Official APK installed fresh and checked live: hello+TTS, web hands, memory across force-stop restart, share-in `.txt`, and real-model `make_file` created `release-check.pdf` 18,858 bytes listed on Files with Open/Share/Delete; Scheduled screen opens and refuses under-15-minute jobs in plain words. Screenshots `38`-`47` in `screenshots/v090/`.

## What is in version 0.8.0

### Runs with the app closed

- Ask Fixer to schedule a job in plain words: `in 20 minutes`, `today 09:00`, `tomorrow 08:30`, `every day 08:00`, `every 2 hours`, `every monday 09:00`. Fixer calls `schedule_job(when, what)`.
- Jobs are real WorkManager one-time or periodic work, stored in SQLite so they survive an app kill and a reboot. Release builds require at least 15 minutes for a one-time job and at least 15 minutes between repeats.
- Each job runs on its own in the background: model, web read tools, memory and files, capped at 5 steps and 90 seconds. Screen control, mic, chat, ask, attach/share, notify, team tools and new schedules are blocked in background jobs.
- At most 5 active jobs. A sixth is refused in one plain line.
- When a job finishes, Fixer posts an Android notification with a short line and up to two sentences, and saves the full result in the chat for when you next open the app. Tapping the notification jumps to that result.
- Notification permission is asked in one plain line the first time. If you say no, results wait inside the app and say so.
- **Scheduled** button on the chat screen opens the list, newest first: job text, when it runs next, and a Cancel button.
- Abliterated mode never schedules a job and never writes one.

### Reads what you send

- Share a photo, screenshot, PDF, link or text file to Fixer from another app. It lands in the chat as a message with the attachment.
- Images and screenshots are shrunk to a sensible size and sent inline to Gemini. PDFs are rendered up to 3 pages with `PdfRenderer` and sent the same way. Text, markdown and CSV are read directly. Other file types get a plain `cannot read yet` line. Very large images get a plain one-line refusal.
- If Gemini cannot read an image/PDF, Fixer falls back only to a model that can take images; otherwise it says plainly it could not read it.

### Other changes in 0.8.0

- 96 unit tests pass (existing 74 + 22 new for jobs and share attachments).
- `BootReceiver` reschedules active jobs after a reboot or an app update.
- Release 0.8.0, versionCode 8, same signing cert as v0.5.0-v0.7.0. Release APK 3,582,050 bytes, SHA-256 `09668cb4f3ad51626b40374e334886689bb72ba6c5df831803b4f39877b8f606`. Screenshots are in `screenshots/v080/`.

## What is in version 0.7.0

### Voice in: hold the Mic and talk

- The **Mic** button in the input row uses Android `SpeechRecognizer` on the phone. No cloud key.
- Hold it, speak, release: the words become the message and send. While held, the button says **Listening** and the status line shows `Listening... release to send.` (and partial words).
- First tap asks for microphone permission in one plain line. If you say no, or speech is not available, Fixer shows a plain error line and typing works exactly as before.

### Voice out: hear the answer

- Fixer reads each final answer aloud with Android `TextToSpeech` in a real voice.
- Short answers only: it reads the first two sentences, then says `The rest is in the chat.` Markdown is stripped first.
- The **Voice on / Voice off** button in the top bar stops and starts speech and is remembered across restarts.
- Speech stops when you tap the Mic or send a new message. Tool steps, helper lines and errors never speak.

### Phone hands: screen control behind one switch

Screen control is OFF until you turn on **Fixer Screen Control** in Android Settings > Accessibility. If you ask for a phone task while it is off, Fixer says one plain line and shows a button that opens that exact Accessibility page. It never turns itself on.

| Tool | Arguments | What it does |
| --- | --- | --- |
| `read_screen` | none | Returns the visible text on the phone screen, element by element. |
| `tap_text` | `text` | Taps the element showing that text, then reads the screen again. |
| `tap_xy` | `x`, `y` | Taps a point, then reads the screen again. |
| `swipe` | `direction` | Swipes up, down, left or right, then reads the screen again. |
| `back` | none | Goes back one screen and checks the screen. |
| `home` | none | Goes to the home screen and checks the screen. |
| `recents` | none | Opens recent apps and checks the screen. |
| `open_app` | `name` | Opens an app by name and checks what is showing. |

- Every action is checked. Fixer reads the screen after acting and reports what really changed. A tap that changes nothing is reported as **Nothing changed**, never as done.
- A big red **STOP** button is on screen while screen control works. Tapping it stops the job. Each phone job has a 60 second cap.
- Password, card, banking and payment screens are refused with a plain line, and screen control stops for that job.
- Phone tools write nothing to memory, files, notes or tasks, in either mode. Abliterated mode can use screen control as before.
- Settings shows screen control ON/OFF and the same button to open Accessibility settings.

### Install audit and release 0.7.0

- v0.6.0 installed over v0.5.0 in the emulator with the same cert: installed, opened, kept memory (`Corbin's install audit word is "cedar"`), both built-in keys inside the APK.
- v0.7.0 installed over v0.6.0 the same way: installed, opened, kept the same memory and chat.
- 74 unit tests pass (existing 57 + 17 new for voice and phone). Release APK: 3,262,247 bytes, SHA-256 `bd904d6576a0cb2a727a9dda55da0b9f426ac6358264f0c7a23324c558927595`, versionCode 7, same signing cert as v0.6.0. Secret scans of the APK and repo are clean.
- Screenshots are in `screenshots/v070/`.

## What is in version 0.6.0

### Agent team: helpers with their own chat and tools

- `spawn_agent(name, brief)` starts a named helper with its own chat loop and its own tools. It runs in the background. `send_message(agent, text)` and `read_inbox(wait_ms)` pass messages both ways (`main` is the main agent).
- Helpers share the model, web tools, memory and file tools. When a helper finishes, its result arrives in the main inbox. The chat shows one short line per helper, not the helper transcript.
- In Abliterated mode helpers stay in memory only: no facts, tasks, messages, notes or lasting files.
- Guardrails: max 2 levels deep (main -> helper -> sub-helper); each helper has a 6-step cap and a 90-second cap; a dead helper is marked failed with a plain reason and the main agent carries on.

### New web tool: `upload_file`

| Tool | Arguments | What it does |
| --- | --- | --- |
| `upload_file` | `path`, `field` (optional) | Sets a file you wrote with `write_file` on a file input in the page (also works for hidden inputs), then you submit the form with `click`. `field` matches label, name or id when there is more than one file input. |

### Web hands: the agent drives a real web page inside the app

The agent calls these tools one at a time in a job. Every call returns a short plain result; a failure starts with `Error:` and says why. Every call has a timeout, so no tool can hang.

| Tool | Arguments | What it does |
| --- | --- | --- |
| `open_url` | `url` | Opens the page in the in-app WebView (adds `https://` if missing). Returns URL, title and visible text. |
| `read_page` | none | Returns visible text (cut at 3200 chars), links, form fields (label, name, id, type, value) and buttons. |
| `click` | `target` | Clicks a link or button by visible text, id or name, then a close match. If a page loads, returns the new URL and title. |
| `type_into` | `field`, `text` | Types into an input or textarea by label, name, id or placeholder. |
| `scroll` | `direction` | `down`, `up`, `top` or `bottom`. |
| `wait_for` | `text` or `ms` | Waits up to 10 s for text, or waits 0-10 s. |
| `go_back` | none | Goes back in the browser history. |
| `describe_screen` | none | read_page plus the URL and title (a screenshot in words). |

- Cookies live in the app's own WebView store in Normal mode, so a sign-in can persist between jobs.
- In Abliterated (incognito) mode the browser refuses cookies and saves nothing; cookies, cache, history and WebStorage are wiped when the session ends.
- Page text is never written to memory by the browser. It is saved only if the model calls `remember()` itself.
- The browser has its own screen with the same insets, status bar spacing and mode colours. It closes when the job is done and the chat with the step list comes back.
- Built-in model order is Gemini (`gemini-3.5-flash-lite`) first, then NVIDIA (`qwen/qwen4-35b-a3b`). If the first one fails, the next one is tried.

### Example job log (real run, emulator, release APK with built-in keys)

One chat message: "open httpbin.org/forms/post, fill the customer name with Corbin and the comment with Fixer test, submit it, and tell me what the page says"

```
provider=gemini model=gemini-3.5-flash-lite http=200 ms=8626
CALL: open_url {"url":"https://httpbin.org/forms/post"}
RESULT: URL: https://httpbin.org/forms/post | Title: httpbin.org/forms/post | Visible text: Customer name: ... Submit order
provider=gemini model=gemini-3.5-flash-lite http=200 ms=7742
CALL: read_page
RESULT: URL: https://httpbin.org/forms/post | Form fields: label="Customer name:" name="custname" type=input | label="Delivery instructions:" name="comments" type=textarea | Buttons: Submit order (id=submit)
provider=gemini model=gemini-3.5-flash-lite http=200 ms=11026
CALL: type_into {"field":"custname","text":"Corbin"}
RESULT: Typed into label="Customer name:" name="custname" type=input.
provider=gemini model=gemini-3.5-flash-lite http=200 ms=3657
CALL: type_into {"field":"comments","text":"Fixer test"}
RESULT: Typed into label="Delivery instructions:" name="comments" type=textarea.
provider=gemini model=gemini-3.5-flash-lite http=200 ms=3439
CALL: click {"target":"Submit order"}
RESULT: Clicked "Submit order". Page loaded: https://httpbin.org/post (https://httpbin.org/post). Call read_page to see the new page.
provider=gemini model=gemini-3.5-flash-lite http=200 ms=4376
CALL: read_page
RESULT: URL: https://httpbin.org/post | Text: { "args": {}, "headers": {...}, "form": { "comments": "Fixer test", "custname": "Corbin", ... } ... }
provider=gemini model=gemini-3.5-flash-lite http=200 ms=4822
FINAL: I opened https://httpbin.org/forms/post, filled in the customer name as "Corbin" and the delivery instructions comment as "Fixer test", and submitted the order. The resulting confirmation page showed the submitted form data: - "custname": "Corbin" - "comments": "Fixer test"
```

(Log lines are shortened here; the full response body of `/post` is longer. On the turn where Gemini returns `MALFORMED_FUNCTION_CALL`, the same job falls through to `provider=nvidia model=qwen/qwen4-35b-a3b`, HTTP 200.)

### Example: read a real text page

"Open https://example.com and tell me what the first lines of the page say."

```
CALL: open_url {"url":"https://example.com"}
RESULT: URL: https://example.com/ | Title: Example Domain | Visible text: This domain is for use in documentation examples without needing permission. This is not a service; avoid relying on it for testing and monitoring purposes. ...
FINAL: I opened https://example.com (title: "Example Domain"). The first lines say: "This domain is for use in documentation examples without needing permission. This is not a service; avoid relying on it for testing and monitoring purposes." ...
```

### Live model proof with the built-in keys (2026-12-24)

- Release APK from CI, emulator AOSP Android 15, no fake server: "Say hello to Corbin in one short line." -> provider `gemini`, model `gemini-3.5-flash-lite`, HTTP 200, 1806 ms, answer "Hello, Corbin!".
- `gemini-2.5-flash` (the old default) now returns HTTP 404 ("no longer available to new users; use gemini-3.5-flash-lite"), and `meta/llama-3.3-70b-instruct` on NVIDIA now returns HTTP 410 (end of life 2026-08-26). Both defaults were updated.
- Fallback proven live: Gemini returned `MALFORMED_FUNCTION_CALL` on one turn; the app switched to NVIDIA `qwen/qwen4-35b-a3b` (HTTP 200, 14,806 ms), which opened the page and answered.

### Other changes in 0.6.0

- `upload_file(path, field)` sets a file on a page's file input; live proof: `the-internet.herokuapp.com/upload` showed "File Uploaded! resume.txt".
- Closed the v0.5.0 unverified list: long-page `scroll` / `wait_for` / `go_back` / `describe_screen` shown with tool calls and results; browser keyboard at 390x844 with URL bar and page above the keyboard; sign-in on `the-internet.herokuapp.com` persisted into a second job; Abliterated web job left 0 cookies and 0 memory rows, with the incognito temporary folder wiped when leaving the mode.
- Helper tools: `spawn_agent`, `send_message`, `read_inbox`; guardrails depth 2, 6-step cap, 90 s time cap, failed task with plain reason.
- Model calls are cancellable, so a helper time cap stops a stuck call.
- 57 unit tests. Version 0.6.0, versionCode 6, same package id, same signing key as v0.5.0.

### Other changes in 0.5.0

- Tool result snippets are logged (`FixerTool: RESULT: ...`) and model calls log provider, model, HTTP status, round-trip ms and request shape (never keys).
- `click` returns only the new URL and title after a page load, so the model reads the result with `read_page`.
- Step limit raised from 8 to 12.
- 48 unit tests. Version 0.5.0, versionCode 5, same package id, same signing key as v0.4.0.

## What is in version 0.4.0

- **Durable memory on the phone** (SQLite in the app's own storage, no sign-in, no account, no cloud): tables `facts`, `tasks`, `messages`, `notes`.
- **Agent memory tools:** `remember(text)` and `recall(query)`. At the start of every Normal-mode turn Fixer gets up to 15 relevant facts plus the open tasks in its system prompt (small, under about 600 tokens).
- **Tasks that survive a restart:** every Normal-mode request is saved as an open task before the model is called, updated as steps run, and marked done or failed at the end. On app open, still-open tasks show as one plain line at the top of the chat ("2 tasks still open: ...") with a Continue button.
- **File tools:** `write_file(name, text)`, `list_files()`, `share_file(name)` (Android share sheet). The Attach button (and the `attach_files` tool) opens a picker for text and image files and sends the file to the model as a message part.
- **Notification tool:** `notify(title, text)` posts on the "Fixer" channel. It asks for permission on first use; if refused, Fixer says so plainly in the chat and carries on.
- **Ask-me tool:** `ask(text)` shows a question card with a text field in the chat. Fixer waits and gets Corbin's answer back as the tool result.
- **Incognito stays clean:** in Abliterated mode none of the tools write to facts, tasks, notes or messages on disk. Files written in that mode go to a temporary folder wiped when the mode ends.
- **"What I remember" screen:** in Settings, lists saved facts newest first, each with a Delete button. No meters, no debug panels.
- Chat history is kept in the messages table (last 40 messages restored on open in Normal mode).
- Version 0.4.0, versionCode 4. Same package id, same signing key as v0.3.0 / v0.2.0.

## What is in version 0.3.0

- Renamed to **Fixer** everywhere you see it (launcher, chat header, task switcher, Settings, browser). Package id and repo stay the same, so it installs over 0.2.0.
- Edge-to-edge layout on every screen: the header sits below the status bar and clock, the input row sits above the nav bar, and nothing is clipped by the display cutout, from small phones to tablets.
- The message box and Send button rise above the open keyboard (adjustResize + keyboard insets), and the chat scrolls to the newest message.
- Cleaner input row: Send has room at the right edge, less wasted header space.
- Built-in model keys, two modes with the colourways above and a colour fade on switch.
- Chat screen, live step list, agent loop, and the `open_url` browser tool.
- Settings screen for the custom endpoint only.
- Unit tests: reply parser, endpoint rules, incognito wipe rules, palette colours.

## Not built yet

- Background tasks: open tasks show on app open and continue when Corbin taps Continue; nothing runs while the app is closed.
- Clipboard, screenshots + vision, click on radio/checkbox labels.
- The SSI / SSDI / SNAP run.

## Build in the cloud

Every push to `main` runs `.github/workflows/android.yml`. It:

1. checks that the key secrets are present (never prints values),
2. runs the unit tests,
3. builds `app-release.apk` with the keys injected into `BuildConfig`,
4. uploads `pocket-agent.apk` as the `pocket-agent-apk` artifact and attaches it to the release for the version in `app/build.gradle.kts`.

Repo secrets:

- `GOOGLE_GEMINI_API_KEY`, `NVIDIA_API_KEY`: built-in model keys for Normal mode
- `KITANI_API_KEY`: built-in free Abliterated model key (Kitani)
- `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`: optional permanent signing key

Signing: without keystore secrets, CI uses a fallback key cached in GitHub Actions cache (`pocket-ci-keystore-v1`). If that cache is evicted, the next APK has a new key and will not install over the old app; uninstall first.

## Build locally

Needs JDK 17 and Android SDK 35 with build-tools 35.0.0.

```bash
GOOGLE_GEMINI_API_KEY=... NVIDIA_API_KEY=... gradle testDebugUnitTest assembleRelease --no-daemon
```

Set `KEYSTORE_FILE`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD` to sign with your own key. Otherwise the release build uses the debug key.
