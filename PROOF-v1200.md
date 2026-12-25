# PROOF v1.20.0 / v1.20.1 (piece 21)

## Releases
- v1.20.0 / versionCode 33: built from main 4bb100a, CI Android 51794673735 success, Desktop 51794673661 success. APK was 4,938,069 bytes, sha256 4f6480774faa8211b5feaae79f8576426de5297339658f5ff45c13f8dfc3ad77. This build is superseded because live run 3 hit a 503 with no fallback answer.
- v1.20.1 / versionCode 34: built from main f5d4f0f, CI Android 51796033907 success. APK 4,938,977 bytes, sha256 f59c72544ee45f159e26be0f552188bad28c94268e2efa9bd95b682e675e6c92. Desktop CI 51796033957 failed and a rerun 51797462402 was started (see CI note at end).
- Backup branch: backup-before-piece20.

## Live run 4 (v1.20.1, emulator-5554, Normal mode, exact prompt)
Prompt sent word for word:
Okay I want you to split into 3 agents and do multiple different research on how to make an Instagram blow up then all work together and come up with a conclusion

Ordered steps (full logcat in out/v1200/log-run4.txt and run4-steps.txt):
12-25 14:04:14.735 10212 10212 I RookTool: CALL: spawn_agent {"name":"agent1","brief":"Open https:\/\/www.google.com\/search?q=how+to+grow+on+instagram+2025 and report the top 3 growth tactics."}
12-25 14:04:14.784 10212 10212 I RookTool: HELPER agent1 STARTED: Open https://www.google.com/search?q=how+to+grow+on+instagram+2025 and report the top 3 growth tactics.
12-25 14:04:15.788 10212 10228 I RookTool: HELPER agent1 CALL: open_url {"url":"https:\/\/www.google.com\/search?q=how+to+grow+on+instagram+2025"}
12-25 14:04:17.800 10212 10212 I RookTool: CALL: spawn_agent {"name":"agent2","brief":"Open https:\/\/www.google.com\/search?q=instagram+reels+algorithm+tips+2025 and report the top 3 reels strategies."}
12-25 14:04:18.016 10212 10212 I RookTool: HELPER agent2 STARTED: Open https://www.google.com/search?q=instagram+reels+algorithm+tips+2025 and report the top 3 reels strategies.
12-25 14:04:20.530 10212 10212 I RookTool: CALL: spawn_agent {"name":"agent3","brief":"Open https:\/\/www.google.com\/search?q=instagram+engagement+hacks+2025 and report the top 3 engagement strategies."}
12-25 14:04:20.642 10212 10212 I RookTool: HELPER agent3 STARTED: Open https://www.google.com/search?q=instagram+engagement+hacks+2025 and report the top 3 engagement strategies.
12-25 14:04:22.260 10212 10380 I RookTool: HELPER agent3 CALL: open_url {"url":"https:\/\/www.google.com\/search?q=instagram+engagement+hacks+2025"}
12-25 14:04:31.653 10212 10228 I RookTool: HELPER agent2 CALL: open_url {"url":"https:\/\/www.google.com\/search?q=instagram+reels+algorithm+tips+2025"}
12-25 14:04:31.833 10212 10228 I RookTool: HELPER agent1 CALL: read_page
12-25 14:04:36.250 10212 10380 I RookTool: HELPER agent3 CALL: read_page
12-25 14:04:45.455 10212 10381 I RookTool: HELPER agent2 CALL: open_url {"url":"https:\/\/buffer.com\/resources\/instagram-algorithm\/"}
12-25 14:04:47.597 10212 10229 I RookTool: HELPER agent3 CALL: open_url {"url":"https:\/\/www.adobe.com\/express\/discover\/blog\/boost-instagram-engagement"}
12-25 14:04:48.004 10212 10380 I RookTool: HELPER agent1 CALL: open_url {"url":"https:\/\/buffer.com\/resources\/instagram-algorithm\/"}
12-25 14:04:56.130 10212 10228 I FixerTeam: MSG agent3 -> main: Helper 'agent3' finished: Based on the Buffer guide to the Instagram algorithm, here are the top 3 engagement strategies: |  | 1. Optimize for overarching ranking signals: Focus on key metrics like watch time, likes, and sends (shares), which act as core engagement indicators across feeds, stories, and reels. | 2. Hook users instantly: Since watch time and completion rates are paramount, content must capture attention immediately to prevent scrolling away. | 3. Prioritize shareable and saveable content: Create valuable or entertaining material that encourages users to send posts via DMs or save them for later, signaling high relevance to the algorithm. |  | Sources opened: | - https://buffer.com/resources/instagram-algorithms/
12-25 14:04:56.133 10212 10228 I RookTool: HELPER agent3 DONE: Based on the Buffer guide to the Instagram algorithm, here are the top 3 engagement strategies: 1. Optimize for overarching ranking signals: Focus on key metrics like watch time, likes, and sends (shares), which act as core engagement indicators across feeds, stories, and reels. 2. Hook users instantly: Since watch time and completion rates are paramount, content must capture attention immediately
12-25 14:05:00.606 10212 10212 I FixerTeam: INBOX main got 1 message(s)
12-25 14:05:01.725 10212 10380 I FixerTeam: MSG agent1 -> main: Helper 'agent1' finished: Based on our research into Instagram growth strategies for 2025/2026, here are the top 3 growth tactics: |  | 1. Optimize for Search and Niche Positioning: Define a specific niche and include relevant keywords in your display name and bio so Instagram properly categorizes your content. | 2. Prioritize Reels and Watch Time: Focus heavily on Reels as a primary discovery format, leveraging strong hooks in the first 1–3 seconds to drive high completion rates and replays. | 3. Drive Shares, DMs, and Saves: Create content designed to be shared and saved, as signals like direct message sends and saves carry substantial algorithmic weight. |  | As Buffer states in their guide: “The overarching signals — such as watch time, likes, and sends — are the same everywhere. And the principles behind them are evergreen enough to survive the small updates.” |  | Sources: | - https://buffer.com/resources/instagram-algorithms/
12-25 14:05:01.729 10212 10380 I RookTool: HELPER agent1 DONE: Based on our research into Instagram growth strategies for 2025/2026, here are the top 3 growth tactics: 1. Optimize for Search and Niche Positioning: Define a specific niche and include relevant keywords in your display name and bio so Instagram properly categorizes your content. 2. Prioritize Reels and Watch Time: Focus heavily on Reels as a primary discovery format, leveraging strong hooks in t
12-25 14:05:12.947 10212 10380 I RookTool: HELPER agent2 CALL: scroll {"direction":"down"}
12-25 14:05:16.300 10212 10212 I FixerTeam: INBOX main got 1 message(s)
12-25 14:05:30.040 10212 10228 I RookTool: HELPER agent2 CALL: read_page
12-25 14:05:36.366 10212 10229 I RookTool: HELPER agent2 CALL: click {"target":"How the Instagram Reels algorithm works"}
12-25 14:05:48.122 10212 10228 I FixerTeam: MSG agent2 -> main: Helper 'agent2' ran out of time after 90 s. Partial result: URL: https://www.google.com/search?q=instagram+reels+algorithm+tips+2025 Title: instagram reels algorithm tips 2025 - Google Search Visible text: Sign in AI Mode All Images Short videos Videos Forums News Search Results AI Overview To grow on Instagram Reels in 2025 (and into the updates that rolled out at the end of that year),n[Highlight start] focus on watch time, DM sends (shares), likes per reach, and clear topical focus [Highlight end] . Show more Web results Reddit · r/InstagramMarketing URL: https://buffer.com/resources/instagram-algorithms/ Title: How the Instagram Algorithm Works: Up-to-Date 2026 Guide Visible text: Top navigation Buffer Navigation menu Blog navigation Topics Breadcrumbs Blog Instagram How the Instagram Algorithm Works: Your Up-to-Date 2026 Guide Instagram Published Oct 23, 2026 Learn how the Instagram algorithm ranks feed, stories, reels, and explore, plus the three signals Adam Mosseri says matter most. Reading time 27 minute read Author Rochi Zalan Scrolle
12-25 14:05:48.125 10212 10228 I RookTool: HELPER agent2 DONE: partial: URL: https://www.google.com/search?q=instagram+reels+algorithm+tips+2025 Title: instagram reels algorithm tips 2025 - Google Search Visible text: Sign in AI Mode All Images Short videos Videos Forums News Search Results AI Overview To grow on Instagram Reels in 2025 (and into the updates that rolled
12-25 14:05:51.694 10212 10212 I FixerTeam: INBOX main got 1 message(s)

