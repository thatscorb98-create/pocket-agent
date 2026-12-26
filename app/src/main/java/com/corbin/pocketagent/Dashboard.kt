package com.corbin.pocketagent

import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Piece 29: Local Reach Workshop dashboard rules.
 * Pure JSON in, JSON out. Every number comes from the saved workspace only.
 * Unknown numbers are JSON null with a one-line reason; nothing is estimated.
 */
object DashboardRules {
    private val MONTHS = arrayOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
    private val utc: TimeZone = TimeZone.getTimeZone("UTC")

    private fun monthKey(ts: Long): String =
        SimpleDateFormat("yyyy-MM", Locale.US).apply { timeZone = utc }.format(Date(ts))

    private fun monthLabel(key: String): String {
        val parts = key.split("-")
        val y = parts.getOrNull(0)?.toIntOrNull() ?: 0
        val m = parts.getOrNull(1)?.toIntOrNull() ?: 0
        return if (y > 0 && m in 1..12) "${MONTHS[m - 1]} $y" else key
    }

    private fun lastMonthKey(now: Long): String {
        val cal = Calendar.getInstance(utc).apply {
            timeInMillis = now
            set(Calendar.DAY_OF_MONTH, 1)
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            add(Calendar.MONTH, -1)
        }
        return monthKey(cal.timeInMillis)
    }

    fun durationText(ms: Long): String {
        val sec = (ms.coerceAtLeast(0L) / 1000L)
        return if (sec < 60) "${sec}s" else "${sec / 60}m ${String.format(Locale.US, "%02d", sec % 60)}s"
    }

    fun moneyText(cents: Long?): String = if (cents == null) "—" else LrwRules.dollars(cents)

    fun runFailed(r: JSONObject): Boolean {
        val st = r.optString("status").trim().lowercase(Locale.US)
        if (st == "failed" || st == "stopped" || st == "error") return true
        val s = r.optString("summary").trim().lowercase(Locale.US)
        if (s.isNotEmpty()) {
            val failedText = s.startsWith("run failed") || s.startsWith("run stopped") || s.startsWith("stopped by corbin") ||
                s.contains("run stopped:") || s.contains("could not run") || s.contains("off. nothing was read or written") ||
                s.contains("status: stopped early") || s.contains("stopped early. no money loop")
            if (failedText) return true
        }
        return false
    }

    private fun runIsAuto(r: JSONObject): Boolean {
        if (r.optBoolean("auto", false)) return true
        val t = r.optString("trigger").trim().lowercase(Locale.US)
        return t == "auto" || t == "alarm" || t == "service"
    }

    private fun runBody(r: JSONObject): String {
        val lines = mutableListOf<String>()
        lines.add("Trigger: ${r.optString("trigger", "manual")} · ${if (runFailed(r)) "Failed" else "Done"}")
        val ms = r.optLong("durationMs", 0L)
        lines.add(if (ms > 0L) "Length: ${durationText(ms)}" else "Length: not saved")
        if (r.has("leads") || r.has("demos") || r.has("drafts")) {
            lines.add("Leads ${r.optInt("leads")} · Demos ${r.optInt("demos")} · Drafts ${r.optInt("drafts")}")
        }
        val summary = r.optString("summary").trim()
        if (summary.isNotEmpty()) lines.add(summary.take(420))
        return lines.joinToString("\n")
    }

    private fun runDate(r: JSONObject): String {
        val at = r.optLong("at", 0L)
        if (at <= 0L) return "time not saved"
        return SimpleDateFormat("MMM d, yyyy HH:mm", Locale.US).apply { timeZone = utc }.format(Date(at))
    }

    private fun blank(): JSONObject = JSONObject().put("null", JSONObject.NULL).also { it.remove("null") }

