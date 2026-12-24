# Progress notes

Newest first. Each entry says what changed, what passed, and what is open.

## 2026-12-24 - Milestone 1: skeleton, chat, model call, agent loop + open_url

Status: in progress (build and verification results are added below when done).

Plan for this milestone:

1. Create public repo `thatscorb98-create/pocket-agent`.
2. Android app skeleton (Kotlin, Android Views, minSdk 26, targetSdk 35) that builds to a signed APK.
3. Chat screen: cream cards, navy hand-drawn-style outlines, live step list.
4. Settings screen on the phone for Gemini / NVIDIA keys (never in repo).
5. Real model call from the chat (Gemini `generateContent`, NVIDIA `chat/completions`).
6. Agent loop with one tool, `open_url`, proven end to end in the in-app browser.
7. Cloud build in GitHub Actions, signed APK attached to a GitHub Release.

Design notes:

- Agent protocol: the system prompt tells the model to reply with only `{"tool":"open_url","args":{"url":"..."}}` to call a tool, and plain text when done. The parser also accepts `{"final":"..."}`, code fences, flat args, and JSON inside a sentence. Plain text is always treated as a final answer. This works the same on Gemini and NVIDIA, so the loop is provider-neutral.
- `open_url` path: Agent -> `BrowserBridge.open(url)` (suspends) -> MainActivity launches `BrowserActivity` -> WebView loads URL -> JS collects title + visible text -> `BrowserBridge.deliver(PageInfo)` -> tool result goes back into the model messages.
- History kept for follow-up turns: user + final assistant text. Tool exchanges live inside one agent run for now.
- Signing: release keystore is generated in the workspace outside the repo and passed by env vars. CI uses repo secrets if present, else a temporary key.

Open items for the next milestone:

- Tool layer: files, clipboard, notifications, wait, screenshot + vision, ask-user, browser form filling.
- Decide form-filling mechanism (WebView DOM script vs accessibility service).
- Then the SSI / SSDI / SNAP run with Corbin's approval gates.
