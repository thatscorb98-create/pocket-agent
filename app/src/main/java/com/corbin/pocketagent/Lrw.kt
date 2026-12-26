package com.corbin.pocketagent

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Local Reach Workshop workspace rules and storage (piece 27).
 * The workspace has its own memory, separate from chat memory. Abliterated never writes it.
 * The JSON shape matches the desktop workspace so the reserved sync record works on both.
 */
object LrwRules {
    const val NAME = "Local Reach Workshop"
    const val DEFAULT_TIME = "09:00"
    const val SYNC_RECORD_ID = "lrw-workspace"
    const val SELLS = "Cleveland web and marketing shop that builds premium demo sites for local businesses and sells them."
    const val AREA = "Cleveland and northeast Ohio"
    const val PITCH = "Say something true from the listing or page. Name one price in USD once. One ask: a short call. No hype and no deadlines. Max 150 words. If you would rather not hear from me, reply stop and I will not write again."
    const val NODE_STUDY = "study"
    const val NODE_PICK = "pick"
    const val NODE_SEARCH = "search"
    const val NODE_LEADS = "save_leads"
    const val NODE_DEMO = "demo"
    const val NODE_SHOW = "show_demo"
    const val NODE_DRAFT = "draft"
    const val NODE_APPROVAL = "approval"
    const val NODE_PAYMENT = "payment"

    fun prices(): JSONArray = JSONArray()
        .put(JSONObject().put("service", "Website").put("price", "$349 one time").put("note", "One-page site with hours, services and a call button that reads well on a phone."))
        .put(JSONObject().put("service", "Review replies").put("price", "$99 one time").put("note", "Help replying to customer reviews."))
        .put(JSONObject().put("service", "Social media").put("price", "$199 per month").put("note", "Monthly social media posts."))
        .put(JSONObject().put("service", "Design").put("price", "$149 one time").put("note", "One design job."))

    fun workflowNodes(): JSONArray {
        fun n(id: String, label: String) = JSONObject().put("id", id).put("label", label).put("status", "pending").put("detail", "")
        return JSONArray()
            .put(n(NODE_STUDY, "Study what LRW sells"))
            .put(n(NODE_PICK, "Pick one service and one Cleveland niche"))
            .put(n(NODE_SEARCH, "Search the web for real local leads"))
            .put(n(NODE_LEADS, "Save real leads with names, addresses and links"))
            .put(n(NODE_DEMO, "Build one premium demo page"))
            .put(n(NODE_SHOW, "Open the demo page"))
            .put(n(NODE_DRAFT, "Write the outreach draft"))
            .put(n(NODE_APPROVAL, "Wait for Corbin's yes on the approval card"))
            .put(n(NODE_PAYMENT, "Collect payment with Stripe"))
    }

    fun workflowLinks(): JSONArray {
        val order = listOf(NODE_STUDY, NODE_PICK, NODE_SEARCH, NODE_LEADS, NODE_DEMO, NODE_SHOW, NODE_DRAFT, NODE_APPROVAL, NODE_PAYMENT)
        val arr = JSONArray()
        for (i in 0 until order.size - 1) arr.put(JSONObject().put("from", order[i]).put("to", order[i + 1]))
        return arr
    }

    fun workflow(): JSONObject = JSONObject()
        .put("id", "money-loop")
        .put("name", "First money loop")
        .put("nodes", workflowNodes())
        .put("links", workflowLinks())

    fun defaultWorkspace(now: Long = System.currentTimeMillis()): JSONObject = JSONObject()
        .put("name", NAME)
        .put("version", 1)
        .put("updatedAt", now)
        .put("brief", JSONObject()
            .put("sells", SELLS)
            .put("prices", prices())
            .put("area", AREA)
            .put("pitchRule", PITCH))
        .put("memory", JSONObject()
            .put("worked", JSONArray())
            .put("failed", JSONArray())
            .put("notes", JSONArray()))
        .put("money", JSONObject()
            .put("currency", "USD")
            .put("earnedCents", 0)
            .put("pendingCents", 0))
        .put("leads", JSONArray())
        .put("demos", JSONArray())
        .put("drafts", JSONArray())
        .put("schedule", JSONObject()
            .put("enabled", true)
            .put("time", DEFAULT_TIME)
            .put("lastRunDay", "")
            .put("lastRunAt", 0))
        .put("workflow", workflow())
        .put("workflows", JSONArray().put(WorkflowRules.defaultLrwWorkflow()))
        .put("runs", JSONArray())

