# Rook vs Grok Bot: feature gap audit (piece 25)

Date: 2026-12-26. Rook baseline: phone v1.23.0 (now 1.31.0) and desktop 0.9.0 (now 0.15.1).

## Sources read for this audit

Official Grok Bot pages read on 2026-12-26:

- https://docs.grok.com/grok-bot/overview
- https://docs.grok.com/grok-bot/bots
- https://docs.grok.com/grok-bot/chat-and-collaboration
- https://docs.grok.com/grok-bot/files-and-results
- https://docs.grok.com/grok-bot/skills-routines-and-automations
- https://docs.grok.com/grok-bot/routine-triggers
- https://docs.grok.com/grok-bot/computer-and-apps
- https://docs.grok.com/grok-bot/mobile

Pages I could not read or confirm directly:

- https://x.ai/news/introducing-grok-bot — search results named this announcement page, but I did not open it. Nothing below depends on it.
- https://grok.com/pricing and https://grok.com/grok-bot — not read (the web search could not confirm them as current official pages). Pricing and plan limits are not part of this table.
- Other docs.grok.com pages listed in the site menu (pages, vault, slack, teams, initiative, settings, FAQ, etc.) were not read. Rows that would depend on them are marked "not audited" or are based only on the pages above.

Note: some retrieved page text referred to "SpaceXSI" in legal links and privacy wording. I record only the feature facts stated on the pages above.

Rook status below is based on `README.md`, `PROGRESS.md`, `CHANGELOG.md` and the v1.23.0 code in this repo. Status key: **have** = works in Rook today; **partial** = some of it works; **missing** = not built.

## Feature table