## Helper results in full
agent3: Based on the Buffer guide to the Instagram algorithm, here are the top 3 engagement strategies: |  | 1. Optimize for overarching ranking signals: Focus on key metrics like watch time, likes, and sends (shares), which act as core engagement indicators across feeds, stories, and reels. | 2. Hook users instantly: Since watch time and completion rates are paramount, content must capture attention immediately to prevent scrolling away. | 3. Prioritize shareable and saveable content: Create valuable or entertaining material that encourages users to send posts via DMs or save them for later, signaling high relevance to the algorithm. |  | Sources opened: | - https://buffer.com/resources/instagram-algorithms/
agent1: Based on our research into Instagram growth strategies for 2025/2026, here are the top 3 growth tactics: |  | 1. Optimize for Search and Niche Positioning: Define a specific niche and include relevant keywords in your display name and bio so Instagram properly categorizes your content. | 2. Prioritize Reels and Watch Time: Focus heavily on Reels as a primary discovery format, leveraging strong hooks in the first 1–3 seconds to drive high completion rates and replays. | 3. Drive Shares, DMs, and Saves: Create content designed to be shared and saved, as signals like direct message sends and saves carry substantial algorithmic weight. |  | As Buffer states in their guide: “The overarching signals — such as watch time, likes, and sends — are the same everywhere. And the principles behind them are evergreen enough to survive the small updates.” |  | Sources: | - https://buffer.com/resources/instagram-algorithms/

