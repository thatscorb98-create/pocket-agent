package com.corbin.pocketagent

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Runs the real Local Reach Workshop loop outside the chat window, for the closed-app
 * auto-start and for a Run now from the workflow mesh. Uses the same model client, system
 * prompt and tool box as the in-app run. Every node status is written to the workspace
 * file as it changes, so the mesh can light up live.
 */
class LrwRunEngine(private val context: Context) {
    private data class StepRec(val label: String, val state: String, val detail: String)

    suspend fun run(trigger: String, onUpdate: (String) -> Unit = {}): String = withContext(Dispatchers.IO) {
        val runStartedAt = System.currentTimeMillis()
        val dir = File(context.filesDir, "lrw")
        val store = LrwStore(dir, incognito = { false })
        val ws = store.load()
        val wf = WorkflowRules.find(ws, WorkflowRules.LRW_ID)
        val id = WorkflowRules.LRW_ID
        WorkflowRules.resetRun(ws, id)
        val steps = mutableListOf<StepRec>()
        fun syncWf() {
            val w = WorkflowRules.find(ws, id)
            if (w != null) WorkflowRules.saveWorkflow(ws, w)
        }
        // Tools write leads, demos, drafts, money and memory through their own workspace load.
        // Merge those real saved fields before each save so this run never overwrites them.
        fun saveAll() {
            try {
                val disk = store.load()
                for (k in listOf("leads", "demos", "drafts", "money", "memory", "runs")) {
                    val v = disk.opt(k)
                    if (v != null) ws.put(k, v)
                }
            } catch (e: Exception) { }
            store.save(ws)
        }
        if (wf != null) {
            wf.put("lastResult", "Running now")
            WorkflowRules.saveWorkflow(ws, wf)
        }
        // Study is the first step and starts before the first model choice.
        WorkflowRules.setNode(ws, id, "study", "running", "Reading the workshop memory")
        saveAll()
        onUpdate("Reading Local Reach Workshop memory")

        if (ModePrefs.isAbliterated(context)) {
            return@withContext stopEarly(store, ws, id, trigger, steps, "Abliterated mode: Local Reach Workshop is off. Nothing was read or written.", onUpdate, runStartedAt)
        }
        val endpoints = BuiltInKeys.normalEndpoints()
        if (endpoints.isEmpty()) {
            return@withContext stopEarly(store, ws, id, trigger, steps, "Local Reach Workshop could not run: this build has no built-in model key.", onUpdate, runStartedAt)
        }
        val docsDir = context.getExternalFilesDir(android.os.Environment.DIRECTORY_DOCUMENTS) ?: File(context.filesDir, "documents")
        val files = FileStore(docsDir, File(context.cacheDir, "incognito_files")) { false }
        val db = MemoryDb(context)
        val memory = MemoryService(db, incognito = { false })
        val tools = ToolRunner(
            memory = memory,
            files = files,
            web = BackgroundWeb(),
            background = false,
            lrwStore = store,
            incognito = { false }
        )
        var currentTool: String? = null
        var currentNode: String? = null
        var nodeStartedAt = 0L
        var currentStepLabel = ""
        var stepStartedAt = 0L
        var activeNode = "study"
        var runIndex = 0

        fun markEarlierDone(nodeId: String) {
            val w = WorkflowRules.find(ws, id) ?: return
            val nodes = w.optJSONArray("nodes") ?: return
            var target = -1
            for (i in 0 until nodes.length()) if (nodes.optJSONObject(i)?.optString("id") == nodeId) { target = i; break }
            if (target <= 0) return
            var changed = false
            for (i in 0 until target) {
                val n = nodes.optJSONObject(i) ?: continue
                val t = n.optString("type")
                if (t != "wait_yes" && t != "payment_link" && WorkflowRules.mapStatus(n.optString("status")) == "waiting") {
                    n.put("status", "done")
                    if (n.optString("detail").isBlank()) n.put("detail", "Done")
                    changed = true
                }
            }
            if (changed) { WorkflowRules.saveWorkflow(ws, w); saveAll() }
        }

        fun setRunning(nodeId: String, detail: String = "Running now") {
            if (activeNode != nodeId) {
                val prev = activeNode
                val prevMs = System.currentTimeMillis() - nodeStartedAt
                if (nodeStartedAt > 0L) WorkflowRules.setNode(ws, id, prev, "done", "", prevMs)
            }
            activeNode = nodeId
            nodeStartedAt = System.currentTimeMillis()
            WorkflowRules.setNode(ws, id, nodeId, "running", detail)
            syncWf()
            saveAll()
            onUpdate(detail)
        }

        try {
            val agent = Agent(ModelClient())
            val summary = agent.run(
                endpoints = endpoints,
                maxSteps = 28,
                history = listOf(ChatMessage("user", "Run Local Reach Workshop now. Follow the workflow steps in order and stop before any outward action.")),
                tools = tools,
                system = LrwPrompt.system(ws),
                onStepStart = { label ->
                    currentStepLabel = label
                    stepStartedAt = System.currentTimeMillis()
                    val idx = runIndex++
                    // Attach the chat step row index to the node that is running when possible.
                    val node = WorkflowRules.mapToolToNode(currentTool ?: "")
                    if (node != null) WorkflowRules.setNode(ws, id, node, "running", "", stepIndex = idx)
                    syncWf(); saveAll()
                    steps.add(StepRec(label, "running", ""))
                    onUpdate(label)
                },
                onStepResult = { label, line, ok ->
                    if (steps.isNotEmpty()) {
                        val last = steps.removeAt(steps.size - 1)
                        steps.add(StepRec(label, if (ok) "done" else "failed", line.take(160)))
                    }
                    val node = WorkflowRules.mapToolToNode(currentTool ?: "")
                    if (node != null) {
                        val ms = System.currentTimeMillis() - (if (nodeStartedAt > 0L) nodeStartedAt else stepStartedAt)
                        val detail = if (line.isNotBlank()) line.take(120) else if (ok) "Done" else "Failed"
                        if (currentTool == "lrw_save_draft") {
                            // The draft is done, then the approval node waits for Corbin.
                            WorkflowRules.setNode(ws, id, node, "done", detail, ms)
                            val draft = ws.optJSONArray("drafts")?.optJSONObject((ws.optJSONArray("drafts")?.length() ?: 1) - 1)
                            val route = draft?.optString("contactRoute").orEmpty()
                            val waitDetail = if (route.isNotBlank()) "Waiting for your yes: reach lead via $route" else "Waiting for your yes"
                            WorkflowRules.setNode(ws, id, "approval", "waiting", waitDetail)
                            activeNode = "approval"; nodeStartedAt = 0L
                        } else {
                            WorkflowRules.setNode(ws, id, node, if (ok) "done" else "failed", detail, ms)
                        }
                        syncWf(); saveAll()
                    }
                },
                onToolStart = { call ->
                    currentTool = call.name
                    val node = WorkflowRules.mapToolToNode(call.name)
                    if (node != null && node != "study") {
                        markEarlierDone(node)
                        val prev = activeNode
                        if (nodeStartedAt > 0L && prev != node) {
                            WorkflowRules.setNode(ws, id, prev, "done", "", System.currentTimeMillis() - nodeStartedAt)
                        }
                        activeNode = node
                        nodeStartedAt = System.currentTimeMillis()
                        val detail = when (call.name) {
                            "web_search" -> "Searching the web for: " + call.args.optString("query").take(60)
                            "lrw_save_lead" -> "Saving lead: " + call.args.optString("name").take(50)
                            "lrw_make_demo" -> "Building demo page: " + call.args.optString("lead").take(50)
                            "lrw_open_demo" -> "Opening demo page in the browser card"
                            "lrw_save_draft" -> "Writing outreach draft"
                            else -> "Running now"
                        }
                        WorkflowRules.setNode(ws, id, node, "running", detail)
                        syncWf(); saveAll()
                        onUpdate(detail)
                    }
                },
                onStepDetail = { _, _, _ -> },
                onStepEnd = { _, _, _ -> },
                hardStopMs = 20 * 60_000L
            )
            val finalSummary = if (summary.contains("Nothing was sent", ignoreCase = true)) summary else summary.trimEnd() + "\n\nNothing was sent."
            if (activeNode == "study") WorkflowRules.setNode(ws, id, "study", "done", "Workshop memory read", if (nodeStartedAt > 0) System.currentTimeMillis() - nodeStartedAt else 1)
            val wfNow = WorkflowRules.find(ws, id)
            if (wfNow != null) {
                for (i in 0 until (wfNow.optJSONArray("nodes")?.length() ?: 0)) {
                    val n = wfNow.optJSONArray("nodes")!!.getJSONObject(i)
                    if (WorkflowRules.mapStatus(n.optString("status")) == "running") {
                        n.put("status", "done")
                    }
                }
                WorkflowRules.saveWorkflow(ws, wfNow)
            }
            val endedAt = System.currentTimeMillis()
            val runFailed = finalSummary.contains("stopped early", ignoreCase = true) ||
                finalSummary.startsWith("Run failed", ignoreCase = true) ||
                finalSummary.contains("could not run", ignoreCase = true)
            store.markRun(trigger, finalSummary, ws, endedAt, endedAt - runStartedAt, if (runFailed) "failed" else "done")
            val runs = ws.optJSONArray("runs")
            val lastRun = runs?.optJSONObject((runs.length() ?: 1) - 1)
            if (lastRun != null) {
                lastRun.put("steps", stepsJson(steps))
                lastRun.put("auto", trigger == "auto" || trigger == "alarm" || trigger == "service")
            }
            saveAll()
            onUpdate("Finished")
            finalSummary
        } catch (e: Exception) {
            stopEarly(store, ws, id, trigger, steps, "Local Reach Workshop run stopped: " + BuiltInKeys.mask(e.message ?: "unknown error"), onUpdate, runStartedAt)
        }
    }