    /** Parses saved JSON and fills in any missing top-level parts. Never invents leads or sales. */
    fun parse(raw: String?, now: Long = System.currentTimeMillis()): JSONObject {
        val base = defaultWorkspace(now)
        if (raw.isNullOrBlank()) return base
        return try {
            val o = JSONObject(raw)
            val out = JSONObject(base.toString())
            for (k in o.keys()) out.put(k, o.get(k))
            if (out.optJSONObject("brief") == null) out.put("brief", base.getJSONObject("brief"))
            if (out.optJSONObject("money") == null) out.put("money", base.getJSONObject("money"))
            if (out.optJSONObject("memory") == null) out.put("memory", base.getJSONObject("memory"))
            if (out.optJSONObject("schedule") == null) out.put("schedule", base.getJSONObject("schedule"))
            if (out.optJSONObject("workflow") == null) out.put("workflow", base.getJSONObject("workflow"))
            if (out.optJSONArray("leads") == null) out.put("leads", JSONArray())
            if (out.optJSONArray("demos") == null) out.put("demos", JSONArray())
            if (out.optJSONArray("drafts") == null) out.put("drafts", JSONArray())
            if (out.optJSONArray("runs") == null) out.put("runs", JSONArray())
            WorkflowRules.migrate(out)
            out
        } catch (e: Exception) {
            base
        }
    }

