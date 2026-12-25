# PROOF v1.21.0 line, final v1.21.5 / versionCode 40 (piece 22)

## Final release
- Version: v1.21.5 / versionCode 40, built from main 415f7610 (cookie dismissal added to the in-chat Rook WebView, InChatBrowser, in BrowserCard.kt).
- CI: Android build 51814163615 success; Desktop build 51814163581 success. Temporary upload workflows removed from main (af6f5ebd [skip ci]).
- APK: out/v1210/pocket-agent-1.21.5.apk, 4,939,921 bytes, sha256 4832de477755b6653418b6ef56185031c154573e9b066338d0415fc5589f9ddf.
- Tag: v1.21.5, release asset pocket-agent.apk.
- Superseded interim builds: v1.21.0/35 (Android CI 51801103124, initial wait fix), v1.21.1/36 (fixed OneTrust Close Banner), v1.21.2/37 (wait for delayed banner), v1.21.3/38 (longer wait), v1.21.4/39 (hide container fallback). Root cause of the cookie failure: Rook's active WebView is InChatBrowser in BrowserCard.kt, not BrowserActivity.kt; cookie dismissal was only wired into BrowserActivity until v1.21.5.

## 1. Wait count in the new run (criterion 5)
Final v1.21.5 run on emulator-5554, Normal mode, exact prompt typed word for word:
Okay I want you to split into 3 agents and do multiple different research on how to make an Instagram blow up then all work together and come up with a conclusion

Log: out/v1202/final-run-log.txt (full) and final-ui.xml.
- 16:33:57 CALL: spawn_agent agent1
- 16:34:02 CALL: spawn_agent agent2
- 16:34:05 CALL: spawn_agent agent3
- 16:34:11 CALL: read_inbox {"wait_ms":15000}  <- ONE wait call, ONE step
- 16:34:52 HELPER agent3 DONE (complete, Later article)
- 16:35:27 HELPER agent1 DONE partial (Hootsuite URL returned Page not found)
- 16:35:32 HELPER agent2 DONE partial (DuckDuckGo results page, time cap)
- 16:35:32 FixerTeam: INBOX main got 3 message(s)
- 16:35:32 RookTool: END ok=true: read_inbox {"wait_ms":15000}

Total main `CALL: read_inbox` count = 1 (grep -c = 1). The first wait counted one step; helpers were held until all 3 were done, and all 3 messages came back together in one INBOX reply. No second wait was made, so the refusal line was not triggered live. Main steps: 3 spawn_agent + 1 read_inbox = 4.
Unit test: Piece22Test.threeHelpersEndingAtDifferentTimesUseExactlyOneWaitStep (3 real helpers ending at different times) asserts one read_inbox step, all 3 results present, and the repeated-wait refusal line. It ran green in Android CI 51814163615.

## 2. Hootsuite cookie banner, live (criterion 4)
Article: https://blog.hootsuite.com/get-more-instagram-followers/ (title "How to get more Instagram followers in 2026"), OneTrust banner in Rook's own in-chat WebView (InChatBrowser), app data and WebView cookies cleared.
Live final v1.21.5 check at 16:32:11:
- Rook called open_url on the article URL with cleared cookies.
- FixerWeb log: COOKIE source=load/read dismiss=clicked Close Banner score=7 ... url=https://blog.hootsuite.com/get-more-instagram-followers/
- open_url ended ok=true at 16:32:23.
- DevTools check after open_url: #onetrust-banner-sdk style display none, visibility hidden, opacity 0; page text does not contain "We use cookies to run our site"; the only remaining cookie/consent line is the footer legal link "Legal Center Trust Center Privacy Cookie Preferences Accessibility".
- Evidence: out/v1202/cookie-dismiss-log.txt (logcat RookTool+FixerWeb+FixerModel), out/v1202/cookie-live-summary.txt, out/v1202/cookie-open-url-log.txt.