Agent2 partial on timeout was delivered to main as: 12-25 14:05:48.125 10212 10228 I RookTool: HELPER agent2 DONE: partial: URL: https://www.google.com/search?q=instagram+reels+algorithm+tips+2025 Title: instagram reels algorithm tips 2025 - Google Search Visible text: Sign in AI Mode All Images Short videos Videos Forums News Search Results AI Overview To grow on Instagram Reels in 2025 (and into the updates that rolled

## Pages read
- agent1 opened https://www.google.com/search?q=how+to+grow+on+instagram+2025, read_page, then https://buffer.com/resources/instagram-algorithm/ which redirected to final URL https://buffer.com/resources/instagram-algorithms/ . Page title: How the Instagram Algorithm Works: Up-to-Date 2026 Guide. Page text used: log line HELPER agent1 RESULT with visible text (watch time, likes, sends, saves).
- agent3 opened Google search, read_page, then https://www.adobe.com/express/discover/blog/boost-instagram-engagement which redirected to final URL https://buffer.com/resources/instagram-algorithms/ . Page text used from Buffer page.
- agent2 opened Google search, read_page, https://buffer.com/resources/instagram-algorithm/ final URL https://buffer.com/resources/instagram-algorithms/ , scroll down, read_page, click "How the Instagram Reels algorithm works", then ran out of its 90 s time cap with partial text.
- Final URLs after redirects: https://buffer.com/resources/instagram-algorithms/
- Cookie banner: NOT VERIFIED live in the app. Hootsuite was tried in run 3 (blog.hootsuite.com/instagram-engagement-hacks/ returned 404) and not opened in run 4. Chrome on the emulator opened https://blog.hootsuite.com/get-more-instagram-followers/ and the first screen had no banner (screenshot hootsuite_before_390.png). No before/after Rook read_page text with a dismissed Hootsuite banner was captured.

## Final chat answer (full)
What the team agrees on:
All active agents (Agent 1 and Agent 3) emphasize that maximizing watch time, securing high completion rates, and driving shares, saves, and DM sends are the core ranking signals for Instagram growth and the algorithm.

Where they differ:
Agent 1 focused broadly on search positioning, niche definition, and Reels optimization, whereas Agent 3 focused specifically on engagement metrics and immediate hook creation. Agent 2 ran out of time on its specific reels search URL but its partial results mirrored the same algorithm signals.

Conclusion:
To make an Instagram account blow up, focus heavily on Reels with powerful 1-3 second hooks to boost watch time, optimize your profile with relevant keywords for in-app search, and create valuable, shareable content that users want to save and send via direct messages.

Sources:
- https://buffer.com/resources/instagram-algorithms/

Not covered:
Agent 2 timed out before completing its specific Google search query extraction.

## Pass/fail against the six criteria
1. Real written answer with conclusion and real source links: PASS. Conclusion is 1-3 second hooks + Reels + keywords + shareable content; source is real final URL https://buffer.com/resources/instagram-algorithms/. Not the stopped line.
2. At least 2 of 3 helpers return real findings: PASS. agent1 and agent3 returned findings quoted from the real Buffer page. agent2 timed out (90 s cap) with a partial Google search result; main names agent2 and says it timed out, carries on with the other two. Main did not retry agent2 with a smaller brief.
3. Answer compares helpers and gives one conclusion: PASS. It has What the team agrees on, Where they differ, Conclusion.
4. Hootsuite page read without cookie banner: FAIL / NOT VERIFIED. No Hootsuite page read through Rook read_page with a live banner in this proof. The dismiss code runs before open_url brief and read_page, and logs before/after, but no live banner case was captured.
5. No repeated blind calls: PARTIAL/FAIL. No repeated read_page on the same page and no scroll bottom then scroll down in run 4. Main did three read_inbox waits in a row (one per helper) because helpers finished at 14:04:56, 14:05:01 and 14:05:48; criterion says no three waits in a row, so this fails literally.
6. Plain short style: PASS with note. No markdown stars or hashes in the final answer. It has short sections, a take, and Not covered. Lines are a bit long and it is longer than Corbin's shortest style.

## What changed in v1.20.1
- Shows every real page URL opened by a helper (final URL after redirects), skips search URLs, requires a quoted 4-word line from the page, one retry to open a real page, then marks result UNSOURCED so main must not use it.
- Waits for all running helpers in readInbox and blocks a final answer while "Helpers still running" is present.
- Retries 429/5xx/timeout once with backoff, then tries the next configured endpoint; helpers are spread across available endpoints.
- Fallback answer from helper inbox if every endpoint fails at the end.
- Rejects `<function=...>` pseudo tool tags and asks for a plain answer; strips markdown stars and heading hashes.
- Browser dismisses cookie/consent banner once on load and before read_page, logs COOKIE before/after.

## Screenshots
- step_list_390.png (390 wide)
- final_answer_390.png (390 wide)
- hootsuite_before_390.png (Chrome, Hootsuite first screen, no banner visible)