    fun dayKey(now: Long): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(now))

    fun timeMinutes(time: String): Int? {
        val m = Regex("^([01]?\\d|2[0-3]):([0-5]\\d)$").matchEntire(time.trim()) ?: return null
        return m.groupValues[1].toInt() * 60 + m.groupValues[2].toInt()
    }

    /** True when a daily run is due and allowed. No network or Abliterated checks happen here. */
    fun isDue(schedule: JSONObject, now: Long): Boolean {
        if (!schedule.optBoolean("enabled", true)) return false
        val mins = timeMinutes(schedule.optString("time", DEFAULT_TIME)) ?: return false
        val cal = Calendar.getInstance().apply { timeInMillis = now }
        val cur = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
        if (cur < mins) return false
        return schedule.optString("lastRunDay", "") != dayKey(now)
    }

    /** One plain line for the chat when a run starts by itself. */
    fun autoStartLine(schedule: JSONObject, now: Long): String {
        val t = schedule.optString("time", DEFAULT_TIME)
        val due = timeMinutes(t) ?: 540
        val cal = Calendar.getInstance().apply { timeInMillis = now }
        val cur = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
        return if (cur > due + 2) "Local Reach Workshop started on its own: the daily run at $t was due."
        else "Local Reach Workshop started on its own: daily run at $t."
    }

    fun moneyLine(ws: JSONObject): String {
        val m = ws.optJSONObject("money") ?: JSONObject()
        val earned = m.optLong("earnedCents", 0L)
        val pending = m.optLong("pendingCents", 0L)
        return "Earned ${dollars(earned)} · Pending ${dollars(pending)} · Leads ${ws.optJSONArray("leads")?.length() ?: 0} · Demos ${ws.optJSONArray("demos")?.length() ?: 0} · Drafts ${ws.optJSONArray("drafts")?.length() ?: 0}"
    }

    fun dollars(cents: Long): String = "$" + String.format(Locale.US, "%.2f", cents / 100.0)

    fun slug(s: String): String {
        val t = s.lowercase(Locale.US).replace(Regex("[^a-z0-9]+"), "-").trim('-')
        return t.ifBlank { "lead" }.take(40)
    }

    fun setNode(ws: JSONObject, nodeId: String, status: String, detail: String = "") {
        if (ws.optJSONObject("workflow") == null) ws.put("workflow", workflow())
        WorkflowRules.setNode(ws, WorkflowRules.LRW_ID, nodeId, status, detail)
    }

    /** Adds a real lead. Duplicate URLs are updated, never doubled. */
    fun addLead(ws: JSONObject, lead: JSONObject, now: Long): JSONObject {
        val leads = ws.optJSONArray("leads") ?: JSONArray().also { ws.put("leads", it) }
        val url = lead.optString("url").trim()
        for (i in 0 until leads.length()) {
            val old = leads.optJSONObject(i) ?: continue
            if (url.isNotBlank() && old.optString("url").trim() == url) {
                for (k in lead.keys()) old.put(k, lead.get(k))
                old.put("foundAt", old.optLong("foundAt", now))
                setNode(ws, NODE_LEADS, "done", "Leads saved: ${leads.length()}")
                return old
            }
        }
        lead.put("id", lead.optString("id", "lead-" + (leads.length() + 1)))
        lead.put("foundAt", now)
        leads.put(lead)
        setNode(ws, NODE_LEADS, "done", "Leads saved: ${leads.length()}")
        return lead
    }

    /** Builds a premium one-page demo from real facts only. Nothing here invents a review or award. */
    fun buildDemoHtml(lead: String, service: String, phone: String, address: String, hook: String, city: String = "Cleveland"): String {
        fun esc(s: String) = s.trim().replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
        val name = esc(lead.ifBlank { "Local Business" })
        val svc = esc(service.ifBlank { "Local service" })
        val ph = esc(phone)
        val addr = esc(address)
        val hy = esc(hook.ifBlank { "Clear service, friendly people, and one easy way to get in touch." })
        val cityEsc = esc(city.ifBlank { "Cleveland" })
        val telHref = if (ph.isNotBlank()) "tel:" + ph.replace(Regex("[^0-9+]"), "") else "#visit"
        return """<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>$name — $svc in $cityEsc</title>
<style>
:root{--ink:#111827;--muted:#4b5563;--deep:#0f2f3d;--teal:#0f766e;--amber:#f59e0b;--paper:#fbf8f2;--line:#e7e1d6}
*{box-sizing:border-box}body{margin:0;font-family:-apple-system,BlinkMacSystemFont,"Segoe UI",Roboto,Arial,sans-serif;color:var(--ink);background:var(--paper);line-height:1.5}
.hero{background:linear-gradient(145deg,var(--deep) 0%,#164e63 65%,#0f766e 100%);color:#fff;padding:22px 20px 34px}
.top{display:flex;align-items:center;justify-content:space-between;gap:12px;max-width:980px;margin:0 auto 30px}
.brand{font-weight:800;font-size:20px;letter-spacing:.2px}.badge{font-size:12px;background:rgba(255,255,255,.14);padding:7px 11px;border-radius:999px;border:1px solid rgba(255,255,255,.25)}
.hero-inner{max-width:980px;margin:0 auto}.eyebrow{color:#fcd34d;font-weight:700;text-transform:uppercase;letter-spacing:.12em;font-size:12px;margin:0 0 10px}
h1{font-size:clamp(32px,7vw,58px);line-height:1.05;margin:0 0 14px;letter-spacing:-.02em}.lead{font-size:clamp(17px,2.4vw,21px);color:#dbeafe;max-width:620px;margin:0 0 24px}
.cta-row{display:flex;flex-wrap:wrap;gap:12px}.btn{display:inline-block;font-weight:800;text-decoration:none;padding:15px 22px;border-radius:14px;font-size:17px}
.btn-call{background:var(--amber);color:#1f2937;box-shadow:0 8px 24px rgba(0,0,0,.22)}.btn-ghost{color:#fff;border:1.5px solid rgba(255,255,255,.45)}
.strip{max-width:980px;margin:-18px auto 0;padding:0 20px;display:grid;grid-template-columns:repeat(3,1fr);gap:10px;position:relative}
.strip div{background:#fff;border:1px solid var(--line);border-radius:14px;padding:13px 12px;text-align:center;font-size:13px;color:var(--muted);box-shadow:0 6px 18px rgba(15,47,61,.06)}
.strip b{display:block;color:var(--ink);font-size:15px;margin-bottom:2px}
main{max-width:980px;margin:0 auto;padding:34px 20px 10px}h2{font-size:clamp(24px,4vw,34px);letter-spacing:-.015em;margin:0 0 8px}
.sub{color:var(--muted);margin:0 0 20px}.cards{display:grid;grid-template-columns:repeat(auto-fit,minmax(230px,1fr));gap:14px;margin:18px 0 36px}
.card{background:#fff;border:1px solid var(--line);border-radius:18px;padding:20px}.card .ico{width:42px;height:42px;border-radius:12px;background:#ccfbf1;color:var(--deep);display:flex;align-items:center;justify-content:center;font-size:22px;margin-bottom:12px}
.card h3{margin:0 0 6px;font-size:19px}.card p{margin:0;color:var(--muted);font-size:15px}
.about{background:#fff;border:1px solid var(--line);border-radius:22px;padding:24px;margin:0 0 26px}.about p{margin:0;color:var(--muted)}
.about .addr{margin-top:14px;font-weight:700;color:var(--ink)}
.visit{background:var(--deep);color:#fff;border-radius:22px;padding:26px;margin-bottom:30px;display:flex;flex-wrap:wrap;align-items:center;justify-content:space-between;gap:16px}
.visit h2{margin:0 0 6px;color:#fff;font-size:26px}.visit p{margin:0;color:#cbd5e1}
footer{border-top:1px solid var(--line);padding:20px;text-align:center;color:var(--muted);font-size:13px}
@media(max-width:560px){.strip{grid-template-columns:1fr}.hero{padding-bottom:40px}}
</style>
</head>
<body>
<header class="hero">
  <div class="top"><div class="brand">$name</div><div class="badge">$cityEsc, Ohio</div></div>
  <div class="hero-inner">
    <p class="eyebrow">$svc in $cityEsc</p>
    <h1>Good $svc, made simple.</h1>
    <p class="lead">$hy</p>
    <div class="cta-row">
      <a class="btn btn-call" href="$telHref">${if (ph.isNotBlank()) "Call $ph" else "Call today"}</a>
      <a class="btn btn-ghost" href="#visit">Hours and location</a>
    </div>
  </div>
</header>
<section class="strip" aria-label="Why choose us">
  <div><b>Local</b>Based in $cityEsc</div>
  <div><b>Easy to reach</b>One tap to call</div>
  <div><b>Phone first</b>Clear on any screen</div>
</section>
<main>
  <h2>What we do</h2>
  <p class="sub">A clear, plain look at the service you came for.</p>
  <section class="cards">
    <article class="card"><div class="ico">★</div><h3>$svc</h3><p>Careful work and plain answers. Tell us what you need and get a clear next step.</p></article>
    <article class="card"><div class="ico">☎</div><h3>Talk to a person</h3><p>No long forms. Call and speak with someone local who can help.</p></article>
    <article class="card"><div class="ico">⌂</div><h3>Visit or call</h3><p>${if (addr.isNotBlank()) addr else "Serving $cityEsc and nearby neighborhoods."}</p></article>
  </section>
  <section class="about">
    <h2>About $name</h2>
    <p>$hy</p>
    ${if (addr.isNotBlank()) """<p class="addr">$addr</p>""" else ""}
  </section>
  <section class="visit" id="visit">
    <div><h2>Ready to talk?</h2><p>${if (ph.isNotBlank()) "Call $ph" else "Reach out today"}. ${if (addr.isNotBlank()) addr else "Serving $cityEsc and northeast Ohio."}</p></div>
    <a class="btn btn-call" href="$telHref">${if (ph.isNotBlank()) "Call now" else "Get in touch"}</a>
  </section>
</main>
<footer>Demo site built for $name by Local Reach Workshop · $cityEsc, Ohio</footer>
</body>
</html>"""
    }
}