    fun build(ws: JSONObject, now: Long = System.currentTimeMillis()): JSONObject {
        val money = ws.optJSONObject("money") ?: JSONObject()
        val earned = money.optLong("earnedCents", 0L).coerceAtLeast(0L)
        val pending = money.optLong("pendingCents", 0L).coerceAtLeast(0L)
        val leads = ws.optJSONArray("leads") ?: JSONArray()
        val demos = ws.optJSONArray("demos") ?: JSONArray()
        val drafts = ws.optJSONArray("drafts") ?: JSONArray()
        val runs = ws.optJSONArray("runs") ?: JSONArray()

        // ---- Money ----
        val allZero = earned == 0L && pending == 0L
        val curKey = monthKey(now)
        val prevKey = lastMonthKey(now)
        val moneyOut = JSONObject()
            .put("earnedCents", earned)
            .put("pendingCents", pending)
            .put("thisMonthKey", curKey)
            .put("lastMonthKey", prevKey)
            .put("note", if (allZero) "No Stripe payments yet. $0.00 is real." else "")
        if (allZero) {
            moneyOut.put("thisMonthCents", 0L)
            moneyOut.put("lastMonthCents", 0L)
            moneyOut.put("thisMonthReason", "")
            moneyOut.put("lastMonthReason", "")
        } else {
            moneyOut.put("thisMonthCents", JSONObject.NULL).put("thisMonthReason", "No payment dates are stored yet.")
            moneyOut.put("lastMonthCents", JSONObject.NULL).put("lastMonthReason", "No payment dates are stored yet.")
        }
        val dealsClosedRaw = if (money.has("dealsClosed") && !money.isNull("dealsClosed")) money.optInt("dealsClosed", 0) else null
        if (dealsClosedRaw != null && dealsClosedRaw > 0) {
            moneyOut.put("avgPerDealCents", Math.round(earned.toDouble() / dealsClosedRaw.toDouble()))
            moneyOut.put("avgPerDealReason", "From $dealsClosedRaw closed deals.")
        } else {
            moneyOut.put("avgPerDealCents", JSONObject.NULL)
            moneyOut.put("avgPerDealReason", if (earned == 0L && (dealsClosedRaw == null || dealsClosedRaw == 0)) "No closed deals yet."
                else "No closed deal count is stored yet.")
        }

        // ---- Funnel ----
        var sent = 0
        for (i in 0 until drafts.length()) {
            val d = drafts.optJSONObject(i) ?: continue
            if (d.optString("status").trim().lowercase(Locale.US) == "sent") sent++
        }
        val replies = if (ws.has("replies") && ws.optJSONArray("replies") != null) ws.optJSONArray("replies")!!.length() else null
        val deals = dealsClosedRaw
        val repliesReason = if (replies == null) "AgentMail replies are not stored in the workspace yet." else ""
        val dealsReason = if (deals == null) "Closed deals are not stored in the workspace yet." else ""
        fun pct(num: Int?, den: Int, denReason: String, numReason: String): JSONObject {
            val o = JSONObject()
            return when {
                num == null -> o.put("pct", JSONObject.NULL).put("reason", numReason)
                den <= 0 -> o.put("pct", JSONObject.NULL).put("reason", denReason)
                else -> o.put("pct", Math.round(num * 100.0 / den.toDouble()).toInt()).put("reason", "")
            }
        }
        val conv = JSONArray()
            .put(pct(demos.length(), leads.length(), "No leads yet.", "").put("from", "Leads").put("to", "Demos"))
            .put(pct(drafts.length(), demos.length(), "No demos yet.", "").put("from", "Demos").put("to", "Drafts"))
            .put(pct(sent, drafts.length(), "No drafts yet.", "").put("from", "Drafts").put("to", "Sent"))
            .put(pct(replies, sent, "No sent messages yet.", repliesReason).put("from", "Sent").put("to", "Replies"))
            .put(pct(deals, replies ?: 0, "No replies yet.", if (replies == null) repliesReason else dealsReason).put("from", "Replies").put("to", "Deals"))
        val funnel = JSONObject()
            .put("leads", leads.length())
            .put("demos", demos.length())
            .put("drafts", drafts.length())
            .put("sent", sent)
            .put("replies", if (replies == null) JSONObject.NULL else replies)
            .put("deals", if (deals == null) JSONObject.NULL else deals)
            .put("repliesReason", repliesReason)
            .put("dealsReason", dealsReason)
            .put("conversions", conv)

        // ---- Runs ----
        var failed = 0
        var auto = 0
        var manual = 0
        var durSum = 0L
        var durCount = 0
        var lastAt = 0L
        var lastResult = ""
        var lastTrigger = ""
        for (i in 0 until runs.length()) {
            val r = runs.optJSONObject(i) ?: continue
            if (runFailed(r)) failed++
            if (runIsAuto(r)) auto++ else manual++
            val ms = r.optLong("durationMs", 0L)
            if (ms > 0L) { durSum += ms; durCount++ }
            val at = r.optLong("at", 0L)
            if (at >= lastAt) {
                lastAt = at
                lastResult = r.optString("summary").trim().take(240)
                lastTrigger = r.optString("trigger", "manual")
            }
        }
        val runsOut = JSONObject()
            .put("total", runs.length())
            .put("done", runs.length() - failed)
            .put("failed", failed)
            .put("lastAt", lastAt)
            .put("lastResult", lastResult)
            .put("lastTrigger", lastTrigger)
            .put("auto", auto)
            .put("manual", manual)
            .put("durationRuns", durCount)
        if (durCount > 0) {
            runsOut.put("avgMs", Math.round(durSum.toDouble() / durCount.toDouble()))
            runsOut.put("avgReason", if (durCount < runs.length()) "From $durCount of ${runs.length()} runs with a saved length." else "From $durCount runs.")
        } else {
            runsOut.put("avgMs", JSONObject.NULL)
            runsOut.put("avgReason", "No saved run length yet.")
        }

        // ---- Work ----
        fun topLeadField(field: String, fallbackField: String?, emptyReason: String): Pair<JSONObject?, String> {
            val counts = LinkedHashMap<String, Int>()
            for (i in 0 until leads.length()) {
                val l = leads.optJSONObject(i) ?: continue
                var v = l.optString(field).trim()
                if (v.isEmpty() && fallbackField != null) v = l.optString(fallbackField).trim()
                if (v.isNotEmpty()) counts[v] = (counts[v] ?: 0) + 1
            }
            if (counts.isEmpty()) return Pair(null, emptyReason)
            val best = counts.entries.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key.lowercase(Locale.US) }).first()
            return Pair(JSONObject().put("label", best.key).put("count", best.value), "")
        }
        val (topNiche, topNicheReason) = topLeadField("niche", "service", "No niche or service is stored on leads yet.")
        val (topSource, topSourceReason) = topLeadField("source", null, "No lead source is stored yet.")
        var waitingYes = 0
        val waitingNames = HashSet<String>()
        for (i in 0 until drafts.length()) {
            val d = drafts.optJSONObject(i) ?: continue
            val st = d.optString("status", "pending").trim().lowercase(Locale.US)
            if (st == "pending" || st == "blocked") {
                val name = d.optString("lead").trim().lowercase(Locale.US)
                if (name.isNotEmpty()) waitingNames.add(name) else waitingYes++
            }
        }
        waitingYes += waitingNames.size
        val work = JSONObject()
            .put("topNiche", topNiche ?: JSONObject.NULL)
            .put("topNicheReason", topNicheReason)
            .put("topSource", topSource ?: JSONObject.NULL)
            .put("topSourceReason", topSourceReason)
            .put("waitingYes", waitingYes)

        // ---- Money over time ----
        val monthKeys = sortedSetOf<String>()
        for (i in 0 until runs.length()) {
            val at = runs.optJSONObject(i)?.optLong("at", 0L) ?: 0L
            if (at > 0L) monthKeys.add(monthKey(at))
        }
        val months = JSONArray()
        var chartReason = ""
        if (monthKeys.isEmpty()) {
            chartReason = if (allZero) "No runs or Stripe payments yet." else "No monthly breakdown is stored yet."
        } else if (!allZero) {
            chartReason = "Monthly money breakdown is not stored yet."
        }
        for (key in monthKeys) {
            val o = JSONObject().put("key", key).put("label", monthLabel(key)).put("runs", 0)
            if (allZero) o.put("earnedCents", 0L).put("pendingCents", 0L)
            else o.put("earnedCents", JSONObject.NULL).put("pendingCents", JSONObject.NULL)
            months.put(o)
        }
        for (i in 0 until runs.length()) {
            val r = runs.optJSONObject(i) ?: continue
            val at = r.optLong("at", 0L)
            if (at <= 0L) continue
            val key = monthKey(at)
            for (j in 0 until months.length()) {
                val m = months.optJSONObject(j) ?: continue
                if (m.optString("key") == key) {
                    m.put("runs", m.optInt("runs") + 1)
                    break
                }
            }
        }
        val chart = JSONObject()
            .put("months", months)
            .put("reason", chartReason)
            .put("zeroReal", allZero)
            .put("maxCents", if (allZero) 0L else 0L)

        return JSONObject()
            .put("generatedAt", now)
            .put("money", moneyOut)
            .put("funnel", funnel)
            .put("runs", runsOut)
            .put("work", work)
            .put("chart", chart)
    }

    /** Real items behind a dashboard number. Used by the phone detail dialog and desktop detail pane. */
    fun detail(ws: JSONObject, key: String, data: JSONObject = build(ws)): JSONObject {
        val items = JSONArray()
        var title = key
        var reason = ""
        fun add(titleText: String, body: String, url: String = "") {
            items.put(JSONObject().put("title", titleText).put("body", body).put("url", url))
        }
        val leads = ws.optJSONArray("leads") ?: JSONArray()
        val demos = ws.optJSONArray("demos") ?: JSONArray()
        val drafts = ws.optJSONArray("drafts") ?: JSONArray()
        val runs = ws.optJSONArray("runs") ?: JSONArray()
        val money = data.optJSONObject("money") ?: JSONObject()
        val funnel = data.optJSONObject("funnel") ?: JSONObject()
        fun addLeads(filter: (JSONObject) -> Boolean) {
            for (i in 0 until leads.length()) {
                val l = leads.optJSONObject(i) ?: continue
                if (!filter(l)) continue
                val bits = mutableListOf<String>()
                if (l.optString("address").isNotBlank()) bits.add(l.optString("address"))
                if (l.optString("gap").isNotBlank()) bits.add("Gap: ${l.optString("gap")}")
                if (l.optString("niche").isNotBlank()) bits.add("Niche: ${l.optString("niche")}")
                if (l.optString("service").isNotBlank()) bits.add("Service: ${l.optString("service")}")
                if (l.optString("source").isNotBlank()) bits.add("Source: ${l.optString("source")}")
                if (l.optString("phone").isNotBlank()) bits.add("Phone: ${l.optString("phone")}")
                val url = l.optString("url")
                if (url.isNotBlank()) bits.add(url)
                add(l.optString("name", "Lead"), bits.joinToString("\n"), url)
            }
        }
        fun addDrafts(filter: (JSONObject) -> Boolean) {
            for (i in 0 until drafts.length()) {
                val d = drafts.optJSONObject(i) ?: continue
                if (!filter(d)) continue
                val bits = mutableListOf<String>()
                bits.add("To: ${d.optString("to").ifBlank { "no email yet" }}")
                if (d.optString("contactRoute").isNotBlank()) bits.add("Contact route: ${d.optString("contactType", "contact")} — ${d.optString("contactRoute")}")
                bits.add("Subject: ${d.optString("subject")}")
                bits.add("Status: ${d.optString("status", "pending")}")
                add(d.optString("lead").ifBlank { d.optString("subject", "Draft") }, bits.joinToString("\n"))
            }
        }
        fun addRuns(filter: (JSONObject) -> Boolean) {
            for (i in runs.length() - 1 downTo 0) {
                val r = runs.optJSONObject(i) ?: continue
                if (!filter(r)) continue
                add("Run · ${r.optString("trigger", "manual")} · ${runDate(r)}", runBody(r))
            }
        }
        when {
            key == "leads" -> { title = "Leads found"; addLeads { true } }
            key == "demos" -> {
                title = "Demos built"
                for (i in 0 until demos.length()) {
                    val d = demos.optJSONObject(i) ?: continue
                    val made = d.optLong("madeAt", 0L)
                    val whenText = if (made > 0L) SimpleDateFormat("MMM d, yyyy", Locale.US).apply { timeZone = utc }.format(Date(made)) else ""
                    add(d.optString("title", d.optString("lead", "Demo")), listOf("File: ${d.optString("file")}", "Service: ${d.optString("service")}", whenText).filter { it.isNotBlank() }.joinToString("\n"))
                }
            }
            key == "drafts" -> { title = "Drafts written"; addDrafts { true } }
            key == "sent" -> {
                title = "Messages sent"
                addDrafts { it.optString("status").trim().lowercase(Locale.US) == "sent" }
                if (items.length() == 0) reason = "No sent messages are stored in the workspace yet."
            }
            key == "replies" -> { title = "Replies received"; reason = funnel.optString("repliesReason", "No replies stored yet.") }
            key == "deals" -> { title = "Deals closed"; reason = funnel.optString("dealsReason", "No closed deals stored yet.") }
            key == "earned" -> {
                title = "Earned to date"
                add(LrwRules.dollars(money.optLong("earnedCents", 0L)), if (money.optLong("earnedCents", 0L) == 0L) "No Stripe payments yet. Zero is real." else "Stored Stripe-confirmed total in the workspace money field.")
            }
            key == "pending" -> {
                title = "Pending"
                add(LrwRules.dollars(money.optLong("pendingCents", 0L)), if (money.optLong("pendingCents", 0L) == 0L) "No unpaid Stripe payment links are stored." else "Unpaid Stripe payment links stored in the workspace money field.")
            }
            key == "this_month" -> {
                title = "This month"
                if (money.isNull("thisMonthCents")) reason = money.optString("thisMonthReason", "No payment dates are stored yet.")
                else add(LrwRules.dollars(money.optLong("thisMonthCents")), if (money.optLong("thisMonthCents") == 0L) "No Stripe payments this month. Zero is real." else "Stored confirmed money this month.")
            }
            key == "last_month" -> {
                title = "Last month"
                if (money.isNull("lastMonthCents")) reason = money.optString("lastMonthReason", "No payment dates are stored yet.")
                else add(LrwRules.dollars(money.optLong("lastMonthCents")), if (money.optLong("lastMonthCents") == 0L) "No Stripe payments last month. Zero is real." else "Stored confirmed money last month.")
            }
            key == "avg_deal" -> {
                title = "Average per deal"
                if (money.isNull("avgPerDealCents")) reason = money.optString("avgPerDealReason", "No closed deals yet.")
                else add(LrwRules.dollars(money.optLong("avgPerDealCents")), money.optString("avgPerDealReason"))
            }
            key == "runs_done" -> { title = "Runs done"; addRuns { !runFailed(it) } }
            key == "runs_failed" -> { title = "Runs failed"; addRuns { runFailed(it) }; if (items.length() == 0) reason = "No failed runs are stored." }
            key == "last_run" -> {
                title = "Last run"
                var best: JSONObject? = null
                var bestAt = -1L
                for (i in 0 until runs.length()) {
                    val r = runs.optJSONObject(i) ?: continue
                    val at = r.optLong("at", 0L)
                    if (at > bestAt) { bestAt = at; best = r }
                }
                if (best != null) add("Run · ${best.optString("trigger", "manual")} · ${runDate(best)}", runBody(best))
                else reason = "No runs yet."
            }
            key == "avg_run" -> {
                title = "Average run length"
                val rdata = data.optJSONObject("runs") ?: JSONObject()
                if (rdata.isNull("avgMs")) reason = rdata.optString("avgReason", "No saved run length yet.")
                else {
                    add(DashboardRules.durationText(rdata.optLong("avgMs")), rdata.optString("avgReason"))
                    addRuns { it.optLong("durationMs", 0L) > 0L }
                }
            }
            key == "auto_runs" -> { title = "Automatic runs"; addRuns { runIsAuto(it) }; if (items.length() == 0) reason = "No automatic runs yet." }
            key == "manual_runs" -> { title = "Manual runs"; addRuns { !runIsAuto(it) }; if (items.length() == 0) reason = "No manual runs yet." }
            key == "top_niche" -> {
                title = "Top niche or service"
                val work = data.optJSONObject("work") ?: JSONObject()
                if (work.isNull("topNiche")) reason = work.optString("topNicheReason", "No niche or service stored yet.")
                else {
                    val label = work.getJSONObject("topNiche").optString("label")
                    addLeads { l ->
                        val n = l.optString("niche").trim().ifBlank { l.optString("service").trim() }
                        n == label
                    }
                }
            }
            key == "top_source" -> {
                title = "Top lead source"
                val work = data.optJSONObject("work") ?: JSONObject()
                if (work.isNull("topSource")) reason = work.optString("topSourceReason", "No lead source stored yet.")
                else {
                    val label = work.getJSONObject("topSource").optString("label")
                    addLeads { it.optString("source").trim() == label }
                }
            }
            key == "waiting_yes" -> {
                title = "Leads waiting on your yes"
                addDrafts { val st = it.optString("status", "pending").trim().lowercase(Locale.US); st == "pending" || st == "blocked" }
                if (items.length() == 0) reason = "No drafts wait on your yes."
            }
            key.startsWith("month:") -> {
                val mk = key.removePrefix("month:")
                title = "Money · ${monthLabel(mk)}"
                val chart = data.optJSONObject("chart") ?: JSONObject()
                val months = chart.optJSONArray("months") ?: JSONArray()
                var monthObj: JSONObject? = null
                for (i in 0 until months.length()) if (months.optJSONObject(i)?.optString("key") == mk) { monthObj = months.optJSONObject(i); break }
                if (monthObj == null) reason = "No saved data for this month."
                else {
                    val earnedC = monthObj.optLong("earnedCents", 0L)
                    val pendingC = monthObj.optLong("pendingCents", 0L)
                    val line = "Stored confirmed money: ${LrwRules.dollars(earnedC)} earned · ${LrwRules.dollars(pendingC)} pending."
                    add("Month total", line + if (earnedC == 0L && pendingC == 0L) "\nNo Stripe payments this month. Zero is real." else "")
                    var runCount = 0
                    for (i in runs.length() - 1 downTo 0) {
                        val r = runs.optJSONObject(i) ?: continue
                        val at = r.optLong("at", 0L)
                        if (at > 0L && monthKey(at) == mk) {
                            runCount++
                            add("Run · ${r.optString("trigger", "manual")} · ${runDate(r)}", runBody(r))
                        }
                    }
                    if (runCount == 0) add("No runs this month", "No run history is stored for ${monthLabel(mk)}.", "")
                }
            }
            else -> reason = "No items for this number."
        }
        return JSONObject().put("title", title).put("items", items).put("emptyReason", reason)
    }
}
