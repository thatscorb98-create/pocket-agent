package com.corbin.pocketagent

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** Piece 28 workflow model, builder helpers and pure mesh layout shared by phone screens and tests. */
object WorkflowRules {
    const val LRW_ID = "money-loop"
    const val DAILY = "daily"
    const val HOURS = "hours"
    const val ON_OPEN = "open"
    const val MANUAL = "manual"

    val NODE_TYPES: List<Pair<String, String>> = listOf(
        "search_web" to "Search the web",
        "open_page" to "Open a page",
        "read_page" to "Read a page",
        "ask_model" to "Ask a model",
        "make_file" to "Make a file",
        "edit_file" to "Edit a file",
        "open_demo" to "Open a demo in the browser",
        "mail_draft" to "Write a mail draft",
        "wait_yes" to "Wait for my yes",
        "payment_link" to "Make a payment link",
        "save_leads" to "Save real leads"
    )

    fun typeLabel(type: String): String = NODE_TYPES.firstOrNull { it.first == type }?.second ?: "Ask a model"

    /** One default LRW workflow, editable the same way as any other workflow. */
    fun defaultLrwWorkflow(): JSONObject {
        fun n(id: String, type: String, label: String, instruction: String, status: String = "waiting", detail: String = "") =
            JSONObject()
                .put("id", id).put("type", type).put("label", label).put("instruction", instruction)
                .put("enabled", true).put("status", status).put("detail", detail).put("lastMs", 0L).put("stepIndex", -1)
        val nodes = JSONArray()
            .put(n("study", "ask_model", "Study what LRW sells", "Read the Local Reach Workshop memory: what it sells, prices, area and pitch rule."))
            .put(n("pick", "ask_model", "Pick service and niche", "Pick the Website service at \$349 one time and one Cleveland niche."))
            .put(n("search", "search_web", "Search real Cleveland leads", "Search the web for real Cleveland businesses with a real gap."))
            .put(n("save_leads", "save_leads", "Save real leads", "Save 3 real leads with real names, addresses, links and gaps."))
            .put(n("demo", "make_file", "Build premium demo page", "Build one premium one-page demo file for the best real lead."))
            .put(n("show_demo", "open_demo", "Open demo in browser", "Open the saved demo page in the browser card."))
            .put(n("draft", "mail_draft", "Write outreach draft", "Write the outreach message. Use a real contact route when no email exists."))
            .put(n("approval", "wait_yes", "Wait for your yes", "Wait for Corbin's yes on the approval card. Nothing is sent by itself."))
            .put(n("payment", "payment_link", "Collect payment with Stripe", "Make a real payment link only after Corbin's yes."))
        val ids = listOf("study", "pick", "search", "save_leads", "demo", "show_demo", "draft", "approval", "payment")
        val links = JSONArray()
        for (i in 0 until ids.size - 1) links.put(JSONObject().put("from", ids[i]).put("to", ids[i + 1]))
        return JSONObject()
            .put("id", LRW_ID)
            .put("name", "First money loop")
            .put("enabled", true)
            .put("trigger", JSONObject().put("type", DAILY).put("time", LrwRules.DEFAULT_TIME).put("hours", 4))
            .put("nodes", nodes)
            .put("links", links)
            .put("lastRunAt", 0L)
            .put("lastResult", "")
    }

