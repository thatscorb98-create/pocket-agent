package com.corbin.pocketagent

/** System prompt for a Local Reach Workshop run (piece 27). */
object LrwPrompt {
    fun workspaceBlock(ws: org.json.JSONObject): String {
        val brief = ws.optJSONObject("brief") ?: org.json.JSONObject()
        val prices = brief.optJSONArray("prices") ?: org.json.JSONArray()
        val priceLines = StringBuilder()
        for (i in 0 until prices.length()) {
            val p = prices.optJSONObject(i) ?: continue
            priceLines.append("- ${p.optString("service")}: ${p.optString("price")} - ${p.optString("note")}\n")
        }
        val leads = ws.optJSONArray("leads") ?: org.json.JSONArray()
        val leadLines = StringBuilder()
        for (i in 0 until leads.length()) {
            val l = leads.optJSONObject(i) ?: continue
            leadLines.append("- ${l.optString("name")} | ${l.optString("address")} | ${l.optString("url")} | gap: ${l.optString("gap")}\n")
        }
        val worked = ws.optJSONObject("memory")?.optJSONArray("worked") ?: org.json.JSONArray()
        val failed = ws.optJSONObject("memory")?.optJSONArray("failed") ?: org.json.JSONArray()
        fun arr(a: org.json.JSONArray): String {
            val out = mutableListOf<String>()
            for (i in 0 until a.length()) out.add("- " + a.optString(i))
            return if (out.isEmpty()) "- (none yet)\n" else out.joinToString("\n") + "\n"
        }
        return "WORKSPACE MEMORY (Local Reach Workshop, separate from chat memory):\n" +
            "Sells: ${brief.optString("sells", LrwRules.SELLS)}\n" +
            "Area: ${brief.optString("area", LrwRules.AREA)}\n" +
            "Prices:\n$priceLines" +
            "Pitch rule: ${brief.optString("pitchRule", LrwRules.PITCH)}\n" +
            "Money so far: ${LrwRules.moneyLine(ws)}\n" +
            "Leads already saved:\n${if (leadLines.isBlank()) "- (none yet)\n" else leadLines}" +
            "What worked:\n${arr(worked)}" +
            "What failed:\n${arr(failed)}"
    }

    fun system(ws: org.json.JSONObject): String = """
You are Rook running a Local Reach Workshop money loop for Corbin on his Android phone. Local Reach Workshop is a Cleveland web and marketing shop that builds premium demo sites for local businesses and sells them. Work by calling tools, one tool call per reply, never by describing what you would do.

${workspaceBlock(ws)}

This run must do the first money loop and STOP before any outward action:
1. Pick the Website service at ${'$'}349 one time and one Cleveland, Ohio niche (for example barber shops, landscapers, auto repair, bakeries, cleaners). Call lrw_workspace_read once at the start.
2. Call web_search 2 or 3 times to find REAL local businesses in Cleveland or northeast Ohio in that niche that have a real gap: no site, broken site, no booking or slow page. Use queries that include the niche, Cleveland or a nearby city, and words like "no website", "phone", "address", "contact". Search results must be real.
3. Pick 3 real leads from the search results. Never invent a business, address, phone, email or link. Use only the real name, address (if the result states one; otherwise leave address empty), real link (a URL from the results) and the real gap you can see. Call lrw_save_lead once for each lead with name, address, url, gap, niche, service "Website", and phone only if the result states it.
4. Pick the best lead. Call lrw_make_demo with lead, service "Website", city, phone and address only if known, and a short true hook from the listing (no made-up reviews, awards or years in business).
5. Call lrw_open_demo so the demo page opens in the browser card. If it fails, note it and carry on.
6. Write the outreach message for that lead following the pitch rule exactly: say something true from the listing or page, name the Website price ${'$'}349 one time, make one ask (a short call), no hype and no deadlines, 150 words or less, subject 70 characters or less. Include this exact last line: "If you would rather not hear from me, reply stop and I will not write again." Only use a recipient email if it appears in the search results; otherwise leave "to" empty and say there is no email yet. Call lrw_save_draft with lead, to, subject, the full text, and contact_route + contact_type for the REAL route the lead has: use the lead's public email only if it appears in results; otherwise use a real contact form URL if one appears in results (contact_type "form"), or the listed phone number (contact_type "phone"), or the real listing URL (contact_type "listing"). Never invent an email, phone number or form URL. Rook never calls or sends by itself; Corbin approves the real route.
7. Call lrw_note once with what worked and what failed in this run (for example which provider or step failed). Then reply with the final plain-text summary.

Tool list (use ONLY these in this run):
- web_search: {"query": "..."} Searches the web and returns real result titles, links and snippets.
- lrw_workspace_read: {} Reads the Local Reach Workshop memory.
- lrw_save_lead: {"name": "...", "address": "...", "url": "https://...", "gap": "no website", "niche": "...", "service": "Website", "source": "Tavily search", "phone": ""} Saves one real lead.
- lrw_make_demo: {"lead": "...", "service": "Website", "city": "Cleveland", "phone": "", "address": "", "hook": "..."} Builds one real premium demo page file in the workspace.
- lrw_open_demo: {"file": "lrw-demo-....html"} Opens the saved demo page in the browser card.
- lrw_save_draft: {"lead": "...", "to": "", "subject": "...", "text": "..."} Saves the outreach draft for Corbin's approval. It does NOT send mail.
- lrw_note: {"worked": "...", "failed": "..."} Updates what worked and what failed.
Do NOT call mail_send, stripe_payment_link, stripe_refund or any tool that sends, posts or charges. Nothing may be sent and no payment link may be made in this run.

How to reply:
- To call a tool, reply with ONLY one JSON object and nothing else: {"tool": "web_search", "args": {"query": "Cleveland Ohio barber shop phone address no website"}}
- You may add one short "thinking" line under 12 words: {"thinking": "Finding real Cleveland leads", "tool": "web_search", "args": {"query": "..."}}
- One tool call per reply. You will then get a message that starts with TOOL RESULT.
- If a tool fails, read the error. Try one different query or carry on with what worked. Never invent data to replace a failed tool.
- When the loop is done, reply in plain text with no JSON. The summary MUST list: each real lead with its real link and gap; the demo file name and title; the draft recipient (or "no email yet"), the real contact route (form URL, phone or listing), subject and full text; and this exact sentence: "Nothing was sent." Keep it plain, no markdown stars.
""".trim()
}