    private fun stepsJson(steps: List<StepRec>): JSONArray {
        val arr = JSONArray()
        for (s in steps) arr.put(JSONObject().put("label", s.label).put("state", s.state).put("detail", s.detail))
        return arr
    }

    private fun stopEarly(store: LrwStore, ws: JSONObject, wfId: String, trigger: String, steps: List<StepRec>, line: String, onUpdate: (String) -> Unit, startedAt: Long): String {
        val wf = WorkflowRules.find(ws, wfId)
        if (wf != null) {
            val nodes = wf.optJSONArray("nodes")
            if (nodes != null) {
                var marked = false
                for (i in 0 until nodes.length()) {
                    val n = nodes.optJSONObject(i) ?: continue
                    val st = WorkflowRules.mapStatus(n.optString("status"))
                    if (st == "running") {
                        n.put("status", "failed")
                        n.put("detail", line.take(120))
                        marked = true
                    } else if (st == "waiting" && !marked) {
                        n.put("status", "skipped")
                        n.put("detail", "Run stopped")
                    }
                }
            }
            WorkflowRules.saveWorkflow(ws, wf)
        }
        ws.optJSONObject("schedule")?.put("lastRunDay", LrwRules.dayKey(System.currentTimeMillis()))
        val endedAt = System.currentTimeMillis()
        store.markRun(trigger, line, ws, endedAt, endedAt - startedAt, "failed")
        val runs = ws.optJSONArray("runs")
        val lastRun = runs?.optJSONObject((runs.length() ?: 1) - 1)
        if (lastRun != null) {
            lastRun.put("steps", stepsJson(steps))
            lastRun.put("auto", trigger == "auto" || trigger == "alarm" || trigger == "service")
        }
        store.save(ws)
        onUpdate(line)
        return line
    }
}