    private fun enrichLegacy(legacy: JSONObject): JSONObject {
        val def = defaultLrwWorkflow()
        val oldNodes = legacy.optJSONArray("nodes") ?: JSONArray()
        val oldLinks = legacy.optJSONArray("links") ?: JSONArray()
        val defNodes = def.getJSONArray("nodes")
        val outNodes = JSONArray()
        for (i in 0 until defNodes.length()) {
            val dn = defNodes.getJSONObject(i)
            val id = dn.getString("id")
            var found: JSONObject? = null
            for (j in 0 until oldNodes.length()) {
                val on = oldNodes.optJSONObject(j) ?: continue
                if (on.optString("id") == id) { found = on; break }
            }
            val n = JSONObject(dn.toString())
            if (found != null) {
                if (found.optString("label").isNotBlank()) n.put("label", found.optString("label"))
                n.put("status", found.optString("status", "waiting"))
                n.put("detail", found.optString("detail", ""))
                if (found.has("instruction")) n.put("instruction", found.optString("instruction"))
                if (found.has("enabled")) n.put("enabled", found.optBoolean("enabled", true))
                if (found.has("lastMs")) n.put("lastMs", found.optLong("lastMs", 0L))
                if (found.has("stepIndex")) n.put("stepIndex", found.optInt("stepIndex", -1))
                if (found.has("type")) n.put("type", found.optString("type", dn.optString("type")))
                if (found.has("id")) n.put("id", found.optString("id"))
            }
            outNodes.put(n)
        }
        val out = JSONObject(def.toString())
        if (legacy.optString("name").isNotBlank()) out.put("name", legacy.optString("name"))
        out.put("nodes", outNodes)
        if (oldLinks.length() > 0) {
            val links = JSONArray()
            for (j in 0 until oldLinks.length()) {
                val l = oldLinks.optJSONObject(j) ?: continue
                if (l.optString("from").isNotBlank() && l.optString("to").isNotBlank()) {
                    links.put(JSONObject().put("from", l.optString("from")).put("to", l.optString("to")))
                }
            }
            if (links.length() > 0) out.put("links", links)
        }
        return out
    }

    /** Adds the workflows array, migrates piece 27 workspaces, and keeps legacy `workflow` in sync. */
    fun migrate(ws: JSONObject): JSONObject {
        val arr = ws.optJSONArray("workflows") ?: JSONArray()
        if (arr.length() == 0) {
            val legacy = ws.optJSONObject("workflow")
            arr.put(if (legacy != null) enrichLegacy(legacy) else defaultLrwWorkflow())
            ws.put("workflows", arr)
        } else {
            for (i in 0 until arr.length()) {
                val w = arr.optJSONObject(i) ?: continue
                if (w.optString("id") == LRW_ID) ws.put("workflow", legacyView(w))
            }
        }
        // Legacy workflow still needs the old shape for old screens/tests.
        val legacyNow = ws.optJSONObject("workflow") ?: defaultLrwWorkflow().also { ws.put("workflow", it) }
        if (legacyNow.optString("id").isBlank()) legacyNow.put("id", LRW_ID)
        if (legacyNow.optJSONArray("nodes") == null) legacyNow.put("nodes", defaultLrwWorkflow().getJSONArray("nodes"))
        if (legacyNow.optJSONArray("links") == null) legacyNow.put("links", defaultLrwWorkflow().getJSONArray("links"))
        return ws
    }

    fun workflows(ws: JSONObject): JSONArray {
        migrate(ws)
        return ws.getJSONArray("workflows")
    }

    fun find(ws: JSONObject, id: String? = null): JSONObject? {
        migrate(ws)
        val arr = workflows(ws)
        val want = id ?: LRW_ID
        for (i in 0 until arr.length()) {
            val w = arr.optJSONObject(i) ?: continue
            if (w.optString("id") == want) return w
        }
        return if (id == null) arr.optJSONObject(0) else null
    }

    fun newWorkflow(name: String): JSONObject = JSONObject()
        .put("id", "wf-" + UUID.randomUUID().toString().take(8))
        .put("name", name.ifBlank { "New workflow" }.take(80))
        .put("enabled", true)
        .put("trigger", JSONObject().put("type", MANUAL).put("time", LrwRules.DEFAULT_TIME).put("hours", 4))
        .put("nodes", JSONArray())
        .put("links", JSONArray())
        .put("lastRunAt", 0L)
        .put("lastResult", "")