| Grok Bot feature (what it does) | Source page | Rook status | Note |
| --- | --- | --- | --- |
| Named Bots as teammates with a name, job, own chat and working context | `docs.grok.com/grok-bot/bots` | **have** | Phone has bots table, Bots screen, per-bot chats, per-bot memory and skills. Desktop stores bots and delegates to them. |
| Primary Bot that checks in and coordinates other Bots | `docs.grok.com/grok-bot/bots` | **partial** | Rook is the default bot and one bot can be active and hand work to others. There is no separate "primary bot" role, and Rook does not start check-ins on its own. |
| Bot memory: lasting preferences, rules, facts, dated work log; per-bot and shared; view/correct/remove in chat | `docs.grok.com/grok-bot/bots` | **have** | Phone SQLite + desktop `memory.json`, shared encrypted sync, "What I remember" screen, `remember`/`recall`. No separate import-from-another-assistant flow. |
| Group chats with 2–6 Bots, `@` mentions, replies, handoffs visible in the group | `docs.grok.com/grok-bot/chat-and-collaboration` | **partial** | Phone has group threads and group messages (schema and screens exist). Full multi-bot turn taking and `@everyone` are not verified as complete. |
| Bot-to-bot handoff (one bot gives a piece to another bot in its own chat) | `docs.grok.com/grok-bot/chat-and-collaboration` | **have** | `delegate_to_bot` / `join_delegations` on phone and desktop, depth 2, 3 pieces at a time, 60 s timeout, Abliterated off. |
| Shared persistent cloud computer: browser, filesystem, terminal; work continues while the phone/laptop is closed | `docs.grok.com/grok-bot/overview`, `docs.grok.com/grok-bot/computer-and-apps` | **partial** | Free GitHub Actions runner "cloud computer" (`cloud_run`, approval first): shell, fetch, python, write. Not persistent, no interactive browser/desktop, no saved logins. |
| Connected apps: Gmail, Google Calendar/Drive/Docs/Sheets/Slides, GitHub, Notion, Slack, Teams, Linear, PagerDuty, 1Password, MCP/custom connectors | `docs.grok.com/grok-bot/computer-and-apps`, `docs.grok.com/grok-bot/overview` | **partial** | Rook has Gmail, Google Calendar, Drive, phone calendar/contacts/SMS, GitHub connector and custom MCP. Google connection is blocked until Corbin turns on Google 2-step. No Slack, Teams, Notion, Linear, PagerDuty, 1Password, Outlook. |
| Skills: save a repeatable method, use it by name across chats/bots | `docs.grok.com/grok-bot/skills-routines-and-automations` | **have** | Long-press a finished reply → "Save as skill" (phone), `save_skill`/`use_skill`/`list_skills`, desktop Save as skill. Skills are per bot; team publishing and teach-by-demonstration are missing. |
| Routines: scheduled workflow for one Bot, start time in the future, pause/resume/test/delete, run history | `docs.grok.com/grok-bot/skills-routines-and-automations` | **partial** | Phone `Routines` screen: every N minutes/hour/day/weekdays, Gmail filter trigger, web page watch, pause/resume/run now/delete/run history/suggestions. Desktop has no routines screen. |
| Routine triggers from app events: Slack, GitHub, Teams, Linear, PagerDuty, Bot email, Gmail, webhook, watch a web page | `docs.grok.com/grok-bot/routine-triggers` | **partial** | Rook triggers: schedule, Gmail filter, web page watch (every 15 min, up to 5). Gmail trigger also exists as a routine type. No Slack/GitHub/Teams/Linear/PagerDuty/email/webhook triggers, no reply/subject filters beyond the Gmail query. |
| Approvals and Auto Review: consequential actions stop on a card; rules can auto-review | `docs.grok.com/grok-bot/approvals-security-and-privacy` | **partial** | Rook shows approval cards for sending mail/SMS, deleting, posting, writing MCP tools, payment and cloud runs. There is no configurable auto-review rule builder. |
| Files: attach images/audio/video, PDF, Word, Excel, PowerPoint, CSV/JSON/YAML, code, HTML, email, notebooks; make files | `docs.grok.com/grok-bot/files-and-results` | **have** | Phone attachments (text, markdown, CSV, image, PDF) and make/read xlsx, pptx, pdf, docx, csv, txt, md, json, yaml; file cards and in-app viewer. Audio/video/notebooks are not read. |
| Images: make pictures from a description or reference images, several aspect ratios | `docs.grok.com/grok-bot/files-and-results` | **partial** | Free Pollinations image generation works in both modes, with "edit" done by rewriting the prompt from a source picture (not true image-to-image). No person-reference or 14-image video references. |
| Videos: make short 1–15 s clips from text or images | `docs.grok.com/grok-bot/files-and-results` | **missing** | No free video generator is built. |
| Library: per-Bot list of pages, files, apps, images, videos, links, grouped by recency | `docs.grok.com/grok-bot/files-and-results` | **partial** | Phone has a Files folder and a Media/Library list of files and links; no per-bot library tab with pages/videos, pinning or type filters. |
| Shareable Pages (a Bot builds a web page card you can open and share) | `docs.grok.com/grok-bot/pages` (menu link; page not read) | **have** | Pieces 31–32: long-press Share on a finished answer makes a public GitHub Pages page in `thatscorb98-create/rook-pages` with a random slug, dark blue readable HTML, Copy link, Open link and Remove page; failed drafts publish again with one tap; off in Abliterated. Phone publish, Copy link, Open link 200, Remove page and Open link 404 were proven live at 390x844 with a real GitHub token in `PROOF-v1320.md` (debug-only stored-token seed; release build has no seed path). Desktop reaches the same GitHub Pages publish path; Windows runtime unverified in the VM. |
| Bookmarks / booking hotels / Bot makes phone calls / real payments | `docs.grok.com/grok-bot/chat-and-collaboration` | **missing** | Rook has only a payment request card that opens a URL; no booking, calling or card vault. |
| Own email address (`name@mail.grokbot.com`) for Bots to receive/read/send mail | `docs.grok.com/grok-bot/computer-and-apps` | **missing** | Needs a mail service/domain (paid). Left for Corbin to decide. |
| Vault and secure sign-in (saved logins, secure forms, 1Password) | `docs.grok.com/grok-bot/vault` (menu link; page not read) | **missing** | Not audited in depth; Rook has no vault. |
| Slack, Microsoft Teams, tag @bot on X, X Chat | `docs.grok.com/grok-bot/slack`, `.../microsoft-teams`, `.../tag-on-x` (menu links; not read) | **missing** | Requires external accounts/sign-in. Not started. |
| Local desktop computer control: commands on your own laptop, ask/always/never policy | `docs.grok.com/grok-bot/computer-and-apps` | **partial** | Rook Windows has laptop control with an approval window for each command; phone can drive the paired laptop through the same bridge. Not audited against every policy option on the Grok page. |
| Phone apps: calendar, contacts, location, alarms/timers, reminders (iPhone), Home (iPhone) | `docs.grok.com/grok-bot/mobile` | **partial** | Rook phone reads/writes phone calendar (with permission) and contacts, and sends SMS drafts with approval. Location is now added in piece 31 (one permission card, rough place, near-me answers); Apple Home and Clock-app alarms are still missing. **Alarms/timers/reminders: now added in piece 25** (Rook's own notifications, not the Clock app's ringing alarm; one-shot at a local time or repeating daily/weekdays/weekly/every N minutes ≥15; Timers list in Routines screen; same tools on Windows with system notifications). Google side of calendar is blocked on 2-step verification. |
| Voice: dictation into the composer, live voice chat with the Bot answering aloud, voice memos | `docs.grok.com/grok-bot/mobile`, `docs.grok.com/grok-bot/chat-and-collaboration` | **partial** | Rook 0.7.0 added hold-to-talk and spoken replies (README, `Voice.kt`). Corbin reports the mic button does nothing today; a new voice piece was stopped on request, so this was not re-verified or rebuilt in piece 25. |
| Search across messages, bots, groups, files, routines | `docs.grok.com/grok-bot/mobile`, `docs.grok.com/grok-bot/chat-and-collaboration` | **have** | Phone has a Search screen (messages, bots, groups, files, routines). Desktop has chat find/palette limited to the open session. |
| Sync across phone and desktop, same conversations and memory | `docs.grok.com/grok-bot/mobile` | **have** | Shared encrypted memory/skills/etc. sync over a private GitHub store; both apps ship. A sync bug in one field would still be a partial case, not seen in tests. |
| Notifications when a Bot has a result, question or approval | `docs.grok.com/grok-bot/mobile` | **have** | Rook posts Android notifications for jobs, tasks and (piece 25) timers; tap opens the result or fills the chat box. Windows shows system notifications (piece 25 adds timer notifications). Per-bot notification switch is missing. |
| Share sheet into the app (share text, photos, files, PDFs) | `docs.grok.com/grok-bot/mobile` | **have** | Phone `ACTION_SEND` handles text, images, PDF and shared files. |
| Bot marketplace, templates, share a Bot as template, team bots | `docs.grok.com/grok-bot/overview`, `docs.grok.com/grok-bot/bots` | **missing** | No template sharing or marketplace. Not free/offline, not planned now. |
| Plans, weekly usage limits, usage resets, referrals | `docs.grok.com/grok-bot/mobile` | **not applicable** | Rook is free with free model providers; no paid plans. |
| Team Bots, teams/enterprise admin, single tenant, SSO, network controls | `docs.grok.com/grok-bot/teams-and-enterprises` (menu link; not read) | **missing** | Not audited; not relevant for one user. |