/** Local file storage for the LRW workspace plus best-effort sync record. */
class LrwStore(
    private val dir: File,
    private val incognito: () -> Boolean = { false },
    private val clock: () -> Long = { System.currentTimeMillis() }
) {
    private val file = File(dir, "workspace.json")

    fun exists(): Boolean = file.isFile

    /**
     * Loads the workspace. Abliterated returns a fresh empty default and never reads the saved file.
     * A newer synced record from the other device wins over the local file.
     */
    fun load(): JSONObject {
        if (incognito()) return LrwRules.defaultWorkspace(clock())
        var local = LrwRules.defaultWorkspace(clock())
        if (file.isFile) {
            local = try { LrwRules.parse(file.readText(), clock()) } catch (e: Exception) { local }
        }
        val rec = try { SyncManager.lrwWorkspaceRecord() } catch (e: Exception) { null }
        val remoteRaw = rec?.data?.optString("workspace", "")
        if (!remoteRaw.isNullOrBlank()) {
            val remote = try { LrwRules.parse(remoteRaw, clock()) } catch (e: Exception) { null }
            if (remote != null && remote.optLong("updatedAt", 0L) > local.optLong("updatedAt", 0L)) {
                local = remote
                try { dir.mkdirs(); file.writeText(local.toString()) } catch (e: Exception) { }
            }
        }
        return local
    }

    /** Saves to the workspace file and queues the sync record. Returns false in Abliterated. */
    fun save(ws: JSONObject): Boolean {
        if (incognito()) return false
        val now = clock()
        ws.put("name", LrwRules.NAME)
        ws.put("updatedAt", now)
        return try {
            dir.mkdirs()
            file.writeText(ws.toString())
            val data = JSONObject().put("workspace", ws.toString()).put("updatedAt", now)
            try {
                SyncManager.queueLrwWorkspace(SyncRecord(LrwRules.SYNC_RECORD_ID, now, false, data))
            } catch (e: Exception) { }
            true
        } catch (e: Exception) {
            false
        }
    }

    fun markRun(trigger: String, summary: String, ws: JSONObject, now: Long = clock(), durationMs: Long = 0L, status: String = "done"): JSONObject {
        val sched = ws.optJSONObject("schedule") ?: JSONObject().also { ws.put("schedule", it) }
        sched.put("lastRunDay", LrwRules.dayKey(now))
        sched.put("lastRunAt", now)
        val runs = ws.optJSONArray("runs") ?: JSONArray().also { ws.put("runs", it) }
        runs.put(JSONObject()
            .put("at", now)
            .put("trigger", trigger)
            .put("summary", summary.take(4000))
            .put("leads", ws.optJSONArray("leads")?.length() ?: 0)
            .put("demos", ws.optJSONArray("demos")?.length() ?: 0)
            .put("drafts", ws.optJSONArray("drafts")?.length() ?: 0)
            .put("durationMs", durationMs.coerceAtLeast(0L))
            .put("status", status))
        while (runs.length() > 30) runs.remove(0)
        val wf = WorkflowRules.find(ws, WorkflowRules.LRW_ID)
        if (wf != null) {
            WorkflowRules.markFinished(wf, summary, now)
            WorkflowRules.saveWorkflow(ws, wf)
        }
        val schedNow = ws.optJSONObject("schedule")
        if (schedNow != null) {
            if (trigger == "auto" || trigger == "alarm" || trigger == "service") {
                schedNow.put("lastAutoRunAt", now)
                schedNow.put("lastAutoResult", summary.take(240))
            }
            schedNow.put("lastTrigger", trigger)
        }
        save(ws)
        return ws
    }
}
