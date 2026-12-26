package com.corbin.pocketagent

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/** One trigger: a GitHub event or a private webhook that starts a saved instruction or a workflow. */
data class TriggerItem(
    val id: String,
    val name: String,
    val kind: String, // github, webhook
    val repo: String = "",
    val event: String = "", // issue_opened, pr_opened, push
    val branch: String = "main",
    val targetType: String = "instruction", // instruction, workflow
    val instruction: String = "",
    val workflowId: String = "",
    val enabled: Boolean = true,
    val cursor: String = "",
    val createdAt: Long = 0L,
    val lastFiredAt: Long = 0L
)

/** One real trigger firing. Times are real clock times only. */
data class TriggerEvent(
    val id: String,
    val at: Long,
    val triggerId: String,
    val triggerName: String,
    val kind: String,
    val summary: String,
    val eventText: String,
    val startedType: String,
    val startedName: String,
    val result: String,
    val ok: Boolean
)

data class WebhookConfig(
    val enabled: Boolean = false,
    val token: String = "",
    val createdAt: Long = 0L,
    val lastSince: Long = 0L,
    val seenIds: List<String> = emptyList()
)

object TriggerRules {
    const val KIND_GITHUB = "github"
    const val KIND_WEBHOOK = "webhook"
    const val TARGET_INSTRUCTION = "instruction"
    const val TARGET_WORKFLOW = "workflow"
    const val EVENT_ISSUE = "issue_opened"
    const val EVENT_PR = "pr_opened"
    const val EVENT_PUSH = "push"
    const val MAX_EVENTS = 20
    const val NTFY_BASE = "https://ntfy.sh/"

    val EVENTS = listOf(EVENT_ISSUE, EVENT_PR, EVENT_PUSH)

    fun eventLabel(event: String): String = when (event) {
        EVENT_ISSUE -> "Issue opened"
        EVENT_PR -> "Pull request opened"
        EVENT_PUSH -> "Commit lands on a branch"
        else -> event
    }

    fun kindLabel(kind: String): String = when (kind) {
        KIND_GITHUB -> "GitHub"
        KIND_WEBHOOK -> "Webhook"
        else -> kind
    }

    fun targetLabel(t: TriggerItem): String =
        if (t.targetType == TARGET_WORKFLOW) "Workflow: " + t.workflowId.ifBlank { "none" }
        else "Saved instruction: " + t.instruction.replace(Regex("\\s+"), " ").trim().take(80)

    fun splitRepo(raw: String): Pair<String, String>? {
        val p = raw.trim().removePrefix("https://github.com/").removePrefix("http://github.com/").trim('/').split("/")
        if (p.size < 2 || p[0].isBlank() || p[1].isBlank()) return null
        return p[0].trim() to p[1].trim().removeSuffix(".git")
    }

    /** Returns a plain error, or null when the trigger is valid. */
    fun validate(t: TriggerItem, workflowIds: List<String> = emptyList()): String? {
        if (t.name.trim().isEmpty()) return "A trigger needs a short name."
        if (t.kind != KIND_GITHUB && t.kind != KIND_WEBHOOK) return "Pick GitHub or Webhook."
        if (t.kind == KIND_GITHUB) {
            if (splitRepo(t.repo) == null) return "Pick a repository like owner/repo."
            if (t.event !in EVENTS) return "Pick a GitHub event: issue opened, pull request opened, or a commit on a branch."
            if (t.event == EVENT_PUSH && t.branch.trim().isEmpty()) return "Say which branch the commit must land on, like main."
        }
        if (t.targetType == TARGET_INSTRUCTION) {
            if (t.instruction.trim().isEmpty()) return "Write what Rook should do, in plain words."
            if (t.instruction.length > 800) return "Keep the saved instruction under 800 letters."
        } else if (t.targetType == TARGET_WORKFLOW) {
            if (t.workflowId.trim().isEmpty()) return "Pick a workflow to start."
            if (workflowIds.isNotEmpty() && t.workflowId !in workflowIds) return "That workflow is not in the workspace."
        } else return "Pick a saved instruction or a workflow."
        return null
    }