## What piece 25 changed from this audit

1. **Alarms, timers and one-shot reminders** (was missing on both platforms) — added on phone and Windows. See `CHANGELOG.md` 1.24.0 / desktop 0.10.0.
2. **Team-job reliability** (criterion 2 of PROOF-v1210: helpers timed out on search pages and picked dead URLs) — helper prompt now forbids search-result pages as sources and asks for one real article, a 50 s hard stop returns what the helper has, and the team retries one failed helper once with a smaller one-page brief. Unit tests cover the retry rules; a live emulator run is reported in `PROOF-v1240.md`.

## What piece 33 changed from this audit

1. **Own email address for Rook** (was missing) — added on phone and desktop with the existing hardwired AgentMail key, no new key or paid plan. Rook has one real inbox (`disturbedfear617@agentmail.to` live), shown with Copy in Settings and the **My email** screen, synced to desktop and shared with Local Reach Workshop. Inbox is plain text only with mark read and delete confirm; send and reply require Corbin's yes on a card that shows From, To, Subject, whole body and that it goes out as him. Abliterated shows only `Email: off`. Live proof in `PROOF-v1330.md`; Windows runtime not available here.

## What is still missing for Grok Bot parity, in order

1. Voice that really works (mic talk + spoken replies) — stopped on request; needs a fresh piece.
2. Reliable team jobs proven live on the phone, then desktop parity for routines/timers list where absent.
4. Event triggers beyond schedule/Gmail/watch: GitHub, Slack, webhooks (needs accounts/sign-in).
5. Google connection (blocked until Corbin turns on Google 2-step verification).
6. Clock-app alarms. (Rook's own location-aware answers were added in piece 31.)
7. Per-Bot Library with filters/pinning. (Shareable Pages were added in piece 31.)
8. Vault / secure sign-in and 1Password-style handoff.
9. Video generation (no free service built; audio/video reading also missing).
10. Bookings, phone calls, real payments.
11. Slack/Teams/X integrations, marketplace/templates, team/enterprise controls.