    fun saveWorkflow(ws: JSONObject, wf: JSONObject) {
        val arr = workflows(ws)
        var replaced = false
        for (i in 0 until arr.length()) {
            val old = arr.optJSONObject(i) ?: continue
            if (old.optString("id") == wf.optString("id")) { arr.put(i, wf); replaced = true; break }
        }
        if (!replaced) arr.put(wf)
        if (wf.optString("id") == LRW_ID) ws.put("workflow", legacyView(wf))
        ws.put("updatedAt", System.currentTimeMillis())
    }

    fun deleteWorkflow(ws: JSONObject, id: String): Boolean {
        if (id == LRW_ID) return false
        val arr = workflows(ws)
        for (i in 0 until arr.length()) {
            if (arr.optJSONObject(i)?.optString("id") == id) { arr.remove(i); return true }
        }
        return false
    }

    /** Old flat workflow shape for piece 27 compatibility: pending instead of waiting. */
    fun legacyView(wf: JSONObject): JSONObject {
        val copy = JSONObject(wf.toString())
        val nodes = copy.optJSONArray("nodes")
        if (nodes != null) {
            for (i in 0 until nodes.length()) {
                val n = nodes.optJSONObject(i) ?: continue
                val s = mapStatus(n.optString("status"))
                n.put("status", if (s == "waiting" || s == "running") "pending" else s)
            }
        }
        return copy
    }

    fun addNode(wf: JSONObject, type: String, label: String = ""): JSONObject {
        val nodes = wf.optJSONArray("nodes") ?: JSONArray().also { wf.put("nodes", it) }
        val id = "n-" + (nodes.length() + 1) + "-" + UUID.randomUUID().toString().take(4)
        val node = JSONObject()
            .put("id", id)
            .put("type", type)
            .put("label", label.ifBlank { typeLabel(type) }.take(48))
            .put("instruction", "")
            .put("enabled", true)
            .put("status", "waiting")
            .put("detail", "")
            .put("lastMs", 0L)
            .put("stepIndex", -1)
        nodes.put(node)
        relink(wf)
        return node
    }

    fun removeNode(wf: JSONObject, index: Int) {
        val nodes = wf.optJSONArray("nodes") ?: return
        if (index in 0 until nodes.length()) nodes.remove(index)
        relink(wf)
    }

    /** Moves a step up or down and rebuilds the chain links. */
    fun moveNode(wf: JSONObject, index: Int, delta: Int): Boolean {
        val nodes = wf.optJSONArray("nodes") ?: return false
        val to = index + delta
        if (index !in 0 until nodes.length() || to !in 0 until nodes.length()) return false
        val item = nodes.getJSONObject(index)
        nodes.remove(index)
        // JSONArray has no insert; rebuild.
        val arr = JSONArray()
        for (i in 0 until nodes.length()) {
            if (i == to) arr.put(item)
            arr.put(nodes.getJSONObject(i))
        }
        if (to == nodes.length()) arr.put(item)
        wf.put("nodes", arr)
        relink(wf)
        return true
    }

    fun toggleNode(wf: JSONObject, index: Int) {
        val nodes = wf.optJSONArray("nodes") ?: return
        val n = nodes.optJSONObject(index) ?: return
        n.put("enabled", !n.optBoolean("enabled", true))
        relink(wf)
    }

    /** Keeps links as a simple chain in reading order. */
    fun relink(wf: JSONObject) {
        val nodes = wf.optJSONArray("nodes") ?: return
        val links = JSONArray()
        var last: String? = null
        for (i in 0 until nodes.length()) {
            val n = nodes.optJSONObject(i) ?: continue
            if (!n.optBoolean("enabled", true)) continue
            val id = n.optString("id")
            if (last != null) links.put(JSONObject().put("from", last).put("to", id))
            last = id
        }
        wf.put("links", links)
    }

    fun triggerLine(wf: JSONObject): String {
        val t = wf.optJSONObject("trigger") ?: JSONObject()
        return when (t.optString("type", MANUAL)) {
            DAILY -> "Daily at ${t.optString("time", LrwRules.DEFAULT_TIME)}"
            HOURS -> "Every ${t.optInt("hours", 4).coerceAtLeast(1)} hours"
            ON_OPEN -> "On open"
            else -> "Manual"
        }
    }