    fun newToken(): String = "rook-" + UUID.randomUUID().toString().replace("-", "").take(24)

    fun webhookLink(token: String): String = NTFY_BASE + token

    /** Classifies one GitHub event for a trigger. Returns null when it does not match. */
    fun matchGitHub(t: TriggerItem, ev: JSONObject): String? {
        if (t.kind != KIND_GITHUB) return null
        val type = ev.optString("type")
        val payload = ev.optJSONObject("payload") ?: JSONObject()
        val actor = ev.optJSONObject("actor")?.optString("login").orEmpty().ifBlank { "someone" }
        val repoRaw = ev.opt("repo")
        val repo = when (repoRaw) {
            is JSONObject -> repoRaw.optString("name").ifBlank { t.repo }
            is String -> if (repoRaw.trimStart().startsWith("{")) {
                try { JSONObject(repoRaw).optString("name").ifBlank { t.repo } } catch (e: Exception) { repoRaw.ifBlank { t.repo } }
            } else repoRaw.ifBlank { t.repo }
            else -> t.repo
        }
        val whenText = ev.optString("created_at").orEmpty()
        return when (t.event) {
            EVENT_ISSUE -> {
                if (type != "IssuesEvent" || payload.optString("action") != "opened") null
                else {
                    val i = payload.optJSONObject("issue") ?: JSONObject()
                    val n = i.optInt("number")
                    val title = i.optString("title").ifBlank { "(no title)" }
                    val url = i.optString("html_url")
                    val body = i.optString("body").replace(Regex("\\s+"), " ").trim().take(500)
                    "GitHub issue opened in $repo: #$n $title\nBy: $actor\nWhen: $whenText\nLink: $url\n" + (if (body.isNotBlank()) "Text: $body\n" else "")
                }
            }
            EVENT_PR -> {
                if (type != "PullRequestEvent" || payload.optString("action") != "opened") null
                else {
                    val p = payload.optJSONObject("pull_request") ?: JSONObject()
                    val n = p.optInt("number")
                    val title = p.optString("title").ifBlank { "(no title)" }
                    val url = p.optString("html_url")
                    val body = p.optString("body").replace(Regex("\\s+"), " ").trim().take(500)
                    "GitHub pull request opened in $repo: #$n $title\nBy: $actor\nWhen: $whenText\nLink: $url\n" + (if (body.isNotBlank()) "Text: $body\n" else "")
                }
            }
            EVENT_PUSH -> {
                val ref = payload.optString("ref")
                val branch = t.branch.trim().ifBlank { "main" }
                if (type != "PushEvent" || ref != "refs/heads/$branch") null
                else {
                    val head = payload.optString("head")
                    val commits = payload.optJSONArray("commits")
                    val msg = commits?.optJSONObject(commits.length() - 1)?.optString("message").orEmpty().lineSequence().firstOrNull().orEmpty()
                    "GitHub commit landed on $repo branch $branch: ${head.take(7)} ${msg.take(120)}\nBy: $actor\nWhen: $whenText\nLink: https://github.com/$repo/commit/$head\n"
                }
            }
            else -> null
        }
    }

    fun eventSummary(kind: String, text: String): String =
        text.lineSequence().firstOrNull()?.replace(Regex("\\s+"), " ")?.trim()?.take(140).orEmpty().ifBlank { kind }

    fun parseNtfyLine(line: String): JSONObject? {
        val trimmed = line.trim()
        if (!trimmed.startsWith("{")) return null
        return try {
            val o = JSONObject(trimmed)
            if (o.optString("event") != "message") return null
            o
        } catch (e: Exception) { null }
    }

    fun webhookText(msg: JSONObject): String {
        val title = msg.optString("title").trim()
        val body = msg.optString("message").trim()
        return if (title.isNotBlank() && title != body) "$title\n$body" else body
    }

    fun formatTime(at: Long): String = SimpleDateFormat("MMM d, HH:mm:ss", Locale.US).format(Date(at))
}

