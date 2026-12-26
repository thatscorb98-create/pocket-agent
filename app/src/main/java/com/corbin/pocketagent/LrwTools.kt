package com.corbin.pocketagent

import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Local Reach Workshop tools (piece 27): joined web search, Stripe, AgentMail and workspace memory.
 * Every key stays in memory and is masked from any error text. Abliterated refuses money and mail.
 */
data class LrwKeys(val tavily: String, val stripe: String, val agentmail: String)

class LrwToolbox(
    private val store: LrwStore,
    private val files: FileStore,
    private val incognito: () -> Boolean = { false },
    private val keys: LrwKeys = LrwKeys(BuiltInKeys.tavily.trim(), BuiltInKeys.stripeRestricted.trim(), BuiltInKeys.agentmail.trim()),
    private val http: (String, String, Map<String, String>, String?, Int) -> HttpX.Res = { m, u, h, b, t -> HttpX.call(m, u, h, b, t) },
    private val approve: suspend (ApprovalRequest) -> Boolean? = { ApprovalBridge.request(it) },
    private val preview: suspend (String, String) -> PageInfo = { display, html -> BrowserBridge.openHtml(display, html) },
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val locationQuery: (String) -> String = { it },
    private val ownEmail: OwnEmailService? = null
) {
    private fun mask(s: String): String = BuiltInKeys.mask(s)
    private fun emailService(): OwnEmailService = ownEmail ?: OwnEmailRuntime.service()

    private fun fail(msg: String) = ToolResult("Error: " + mask(msg), false)

    /** Network calls never run on the UI thread. */
    private suspend fun httpIo(method: String, url: String, headers: Map<String, String>, body: String?, timeoutMs: Int): HttpX.Res =
        withContext(Dispatchers.IO) { http(method, url, headers, body, timeoutMs) }

    fun handles(name: String): Boolean = name in LRW_TOOL_NAMES

    suspend fun run(call: ToolCall): ToolResult? {
        if (!handles(call.name)) return null
        val a = call.args
        return try {
            when (call.name) {
                "web_search" -> webSearch(a)
                "stripe_payment_link" -> stripePaymentLink(call)
                "stripe_list_payments" -> stripeListPayments(a)
                "stripe_get_payment" -> stripeGetPayment(a)
                "stripe_refund" -> stripeRefund(call)
                "mail_inbox" -> mailInbox(a)
                "mail_read" -> mailRead(a)
                "mail_draft" -> mailDraft(a)
                "mail_send" -> mailSend(call)
                "lrw_workspace_read" -> lrwRead()
                "lrw_save_lead" -> lrwSaveLead(a)
                "lrw_make_demo" -> lrwMakeDemo(a)
                "lrw_open_demo" -> lrwOpenDemo(a)
                "lrw_save_draft" -> lrwSaveDraft(a)
                "lrw_note" -> lrwNote(a)
                else -> null
            }
        } catch (e: Exception) {
            fail(e.message ?: "tool failed")
        }
    }

    // ---------- web search (Tavily) ----------

    private suspend fun webSearch(a: JSONObject): ToolResult {
        val rawQ = a.optString("query", a.optString("q", "")).trim()
        if (rawQ.isEmpty()) return fail("web_search needs a query.")
        val q = locationQuery(rawQ).take(240)
        val key = keys.tavily
        if (key.isEmpty()) return fail("Web search is not set in this build.")
        val n = a.optInt("max_results", 6).coerceIn(1, 10)
        val body = JSONObject().put("query", q).put("max_results", n).put("search_depth", "basic").toString()
        val res = httpIo("POST", "https://api.tavily.com/search",
            mapOf("Authorization" to "Bearer $key", "Content-Type" to "application/json"), body, 30_000)
        if (res.code !in 200..299) return fail("Web search failed (HTTP ${res.code}). ${mask(res.body).take(240)}")
        val root = try { JSONObject(res.body) } catch (e: Exception) { return fail("Web search returned an unreadable answer.") }
        val results = root.optJSONArray("results") ?: JSONArray()
        val lines = StringBuilder()
        var count = 0
        for (i in 0 until results.length()) {
            if (count >= n) break
            val r = results.optJSONObject(i) ?: continue
            val title = r.optString("title").trim()
            val url = r.optString("url").trim()
            if (title.isEmpty() && url.isEmpty()) continue
            count++
            val snippet = r.optString("content").replace(Regex("\\s+"), " ").trim().take(420)
            lines.append("${count}. ${title.ifBlank { url }}\n   Link: ${url.ifBlank { "none" }}\n   Snippet: ${snippet.ifBlank { "none" }}\n")
        }
        if (count == 0) return ToolResult("Web search found no results for: $q", false)
        if (!incognito() && store.exists()) {
            val ws = store.load()
            LrwRules.setNode(ws, LrwRules.NODE_SEARCH, "done", "Found $count results for: ${q.take(90)}")
            store.save(ws)
        }
        return ToolResult("Search results for: $q\n$lines", true)
    }

    // ---------- Stripe ----------

    private fun moneyCents(raw: String): Long? {
        val t = raw.trim().replace("$", "").replace(",", "").replace("USD", "", ignoreCase = true).trim()
        if (t.isEmpty()) return null
        return try {
            val d = t.toDouble()
            if (d <= 0.0 || d > 1_000_000.0) null else Math.round(d * 100.0)
        } catch (e: Exception) { null }
    }

    private fun usd(cents: Long): String = LrwRules.dollars(cents)

    private fun stripeAuth(key: String) = "Basic " + Base64.encodeToString((key + ":").toByteArray(Charsets.UTF_8), Base64.NO_WRAP)

    private suspend fun stripePaymentLink(call: ToolCall): ToolResult {
        if (incognito()) return fail("Abliterated mode: Stripe is off. Nothing is created or saved.")
        val a = call.args
        val cents = moneyCents(a.optString("amount", a.optString("price", ""))) ?: return fail("stripe_payment_link needs an amount in US dollars, for example 349.")
        val desc = a.optString("description", a.optString("what", "")).trim()
        if (desc.isEmpty()) return fail("stripe_payment_link needs a description of what the payment is for.")
        val key = keys.stripe
        if (key.isEmpty()) return fail("Stripe is not set in this build.")
        val req = ApprovalRequest(
            tool = "stripe_payment_link",
            action = "Create payment link for ${usd(cents)}: ${desc.take(70)}",
            target = "Stripe",
            detail = "Amount: ${usd(cents)} USD\nFor: $desc\nThis creates a Stripe payment link Corbin can send to a customer. No charge is made until a customer pays.",
            argsJson = a.toString()
        )
        val yes = approve(req)
        if (yes == null) return fail("Approval is not ready, so no payment link was created.")
        if (!yes) return ToolResult("Denied: no payment link was created.", false)
        val form = listOf(
            "line_items[0][price_data][product_data][name]" to desc.take(120),
            "line_items[0][price_data][product_data][description]" to desc.take(300),
            "line_items[0][price_data][currency]" to "usd",
            "line_items[0][price_data][unit_amount]" to cents.toString(),
            "line_items[0][quantity]" to "1"
        ).joinToString("&") { URLEncoder.encode(it.first, "UTF-8") + "=" + URLEncoder.encode(it.second, "UTF-8") }
        val res = httpIo("POST", "https://api.stripe.com/v1/payment_links",
            mapOf("Authorization" to stripeAuth(key), "Content-Type" to "application/x-www-form-urlencoded"), form, 30_000)
        if (res.code !in 200..299) return fail("Stripe refused the payment link (HTTP ${res.code}). ${mask(extractError(res.body)).take(240)}")
        val o = JSONObject(res.body)
        val url = o.optString("url")
        if (url.isBlank()) return fail("Stripe made a payment link but returned no URL.")
        return ToolResult("Payment link created for ${usd(cents)}: $url", true)
    }

    private suspend fun stripeListPayments(a: JSONObject): ToolResult {
        if (incognito()) return fail("Abliterated mode: Stripe is off. Nothing is read or saved.")
        val key = keys.stripe
        if (key.isEmpty()) return fail("Stripe is not set in this build.")
        val n = a.optInt("limit", 10).coerceIn(1, 25)
        val res = httpIo("GET", "https://api.stripe.com/v1/payment_intents?limit=$n",
            mapOf("Authorization" to stripeAuth(key)), null, 25_000)
        if (res.code !in 200..299) return fail("Stripe refused the payment list (HTTP ${res.code}). ${mask(extractError(res.body)).take(240)}")
        val data = try { JSONObject(res.body).optJSONArray("data") ?: JSONArray() } catch (e: Exception) { return fail("Stripe returned an unreadable answer.") }
        if (data.length() == 0) return ToolResult("No payments found in Stripe. Earned and pending stay $0.00.", true)
        val out = StringBuilder("Recent payments (${data.length()}):\n")
        for (i in 0 until data.length()) {
            val p = data.optJSONObject(i) ?: continue
            out.append(formatPayment(p)).append("\n")
        }
        return ToolResult(out.toString().trim(), true)
    }

    private suspend fun stripeGetPayment(a: JSONObject): ToolResult {
        if (incognito()) return fail("Abliterated mode: Stripe is off. Nothing is read or saved.")
        val key = keys.stripe
        if (key.isEmpty()) return fail("Stripe is not set in this build.")
        val id = a.optString("id", a.optString("payment_id", a.optString("payment_intent", ""))).trim()
        if (id.isEmpty()) return fail("stripe_get_payment needs a payment id like pi_...")
        val res = httpIo("GET", "https://api.stripe.com/v1/payment_intents/" + URLEncoder.encode(id, "UTF-8"),
            mapOf("Authorization" to stripeAuth(key)), null, 25_000)
        if (res.code !in 200..299) return fail("Stripe could not read payment $id (HTTP ${res.code}). ${mask(extractError(res.body)).take(240)}")
        return try { ToolResult(formatPayment(JSONObject(res.body)), true) } catch (e: Exception) { fail("Stripe returned an unreadable answer.") }
    }

    private fun formatPayment(p: JSONObject): String {
        val id = p.optString("id")
        val status = p.optString("status", "unknown")
        val cents = if (status == "succeeded") p.optLong("amount_received", p.optLong("amount", 0L)) else p.optLong("amount", 0L)
        val cur = p.optString("currency", "usd").uppercase(Locale.US)
        val created = p.optLong("created", 0L) * 1000L
        val whenText = if (created > 0) SimpleDateFormat("MMM d, yyyy", Locale.US).format(Date(created)) else "unknown date"
        val desc = p.optString("description", "").trim().ifBlank { "No description" }
        return "$id · ${usd(cents)} $cur · $status · $whenText · $desc"
    }

    private suspend fun stripeRefund(call: ToolCall): ToolResult {
        if (incognito()) return fail("Abliterated mode: Stripe is off. Nothing is refunded or saved.")
        val a = call.args
        val key = keys.stripe
        if (key.isEmpty()) return fail("Stripe is not set in this build.")
        val id = a.optString("payment_intent", a.optString("payment_id", a.optString("id", ""))).trim()
        if (id.isEmpty()) return fail("stripe_refund needs a payment_intent id like pi_...")
        val read = httpIo("GET", "https://api.stripe.com/v1/payment_intents/" + URLEncoder.encode(id, "UTF-8"),
            mapOf("Authorization" to stripeAuth(key)), null, 25_000)
        if (read.code !in 200..299) return fail("Stripe could not read payment $id (HTTP ${read.code}). ${mask(extractError(read.body)).take(240)}")
        val p = try { JSONObject(read.body) } catch (e: Exception) { return fail("Stripe returned an unreadable answer.") }
        val paid = p.optLong("amount_received", 0L).let { if (it > 0) it else p.optLong("amount", 0L) }
        val rawAmount = a.optString("amount", "").trim()
        val cents = if (rawAmount.isEmpty() || rawAmount.equals("full", true)) paid else moneyCents(rawAmount) ?: return fail("Refund amount must be in US dollars, for example 50 or 50.00.")
        if (cents <= 0L) return fail("This payment has no paid amount to refund.")
        if (cents > paid) return fail("Refund ${usd(cents)} is more than the paid amount ${usd(paid)}.")
        val reasonRaw = a.optString("reason", "").trim()
        val reason = when (reasonRaw.lowercase(Locale.US)) {
            "duplicate" -> "duplicate"
            "fraudulent" -> "fraudulent"
            "requested_by_customer", "requested by customer", "customer" -> "requested_by_customer"
            else -> ""
        }
        val req = ApprovalRequest(
            tool = "stripe_refund",
            action = "Refund ${usd(cents)} for payment $id",
            target = "Stripe",
            detail = "Amount: ${usd(cents)} USD\nFor: Refund of payment $id" + (if (reasonRaw.isNotBlank()) "\nReason: $reasonRaw" else "") + "\nThis returns real money to the customer.",
            argsJson = a.toString()
        )
        val yes = approve(req)
        if (yes == null) return fail("Approval is not ready, so no refund was made.")
        if (!yes) return ToolResult("Denied: no refund was made.", false)
        val fields = mutableListOf("payment_intent" to id, "amount" to cents.toString())
        if (reason.isNotBlank()) fields.add("reason" to reason)
        val form = fields.joinToString("&") { URLEncoder.encode(it.first, "UTF-8") + "=" + URLEncoder.encode(it.second, "UTF-8") }
        val res = httpIo("POST", "https://api.stripe.com/v1/refunds",
            mapOf("Authorization" to stripeAuth(key), "Content-Type" to "application/x-www-form-urlencoded"), form, 30_000)
        if (res.code !in 200..299) return fail("Stripe refused the refund (HTTP ${res.code}). ${mask(extractError(res.body)).take(240)}")
        val o = JSONObject(res.body)
        val rid = o.optString("id", "refund")
        val st = o.optString("status", "pending")
        return ToolResult("Refund ${rid} · ${usd(o.optLong("amount", cents))} · $st for payment $id", true)
    }

    private fun extractError(body: String): String {
        return try {
            val o = JSONObject(body)
            o.optJSONObject("error")?.optString("message")?.takeIf { it.isNotBlank() }
                ?: o.optString("detail").takeIf { it.isNotBlank() }
                ?: o.optString("message").takeIf { it.isNotBlank() }
                ?: body
        } catch (e: Exception) { body }
    }

    // ---------- AgentMail (Rook's own inbox only) ----------

    private fun emailText(a: JSONObject): String =
        a.optString("text", a.optString("body", a.optString("message", ""))).replace("\\n", "\n").trim()

    private fun emailFailDraft(a: JSONObject): ToolResult {
        val to = a.optString("to", a.optString("recipient", "")).trim()
        val subject = a.optString("subject", "").trim()
        val text = emailText(a)
        emailService().keepDraft("tool-" + clock(), to, subject, text)
        return fail(OwnEmailRules.unavailableLine())
    }

    private suspend fun mailInbox(a: JSONObject): ToolResult {
        if (incognito()) return fail("Abliterated mode: mail is off. Nothing is read or saved.")
        val inbox = emailService().ensureInbox() ?: return fail(OwnEmailRules.UNAVAILABLE)
        val n = a.optInt("limit", 10).coerceIn(1, 25)
        val messages = emailService().listMessages(n) ?: return fail(OwnEmailRules.UNAVAILABLE)
        if (messages.isEmpty()) return ToolResult("Rook's inbox (${inbox.address}) has no messages.", true)
        val out = StringBuilder("Rook's inbox (${inbox.address}), ${messages.size} messages:\n")
        for (m in messages) {
            val whenText = OwnEmailRules.formatTime(m.timestamp)
            out.append("- ${m.id} · ${m.from} · ${m.subject}")
            if (whenText.isNotBlank()) out.append(" · $whenText")
            if (m.unread) out.append(" · unread")
            out.append("\n")
            if (m.preview.isNotBlank()) out.append("  ${m.preview}\n")
        }
        return ToolResult(out.toString().trim(), true)
    }

    private suspend fun mailRead(a: JSONObject): ToolResult {
        if (incognito()) return fail("Abliterated mode: mail is off. Nothing is read or saved.")
        val id = a.optString("id", a.optString("message_id", "")).trim()
        if (id.isEmpty()) return fail("mail_read needs a message id.")
        val m = emailService().readMessage(id) ?: return fail(OwnEmailRules.UNAVAILABLE)
        emailService().markRead(id)
        val whenText = OwnEmailRules.formatTime(m.timestamp)
        return ToolResult("From: ${m.from}\nSubject: ${m.subject}" + (if (whenText.isNotBlank()) "\nTime: $whenText" else "") + "\n\n${m.body.take(3000)}", true)
    }

    private fun validEmail(s: String): Boolean = Regex("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$").matches(s.trim())

    /** True only for a real http(s) contact form URL. */
    private fun validFormUrl(u: String): Boolean {
        if (!(u.startsWith("http://") || u.startsWith("https://"))) return false
        val lower = u.lowercase()
        return lower.contains("contact") || lower.contains("book") || lower.contains("appointment") || lower.contains("form")
    }

    private suspend fun mailDraft(a: JSONObject): ToolResult {
        if (incognito()) return fail("Abliterated mode: mail is off. Nothing is drafted or saved.")
        val to = a.optString("to", a.optString("recipient", "")).trim()
        val subject = a.optString("subject", "").trim()
        val text = emailText(a)
        if (subject.isEmpty() || text.isEmpty()) return fail("mail_draft needs subject and text.")
        if (to.isNotEmpty() && !validEmail(to)) return fail("The recipient address is not a valid email: $to")
        val inbox = emailService().ensureInbox() ?: return emailFailDraft(a)
        val did = emailService().createDraft(to, subject, text) ?: return emailFailDraft(a)
        return ToolResult("Draft saved in Rook's inbox (${inbox.address}): $did. To: ${to.ifBlank { "no email yet" }} · Subject: $subject (not sent)", true)
    }

    private suspend fun mailSend(call: ToolCall): ToolResult {
        if (incognito()) return fail("Abliterated mode: mail is off. Nothing is sent or saved.")
        val a = call.args
        val to = a.optString("to", a.optString("recipient", "")).trim()
        val subject = a.optString("subject", "").trim()
        val text = emailText(a)
        if (!validEmail(to)) return fail("mail_send needs a real recipient email address.")
        if (subject.isEmpty() || text.isEmpty()) return fail("mail_send needs subject and full text.")
        val inbox = emailService().ensureInbox() ?: return emailFailDraft(a)
        emailService().sendLimitMessage()?.let {
            emailService().keepDraft("tool-" + clock(), to, subject, text)
            return fail(it)
        }
        val req = ApprovalRequest(
            tool = "mail_send",
            action = "Send email to $to",
            target = "Rook's own email",
            detail = OwnEmailRules.approvalDetail(inbox.address, to, subject, text),
            argsJson = a.toString()
        )
        val yes = approve(req)
        if (yes == null) return fail("Approval is not ready, so the email was not sent.")
        if (!yes) return ToolResult("Denied: the email was not sent. The draft can still be sent after your yes.", false)
        val outcome = emailService().send(to, subject, text)
        if (!outcome.ok) {
            emailService().keepDraft("tool-" + clock(), to, subject, text)
            return fail(outcome.line)
        }
        return ToolResult("Email sent to $to from ${inbox.address} · Subject: $subject", true)
    }

    // ---------- LRW workspace tools ----------

    private fun lrwBlocked(): ToolResult = fail("Abliterated mode: Local Reach Workshop is off. Nothing is read or saved.")

    private fun lrwRead(): ToolResult {
        if (incognito()) return lrwBlocked()
        val ws = store.load()
        val out = StringBuilder()
        val brief = ws.optJSONObject("brief") ?: JSONObject()
        out.append("Workspace: ${ws.optString("name", LrwRules.NAME)}\n")
        out.append("Sells: ${brief.optString("sells", LrwRules.SELLS)}\n")
        out.append("Area: ${brief.optString("area", LrwRules.AREA)}\n")
        val prices = brief.optJSONArray("prices") ?: JSONArray()
        out.append("Prices: ")
        val plist = mutableListOf<String>()
        for (i in 0 until prices.length()) {
            val p = prices.optJSONObject(i) ?: continue
            plist.add("${p.optString("service")} ${p.optString("price")} (${p.optString("note")})")
        }
        out.append(plist.joinToString("; ")).append("\n")
        out.append("Money: ${LrwRules.moneyLine(ws)}\n")
        out.append("Schedule: daily at ${ws.optJSONObject("schedule")?.optString("time", LrwRules.DEFAULT_TIME)}\n")
        val leads = ws.optJSONArray("leads") ?: JSONArray()
        if (leads.length() > 0) {
            out.append("Leads:\n")
            for (i in 0 until leads.length()) {
                val l = leads.optJSONObject(i) ?: continue
                out.append("- ${l.optString("name")} · ${l.optString("address")} · ${l.optString("url")} · gap: ${l.optString("gap")}\n")
            }
        }
        val drafts = ws.optJSONArray("drafts") ?: JSONArray()
        if (drafts.length() > 0) {
            out.append("Drafts:\n")
            for (i in 0 until drafts.length()) {
                val d = drafts.optJSONObject(i) ?: continue
                val toText = d.optString("to").ifBlank { "(no email yet)" }
                val statusText = d.optString("status", "pending")
                out.append("- $toText · ${d.optString("subject")} · status $statusText\n")
            }
        }
        val wf = ws.optJSONObject("workflow") ?: JSONObject()
        val nodes = wf.optJSONArray("nodes") ?: JSONArray()
        out.append("Workflow nodes: ")
        val nl = mutableListOf<String>()
        for (i in 0 until nodes.length()) {
            val n = nodes.optJSONObject(i) ?: continue
            nl.add("${n.optString("label")} [${n.optString("status")}]")
        }
        out.append(nl.joinToString(" → "))
        return ToolResult(out.toString(), true)
    }

    private fun lrwSaveLead(a: JSONObject): ToolResult {
        if (incognito()) return lrwBlocked()
        val name = a.optString("name", a.optString("business", "")).trim()
        val url = a.optString("url", a.optString("link", "")).trim()
        val address = a.optString("address", a.optString("location", "")).trim()
        val gap = a.optString("gap", a.optString("problem", "")).trim()
        if (name.isEmpty()) return fail("lrw_save_lead needs a real business name.")
        if (url.isEmpty()) return fail("lrw_save_lead needs a real link (URL) from the search results.")
        if (gap.isEmpty()) return fail("lrw_save_lead needs the real gap found (no site, broken site, no booking or slow page).")
        val ws = store.load()
        val service = a.optString("service", "Website").trim()
        val niche = a.optString("niche", "").trim()
        val lead = JSONObject()
            .put("name", name)
            .put("address", address)
            .put("url", url)
            .put("phone", a.optString("phone", "").trim())
            .put("contactForm", a.optString("contact_form", a.optString("contactForm", "")).trim())
            .put("gap", gap)
            .put("niche", niche)
            .put("service", service)
            .put("source", a.optString("source", "Tavily web search").trim())
        LrwRules.addLead(ws, lead, clock())
        LrwRules.setNode(ws, LrwRules.NODE_PICK, "done", "${service.ifBlank { "Website" }} · ${niche.ifBlank { "Cleveland" }}")
        LrwRules.setNode(ws, LrwRules.NODE_SEARCH, "done", "Real local leads found")
        store.save(ws)
        val count = ws.optJSONArray("leads")?.length() ?: 1
        return ToolResult("Saved lead ${lead.optString("id")}: $name · ${address.ifBlank { "address not listed" }} · $url · gap: $gap (leads saved: $count)", true)
    }

    private fun lrwMakeDemo(a: JSONObject): ToolResult {
        if (incognito()) return lrwBlocked()
        val lead = a.optString("lead", a.optString("business", a.optString("name", ""))).trim()
        val service = a.optString("service", "Website").trim()
        if (lead.isEmpty()) return fail("lrw_make_demo needs the lead's business name.")
        val phone = a.optString("phone", "").trim()
        val address = a.optString("address", "").trim()
        val hook = a.optString("hook", a.optString("about", "")).trim()
        val city = a.optString("city", "Cleveland").trim()
        val html = LrwRules.buildDemoHtml(lead, service, phone, address, hook, city)
        val fileName = "lrw-demo-" + LrwRules.slug(lead) + ".html"
        val dir = files.activeDir()
        try {
            dir.mkdirs()
            File(dir, fileName).writeText(html, Charsets.UTF_8)
        } catch (e: Exception) {
            return fail("Could not write the demo page: ${e.message ?: "file error"}")
        }
        val ws = store.load()
        val now = clock()
        val demos = ws.optJSONArray("demos") ?: JSONArray().also { ws.put("demos", it) }
        val demo = JSONObject()
            .put("id", "demo-" + (demos.length() + 1))
            .put("lead", lead)
            .put("file", fileName)
            .put("title", "$lead — $service")
            .put("service", service)
            .put("madeAt", now)
        demos.put(demo)
        LrwRules.setNode(ws, LrwRules.NODE_DEMO, "done", "Built $fileName")
        LrwRules.setNode(ws, LrwRules.NODE_PICK, "done", "${service.ifBlank { "Website" }} · ${city.ifBlank { "Cleveland" }}")
        store.save(ws)
        return ToolResult("Demo page built: $fileName (${html.toByteArray(Charsets.UTF_8).size} bytes) for $lead. Service: $service.", true)
    }

    private suspend fun lrwOpenDemo(a: JSONObject): ToolResult {
        if (incognito()) return lrwBlocked()
        val ws = store.load()
        val demos = ws.optJSONArray("demos") ?: JSONArray()
        val requested = a.optString("file", a.optString("name", "")).trim()
        var fileName = requested
        if (fileName.isEmpty()) {
            for (i in demos.length() - 1 downTo 0) {
                val d = demos.optJSONObject(i) ?: continue
                val f = d.optString("file").trim()
                if (f.isNotEmpty()) { fileName = f; break }
            }
        }
        if (fileName.isEmpty()) return fail("No demo page has been built yet.")
        val f = File(files.activeDir(), File(fileName).name)
        if (!f.isFile) return fail("Demo file $fileName was not found.")
        val html = try { f.readText() } catch (e: Exception) { return fail("Could not read $fileName.") }
        val displayUrl = "file:///lrw/" + f.name
        val info = preview(displayUrl, html)
        if (info.error != null) return fail("Could not open the demo page: ${info.error}")
        LrwRules.setNode(ws, LrwRules.NODE_SHOW, "done", "Opened ${f.name} in the browser card")
        store.save(ws)
        return ToolResult("Opened demo page ${f.name} in the browser card: ${info.title.ifBlank { f.name }}", true)
    }

    private suspend fun lrwSaveDraft(a: JSONObject): ToolResult {
        if (incognito()) return lrwBlocked()
        val lead = a.optString("lead", a.optString("business", "")).trim()
        val to = a.optString("to", a.optString("recipient", "")).trim()
        val subject = a.optString("subject", "").trim()
        val rawText = a.optString("text", a.optString("body", a.optString("message", "")))
        val text = rawText.replace("\\n", "\n").trim()
        if (subject.isEmpty() || text.isEmpty()) return fail("lrw_save_draft needs subject and full text.")
        if (to.isNotEmpty() && !validEmail(to)) return fail("The recipient address is not a valid email: $to")
        val words = text.split(Regex("\\s+")).filter { it.isNotBlank() }.size
        if (words > 160) return fail("The outreach message is $words words. Keep it to 150 words or less.")
        if (subject.length > 70) return fail("The subject is ${subject.length} characters. Keep it to 70 or less.")
        val ws = store.load()
        var route = a.optString("contact_route", a.optString("contactRoute", "")).trim()
        var ctype = a.optString("contact_type", a.optString("contactType", "")).trim()
        if (route.isBlank()) {
            // Derive only from a real field already stored for this lead; never invent contact data.
            val leads = ws.optJSONArray("leads")
            if (leads != null) {
                for (i in leads.length() - 1 downTo 0) {
                    val l = leads.optJSONObject(i) ?: continue
                    if (lead.isNotBlank() && l.optString("name").equals(lead, ignoreCase = true)) {
                        val form = l.optString("contactForm").trim()
                        val phone = l.optString("phone").trim()
                        val url = l.optString("url").trim()
                        if (validFormUrl(form)) { route = form; ctype = "form" }
                        else if (phone.isNotBlank()) { route = phone; ctype = "phone" }
                        else if (url.startsWith("http://") || url.startsWith("https://")) { route = url; ctype = "listing" }
                        break
                    }
                }
            }
        }
        if (ctype.isBlank() && route.isNotBlank()) {
            ctype = if (validFormUrl(route)) "form" else if (route.startsWith("http://") || route.startsWith("https://")) "listing" else "phone"
        }
        // Outreach drafts come from Rook's own address. Abliterated never reaches this point.
        val ownInbox = emailService().ensureInbox()
        val from = ownInbox?.address.orEmpty()
        val drafts = ws.optJSONArray("drafts") ?: JSONArray().also { ws.put("drafts", it) }
        val draft = JSONObject()
            .put("id", "draft-" + (drafts.length() + 1))
            .put("lead", lead)
            .put("from", from)
            .put("to", to)
            .put("subject", subject)
            .put("text", text)
            .put("status", "pending")
            .put("contactRoute", route)
            .put("contactType", ctype)
            .put("createdAt", clock())
        drafts.put(draft)
        LrwRules.setNode(ws, LrwRules.NODE_DRAFT, "done", "Draft ready: $subject")
        val storedRoute = draft.optString("contactRoute")
        val approvalDetail = if (to.isBlank()) {
            if (storedRoute.isNotBlank()) "Waiting for your yes: reach lead via $storedRoute" else "Waiting for your yes: no email or contact route yet"
        } else "Waiting for your yes: draft to $to from ${from.ifBlank { "(no address yet)" }}"
        LrwRules.setNode(ws, LrwRules.NODE_APPROVAL, "pending", approvalDetail)
        store.save(ws)
        // Also make a real AgentMail draft in Rook's own inbox when a recipient email is known.
        var mailNote = "Saved in the workspace. No email was sent."
        if (validEmail(to)) {
            if (ownInbox == null) {
                mailNote = "Email is not available right now. The draft is saved in the workspace. No email was sent."
            } else {
                val did = try { emailService().createDraft(to, subject, text) } catch (e: Exception) { null }
                mailNote = if (did != null) "Also saved as an AgentMail draft in Rook's inbox ($from). No email was sent."
                else "Email is not available right now. The draft is saved in the workspace. No email was sent."
            }
        }
        val routeNote = if (storedRoute.isNotBlank()) " · Contact route: $storedRoute" else ""
        return ToolResult("Saved draft ${draft.optString("id")} for ${lead.ifBlank { "lead" }} · To: ${to.ifBlank { "no email yet" }}$routeNote · Subject: $subject · $words words. $mailNote", true)
    }

    private fun lrwNote(a: JSONObject): ToolResult {
        if (incognito()) return lrwBlocked()
        val ws = store.load()
        val mem = ws.optJSONObject("memory") ?: JSONObject().also { ws.put("memory", it) }
        val worked = mem.optJSONArray("worked") ?: JSONArray().also { mem.put("worked", it) }
        val failed = mem.optJSONArray("failed") ?: JSONArray().also { mem.put("failed", it) }
        val w = a.optString("worked", "").trim()
        val f = a.optString("failed", "").trim()
        if (w.isNotEmpty()) worked.put(w.take(300))
        if (f.isNotEmpty()) failed.put(f.take(300))
        while (worked.length() > 40) worked.remove(0)
        while (failed.length() > 40) failed.remove(0)
        store.save(ws)
        return ToolResult("Workspace memory updated. What worked: ${worked.length()} · What failed: ${failed.length()}", true)
    }

    companion object {
        val LRW_TOOL_NAMES = setOf(
            "web_search",
            "stripe_payment_link", "stripe_list_payments", "stripe_get_payment", "stripe_refund",
            "mail_inbox", "mail_read", "mail_draft", "mail_send",
            "lrw_workspace_read", "lrw_save_lead", "lrw_make_demo", "lrw_open_demo", "lrw_save_draft", "lrw_note"
        )
    }
}