    fun isDue(wf: JSONObject, lastRunDay: String, now: Long, nowMinute: Int? = null): Boolean {
        if (!wf.optBoolean("enabled", true)) return false
        val t = wf.optJSONObject("trigger") ?: return false
        return when (t.optString("type", MANUAL)) {
            DAILY -> {
                val mins = LrwRules.timeMinutes(t.optString("time", LrwRules.DEFAULT_TIME)) ?: return false
                val cal = java.util.Calendar.getInstance().apply { timeInMillis = now }
                val cur = nowMinute ?: (cal.get(java.util.Calendar.HOUR_OF_DAY) * 60 + cal.get(java.util.Calendar.MINUTE))
                cur >= mins && lastRunDay != LrwRules.dayKey(now)
            }
            MANUAL -> false
            else -> false
        }
    }

    /** Maps a tool call made during a run to the workflow node that represents it. */
    fun mapToolToNode(tool: String): String? = when (tool) {
        "web_search" -> "search"
        "lrw_save_lead" -> "save_leads"
        "lrw_make_demo" -> "demo"
        "lrw_open_demo" -> "show_demo"
        "lrw_save_draft" -> "draft"
        "mail_send", "mail_draft" -> "draft"
        "stripe_payment_link" -> "payment"
        "lrw_workspace_read", "lrw_note" -> "study"
        else -> null
    }

    fun mapStatus(s: String): String = when (s) {
        "pending", "blocked", "" -> "waiting"
        "running" -> "running"
        "done" -> "done"
        "failed" -> "failed"
        "skipped" -> "skipped"
        else -> "waiting"
    }

    fun setNode(ws: JSONObject, wfId: String?, nodeId: String, status: String, detail: String = "", ms: Long = -1L, stepIndex: Int = Int.MIN_VALUE) {
        migrate(ws)
        val wf = find(ws, wfId ?: LRW_ID) ?: return
        val nodes = wf.optJSONArray("nodes") ?: return
        for (i in 0 until nodes.length()) {
            val n = nodes.optJSONObject(i) ?: continue
            if (n.optString("id") == nodeId) {
                n.put("status", mapStatus(status))
                if (detail.isNotBlank()) n.put("detail", detail.take(180))
                if (ms >= 0L) n.put("lastMs", ms)
                if (stepIndex != Int.MIN_VALUE) n.put("stepIndex", stepIndex)
                break
            }
        }
        if ((wfId ?: LRW_ID) == LRW_ID) {
            // Keep old flat workflow nodes in step for old code and tests.
            val legacy = ws.optJSONObject("workflow") ?: return
            val ln = legacy.optJSONArray("nodes") ?: return
            for (i in 0 until ln.length()) {
                val n = ln.optJSONObject(i) ?: continue
                if (n.optString("id") == nodeId) {
                    n.put("status", if (status == "waiting" || status == "running") "pending" else status)
                    if (detail.isNotBlank()) n.put("detail", detail.take(180))
                    break
                }
            }
        }
    }

    fun resetRun(ws: JSONObject, wfId: String? = null) {
        val wf = find(ws, wfId) ?: return
        val nodes = wf.optJSONArray("nodes") ?: return
        for (i in 0 until nodes.length()) {
            val n = nodes.optJSONObject(i) ?: continue
            n.put("status", if (n.optBoolean("enabled", true)) "waiting" else "skipped")
            n.put("detail", if (n.optBoolean("enabled", true)) "" else "Turned off")
            n.put("lastMs", 0L)
            n.put("stepIndex", -1)
        }
    }

    fun markFinished(wf: JSONObject, summary: String, now: Long) {
        wf.put("lastRunAt", now)
        wf.put("lastResult", summary.take(240))
        val nodes = wf.optJSONArray("nodes") ?: return
        for (i in 0 until nodes.length()) {
            val n = nodes.optJSONObject(i) ?: continue
            if (mapStatus(n.optString("status")) == "running") {
                n.put("status", "done")
                if (n.optString("detail").isBlank()) n.put("detail", "Finished")
            }
        }
    }