/** File-backed trigger store + poller. Runs only in Normal mode; Abliterated reads and writes nothing. */
class TriggerEngine(
    private val context: Context,
    private val abliterated: () -> Boolean = { ModePrefs.isAbliterated(context) },
    private val http: (String, String, Map<String, String>, String?, Int) -> HttpX.Res = { m, u, h, b, t -> HttpX.call(m, u, h, b, t) },
    private val runInstruction: suspend (instruction: String, eventText: String, trigger: TriggerItem) -> String = { i, e, _ -> "Saved instruction: $i\nEvent: $e" },
    private val runWorkflow: suspend (workflowId: String, eventText: String, trigger: TriggerItem) -> String = { w, _, _ -> "Workflow: $w" },
    private val clock: () -> Long = { System.currentTimeMillis() }
) {
    private val file = File(context.filesDir, "triggers.json")
    private val lock = Any()

    private fun loadRaw(): JSONObject {
        if (!file.exists()) return JSONObject().put("triggers", JSONArray()).put("events", JSONArray()).put("webhook", JSONObject())
        return try { JSONObject(file.readText()) } catch (e: Exception) { JSONObject().put("triggers", JSONArray()).put("events", JSONArray()).put("webhook", JSONObject()) }
    }

    private fun saveRaw(o: JSONObject) {
        try {
            file.parentFile?.mkdirs()
            file.writeText(o.toString())
        } catch (e: Exception) { }
    }

    private fun triggerFrom(o: JSONObject) = TriggerItem(
        id = o.optString("id"), name = o.optString("name"), kind = o.optString("kind"),
        repo = o.optString("repo"), event = o.optString("event"), branch = o.optString("branch", "main"),
        targetType = o.optString("targetType", "instruction"), instruction = o.optString("instruction"),
        workflowId = o.optString("workflowId"), enabled = o.optBoolean("enabled", true),
        cursor = o.optString("cursor"), createdAt = o.optLong("createdAt"), lastFiredAt = o.optLong("lastFiredAt")
    )

    private fun triggerJson(t: TriggerItem) = JSONObject()
        .put("id", t.id).put("name", t.name).put("kind", t.kind).put("repo", t.repo).put("event", t.event)
        .put("branch", t.branch).put("targetType", t.targetType).put("instruction", t.instruction)
        .put("workflowId", t.workflowId).put("enabled", t.enabled).put("cursor", t.cursor)
        .put("createdAt", t.createdAt).put("lastFiredAt", t.lastFiredAt)

    private fun eventFrom(o: JSONObject) = TriggerEvent(
        o.optString("id"), o.optLong("at"), o.optString("triggerId"), o.optString("triggerName"),
        o.optString("kind"), o.optString("summary"), o.optString("eventText"), o.optString("startedType"),
        o.optString("startedName"), o.optString("result"), o.optBoolean("ok", true)
    )

    private fun eventJson(e: TriggerEvent) = JSONObject()
        .put("id", e.id).put("at", e.at).put("triggerId", e.triggerId).put("triggerName", e.triggerName)
        .put("kind", e.kind).put("summary", e.summary).put("eventText", e.eventText)
        .put("startedType", e.startedType).put("startedName", e.startedName).put("result", e.result).put("ok", e.ok)

    fun triggers(): List<TriggerItem> = synchronized(lock) {
        if (abliterated()) return emptyList()
        val arr = loadRaw().optJSONArray("triggers") ?: JSONArray()
        (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.let(::triggerFrom) }
    }

    fun events(limit: Int = 12): List<TriggerEvent> = synchronized(lock) {
        if (abliterated()) return emptyList()
        val arr = loadRaw().optJSONArray("events") ?: JSONArray()
        (0 until minOf(arr.length(), limit)).mapNotNull { arr.optJSONObject(it)?.let(::eventFrom) }
    }

    fun saveTrigger(input: TriggerItem, workflowIds: List<String> = emptyList()): String = synchronized(lock) {
        if (abliterated()) return "Not saved: Abliterated mode never reads or writes triggers."
        val err = TriggerRules.validate(input, workflowIds)
        if (err != null) return "Error: $err"
        val raw = loadRaw()
        val arr = raw.optJSONArray("triggers") ?: JSONArray().also { raw.put("triggers", it) }
        val now = clock()
        val clean = input.copy(
            id = input.id.ifBlank { "trg-" + UUID.randomUUID().toString().take(8) },
            name = input.name.trim().take(60), repo = input.repo.trim(), branch = input.branch.trim().ifBlank { "main" },
            instruction = input.instruction.trim().replace(Regex("\\s+"), " "), createdAt = if (input.createdAt > 0) input.createdAt else now
        )
        var found = false
        for (i in 0 until arr.length()) {
            if (arr.optJSONObject(i)?.optString("id") == clean.id) { arr.put(i, triggerJson(clean)); found = true; break }
        }
        if (!found) arr.put(triggerJson(clean))
        raw.put("triggers", arr)
        saveRaw(raw)
        if (clean.kind == TriggerRules.KIND_WEBHOOK) {
            // One webhook entry is enough: a webhook trigger uses the single private link.
            val hook = raw.optJSONObject("webhook") ?: JSONObject()
            if (!hook.optBoolean("enabled", false)) return "Saved trigger \"${clean.name}\". Turn the webhook on to get a private link."
        }
        "Saved trigger \"${clean.name}\"."
    }

    fun deleteTrigger(id: String): String = synchronized(lock) {
        if (abliterated()) return "Abliterated mode: nothing changed."
        val raw = loadRaw()
        val arr = raw.optJSONArray("triggers") ?: JSONArray()
        val out = JSONArray()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            if (o.optString("id") != id) out.put(o)
        }
        raw.put("triggers", out)
        saveRaw(raw)
        "Deleted trigger."
    }

    fun setTriggerEnabled(id: String, enabled: Boolean): String = synchronized(lock) {
        if (abliterated()) return "Abliterated mode: nothing changed."
        val raw = loadRaw()
        val arr = raw.optJSONArray("triggers") ?: JSONArray()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            if (o.optString("id") == id) { o.put("enabled", enabled); raw.put("triggers", arr); saveRaw(raw); return if (enabled) "Trigger is on." else "Trigger is off." }
        }
        "That trigger no longer exists."
    }

    private fun webhookFrom(o: JSONObject): WebhookConfig = WebhookConfig(
        enabled = o.optBoolean("enabled", false), token = o.optString("token"),
        createdAt = o.optLong("createdAt"), lastSince = o.optLong("lastSince"),
        seenIds = (o.optJSONArray("seenIds") ?: JSONArray()).let { a -> (0 until a.length()).map { a.optString(it) } }
    )

    private fun webhookJson(w: WebhookConfig) = JSONObject()
        .put("enabled", w.enabled).put("token", w.token).put("createdAt", w.createdAt)
        .put("lastSince", w.lastSince).put("seenIds", JSONArray(w.seenIds.takeLast(60)))

    /** Current webhook state without the link. The link is revealed only on create or rotate. */
    fun webhookState(): WebhookConfig = synchronized(lock) {
        if (abliterated()) return WebhookConfig()
        webhookFrom(loadRaw().optJSONObject("webhook") ?: JSONObject())
    }

    /** Creates a new private link and returns it ONCE. A new link replaces the old one. */
    fun rotateWebhook(): Pair<WebhookConfig, String> = synchronized(lock) {
        if (abliterated()) return WebhookConfig() to "Abliterated mode: nothing was made."
        val raw = loadRaw()
        val now = clock()
        val token = TriggerRules.newToken()
        val w = WebhookConfig(enabled = true, token = token, createdAt = now, lastSince = now / 1000L, seenIds = emptyList())
        raw.put("webhook", webhookJson(w))
        // Make sure a webhook trigger row exists for the private link.
        val arr = raw.optJSONArray("triggers") ?: JSONArray().also { raw.put("triggers", it) }
        var has = false
        for (i in 0 until arr.length()) if (arr.getJSONObject(i).getString("kind") == TriggerRules.KIND_WEBHOOK) has = true
        if (!has) {
            val hookTrigger = TriggerItem(
                id = "trg-webhook", name = "Private webhook", kind = TriggerRules.KIND_WEBHOOK,
                targetType = TriggerRules.TARGET_INSTRUCTION,
                instruction = "A webhook call arrived. Read the posted text and do what it asks: {event}", enabled = true, createdAt = now
            )
            if (TriggerRules.validate(hookTrigger) == null) arr.put(triggerJson(hookTrigger))
        }
        raw.put("triggers", arr)
        saveRaw(raw)
        w to TriggerRules.webhookLink(token)
    }

    fun setWebhookEnabled(enabled: Boolean): String = synchronized(lock) {
        if (abliterated()) return "Abliterated mode: nothing changed."
        val raw = loadRaw()
        val w = webhookFrom(raw.optJSONObject("webhook") ?: JSONObject())
        if (enabled && w.token.isBlank()) return "Make a private link first."
        raw.put("webhook", webhookJson(w.copy(enabled = enabled)))
        saveRaw(raw)
        if (enabled) "Webhook is on. Calls to your private link will start its trigger." else "Webhook is off. Calls to the old link do nothing."
    }

    /**
     * Polls enabled GitHub triggers and the private webhook once. Fires each new real event once.
     * Returns true when any new event fired.
     */
    suspend fun poll(workflowIds: List<String> = emptyList()): Boolean = withContext(Dispatchers.IO) {
        if (abliterated()) return@withContext false
        var firedAny = false
        val snapshot = triggers()
        for (t in snapshot) {
            if (!t.enabled) continue
            if (t.kind == TriggerRules.KIND_GITHUB) {
                if (pollGitHub(t)) firedAny = true
            }
        }
        if (pollWebhook()) firedAny = true
        firedAny
    }

    private fun githubToken(): String? = GitHubSession.store?.token()?.takeIf { it.isNotBlank() }

    private suspend fun pollGitHub(t: TriggerItem): Boolean {
        val repo = TriggerRules.splitRepo(t.repo) ?: return false
        val token = githubToken()
        // Use the stored GitHub connection when there is one; public repositories also work without a token.
        val headers = mutableMapOf(
            "Accept" to "application/vnd.github+json",
            "User-Agent" to "Rook/1.29",
            "X-GitHub-Api-Version" to "2022-11-28"
        )
        if (token != null) headers["Authorization"] = "Bearer $token"
        var res = http("GET", "https://api.github.com/repos/${repo.first}/${repo.second}/events?per_page=30",
            headers, null, 20_000)
        // GitHub can answer with a 301 to the canonical repository id URL; follow it once.
        if (res.code in 300..399) {
            val loc = res.headers["location"].orEmpty()
            if (loc.startsWith("https://api.github.com/")) {
                res = http("GET", loc, headers, null, 20_000)
            }
        }
        if (res.code !in 200..299) return false
        val arr = try { JSONArray(res.body) } catch (e: Exception) { return false }
        if (arr.length() == 0) return false
        val newest = arr.optJSONObject(0)?.optString("id").orEmpty()
        if (t.cursor.isBlank()) {
            // Baseline: remember the newest event now so old events never fire a new trigger.
            updateTrigger(t.id) { it.copy(cursor = newest) }
            return false
        }
        val fresh = ArrayList<JSONObject>()
        for (i in 0 until arr.length()) {
            val ev = arr.optJSONObject(i) ?: continue
            val id = ev.optString("id")
            if (id == t.cursor) break
            fresh.add(ev)
        }
        if (fresh.isEmpty()) return false
        var fired = false
        for (ev in fresh.reversed()) {
            val id = ev.optString("id")
            val matched = TriggerRules.matchGitHub(t, ev)
            // Advance the cursor even for events that do not match this trigger type.
            if (matched == null) { updateTrigger(t.id) { it.copy(cursor = id) }; continue }
            fire(t, id, matched, null)
            fired = true
        }
        return fired
    }

    private suspend fun pollWebhook(): Boolean {
        val w = webhookState()
        if (!w.enabled || w.token.isBlank()) return false
        val since = maxOf(w.lastSince, w.createdAt / 1000L)
        val res = http("GET", TriggerRules.NTFY_BASE + w.token + "/json?poll=1&since=$since", mapOf("Accept" to "application/x-ndjson"), null, 20_000)
        if (res.code !in 200..299) return false
        val messages = res.body.lines().mapNotNull { TriggerRules.parseNtfyLine(it) }
            .filter { it.optLong("time", 0L) >= w.createdAt / 1000L - 1L }
            .filter { it.optString("id").isNotBlank() && it.optString("id") !in w.seenIds }
        if (messages.isEmpty()) return false
        val hook = triggers().firstOrNull { it.kind == TriggerRules.KIND_WEBHOOK && it.enabled } ?: return false
        var fired = false
        var latest = w
        for (msg in messages.sortedBy { it.optLong("time", 0L) }) {
            val id = msg.optString("id")
            val text = TriggerRules.webhookText(msg)
            latest = latest.copy(lastSince = maxOf(latest.lastSince, msg.optLong("time", latest.lastSince)), seenIds = (latest.seenIds + id).takeLast(60))
            synchronized(lock) {
                val raw = loadRaw()
                raw.put("webhook", webhookJson(latest))
                saveRaw(raw)
            }
            fire(hook, id, text.ifBlank { "(empty webhook body)" }, msg.optLong("time", 0L) * 1000L)
            fired = true
        }
        return fired
    }

    private fun updateTrigger(id: String, change: (TriggerItem) -> TriggerItem) {
        synchronized(lock) {
            val raw = loadRaw()
            val arr = raw.optJSONArray("triggers") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                if (o.optString("id") == id) { arr.put(i, triggerJson(change(triggerFrom(o)))); raw.put("triggers", arr); saveRaw(raw); return }
            }
        }
    }

    private suspend fun fire(t: TriggerItem, eventId: String, eventText: String, eventAt: Long?) {
        val at = clock()
        val summary = TriggerRules.eventSummary(t.kind, eventText)
        val startedType = if (t.targetType == TriggerRules.TARGET_WORKFLOW) "Workflow" else "Saved instruction"
        val startedName = if (t.targetType == TriggerRules.TARGET_WORKFLOW) workflowName(t.workflowId) else t.instruction.take(80)
        var result = ""
        var ok = true
        try {
            result = if (t.targetType == TriggerRules.TARGET_WORKFLOW) runWorkflow(t.workflowId, eventText, t)
            else runInstruction(t.instruction, eventText, t)
            if (result.startsWith("Error:") || result.isBlank()) { ok = false; if (result.isBlank()) result = "The run returned no answer." }
        } catch (e: Exception) {
            ok = false
            result = "Error: " + BuiltInKeys.mask(e.message ?: "the run failed")
        }
        val ev = TriggerEvent(
            id = "ev-" + UUID.randomUUID().toString().take(8), at = at, triggerId = t.id, triggerName = t.name,
            kind = t.kind, summary = summary, eventText = eventText.take(1200), startedType = startedType,
            startedName = startedName, result = result.replace(Regex("\\s+"), " ").trim().take(300), ok = ok
        )
        synchronized(lock) {
            val raw = loadRaw()
            val old = raw.optJSONArray("events") ?: JSONArray()
            val out = JSONArray().put(eventJson(ev))
            for (i in 0 until minOf(old.length(), TriggerRules.MAX_EVENTS - 1)) out.put(old.get(i))
            raw.put("events", out)
            val arr = raw.optJSONArray("triggers") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                if (o.optString("id") == t.id) {
                    o.put("lastFiredAt", at)
                    if (t.kind == TriggerRules.KIND_GITHUB) o.put("cursor", eventId)
                }
            }
            raw.put("triggers", arr)
            saveRaw(raw)
        }
        if (t.kind == TriggerRules.KIND_GITHUB) updateTrigger(t.id) { it.copy(cursor = eventId, lastFiredAt = at) }
    }

    private fun workflowName(id: String): String {
        return try {
            val store = LrwStore(File(context.filesDir, "lrw"), incognito = { false })
            val ws = store.load()
            val arr = WorkflowRules.workflows(ws)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                if (o.optString("id") == id) return o.optString("name", id)
            }
            id
        } catch (e: Exception) { id }
    }
}