Before/after proof in Rook's WebView with cleared cookies:
- Before: out/v1202/screenshot_before.png and out/v1202/page_text_before.txt. Banner visible at top: "We use cookies to run our site, analytics, and advertising purposes. Opt out by updating your Cookie Preferences. Cookie Notice"; visible buttons "Cookie Preferences" and "Close Banner".
- Dismiss tap: one click on "Close Banner" (script result "clicked Close Banner score=7"). Earlier broken script picked "Cookie Preferences" and left the banner visible; fixed scoring now prefers Allow All/Reject All/Close Banner over Preferences, handles OneTrust contexts, shadow roots and same-origin iframes, waits up to about 14 s for delayed injection, and hides the consent container as a fallback.
- After: out/v1202/screenshot_after.png and out/v1202/page_text_after.txt. Banner text "We use cookies to run our site" is absent from page text; only footer legal link remains. Banner element hidden (display none, visibility hidden).

## 3. Exact prompt run results (v1.21.5)
Helpers:
- agent3: complete, real finding from Later article https://later.com/blog/get-more-instagram-followers/ (keyword-rich bio, Reels/shareable content, goals + target audience + content pillars).
- agent1: partial, opened Hootsuite URL that returned "Page not found" then ran out of its 90 s cap.
- agent2: partial, stalled on DuckDuckGo results page then ran out of its 90 s cap.
Final answer (full in out/v1202/final_answer.txt): What the team agrees on / Where they differ / Conclusion / Sources / Not covered. Conclusion: prioritize shareable Reels, profile optimization, consistent content pillars; source https://later.com/blog/get-more-instagram-followers/; names that Hootsuite and Sprout Social were not retrieved.

## Pass/fail against the six criteria
1. Real written answer with conclusion and real source links: PASS. Real Later URL and quoted strategies; not the stopped line.
2. At least 2 of 3 helpers return real findings: FAIL. Only 1 of 3 helpers (agent3) returned a complete sourced finding. agent1 hit a Hootsuite 404 page, agent2 timed out on a search results page. Main answered with the one real helper, named both failures, and gave one conclusion. This is a live helper-reliability failure, not a wait bug.
3. Answer compares helpers and gives one conclusion: PASS. Has agreement, differences, conclusion, and names which helpers failed.
4. Hootsuite page read without cookie banner in Rook's own WebView with cleared cookies: PASS. Live v1.21.5 open_url dismissed via one Close Banner click; banner hidden and banner text absent; before/after screenshots and page text saved. Evidence: out/v1202/screenshot_before.png, page_text_before.txt, screenshot_after.png, page_text_after.txt, cookie-dismiss-log.txt, cookie-live-summary.txt.
5. No repeated blind calls / one team wait: PASS. Exactly 1 read_inbox call in the whole run, 1 step, INBOX returned all 3 messages together; no repeated read_page/scroll loops by main. Unit test covers 3 helpers ending at different times in any order and repeated-wait refusal line.
6. Plain short style: PASS with note. No markdown stars or hashes; short sections; lines are a bit long and it is longer than Corbin's shortest style.

## What is still unverified or not fixed
- Second wait refusal line ("the team is still working, one wait covers all of them") is covered by unit test but did not occur in the live run because main made only one wait.
- Shadow-root/iframe cookie buttons are implemented but the live proof used the normal OneTrust DOM on Hootsuite; no separate shadow-root site was tested live.
- Criterion 2 failed live this run: 2 of 3 helpers failed to return complete sourced findings (agent1 bad Hootsuite URL 404, agent2 timeout on search page). The app reported that plainly in the final answer; improving helper URL choice/reliability is still open.
- Chrome was not used for the cookie proof. All cookie evidence is from Rook's WebView.

## Evidence files (out/v1202/)
- final-run-log.txt, final-ui.xml, final_answer.txt, final_answer.png
- screenshot_before.png, page_text_before.txt, screenshot_after.png, page_text_after.txt
- cookie-dismiss-log.txt, cookie-live-summary.txt, cookie-open-url-log.txt, dismiss.txt