    /** One-line summary of a node's last result. */
    fun shortDetail(n: JSONObject): String {
        val d = n.optString("detail").trim()
        if (d.isNotBlank()) return d.lineSequence().firstOrNull().orEmpty().take(48)
        return when (mapStatus(n.optString("status"))) {
            "waiting" -> if (n.optString("type") == "wait_yes") "Waiting for your yes" else "Waiting"
            "running" -> "Running now"
            "done" -> "Done"
            "failed" -> "Failed"
            "skipped" -> "Skipped"
            else -> ""
        }
    }
}

/** A placed node box in dp units. Pure data so layout tests run without Android. */
data class MeshBox(
    val id: String,
    val label: String,
    val detail: String,
    val status: String,
    val x: Float,
    val y: Float,
    val w: Float,
    val h: Float
)

data class MeshLink(val from: String, val to: String)

data class MeshLayout(
    val boxes: List<MeshBox>,
    val links: List<MeshLink>,
    val width: Float,
    val height: Float,
    val columns: Int
)

/**
 * Deterministic reading-order layout. Columns adapt to width, positions never overlap,
 * and the result is recomputed only when the workflow or canvas width changes.
 */
object MeshLayoutRules {
    const val NODE_W_DP = 170f
    const val NODE_H_DP = 70f
    const val GAP_X_DP = 18f
    const val GAP_Y_DP = 28f
    const val PAD_DP = 12f

    fun columnsFor(widthDp: Float): Int = when {
        widthDp >= 980f -> 4
        widthDp >= 700f -> 3
        else -> 2
    }

    fun layout(wf: JSONObject, widthDp: Float): MeshLayout {
        val nodes = wf.optJSONArray("nodes") ?: JSONArray()
        val enabledNodes = mutableListOf<JSONObject>()
        for (i in 0 until nodes.length()) {
            val n = nodes.optJSONObject(i) ?: continue
            if (n.optBoolean("enabled", true)) enabledNodes.add(n)
        }
        val cols = columnsFor(widthDp).coerceAtLeast(1)
        val pad = PAD_DP
        val gapX = GAP_X_DP
        val gapY = GAP_Y_DP
        val nodeW = ((widthDp - pad * 2 - gapX * (cols - 1)) / cols).coerceIn(96f, NODE_W_DP)
        val nodeH = NODE_H_DP
        val boxes = mutableListOf<MeshBox>()
        for ((i, n) in enabledNodes.withIndex()) {
            val row = i / cols
            val col = i % cols
            boxes.add(
                MeshBox(
                    id = n.optString("id"),
                    label = n.optString("label").ifBlank { WorkflowRules.typeLabel(n.optString("type")) },
                    detail = WorkflowRules.shortDetail(n),
                    status = WorkflowRules.mapStatus(n.optString("status")),
                    x = pad + col * (nodeW + gapX),
                    y = pad + row * (nodeH + gapY),
                    w = nodeW,
                    h = nodeH
                )
            )
        }
        val ids = boxes.map { it.id }.toSet()
        val links = mutableListOf<MeshLink>()
        val rawLinks = wf.optJSONArray("links") ?: JSONArray()
        for (i in 0 until rawLinks.length()) {
            val l = rawLinks.optJSONObject(i) ?: continue
            val from = l.optString("from"); val to = l.optString("to")
            if (from in ids && to in ids) links.add(MeshLink(from, to))
        }
        if (links.isEmpty()) {
            for (i in 0 until boxes.size - 1) links.add(MeshLink(boxes[i].id, boxes[i + 1].id))
        }
        val rows = if (boxes.isEmpty()) 0 else (boxes.size + cols - 1) / cols
        val height = pad * 2 + rows * nodeH + (rows - 1).coerceAtLeast(0) * gapY
        return MeshLayout(boxes, links, widthDp, if (rows == 0) 80f else height, cols)
    }
}
