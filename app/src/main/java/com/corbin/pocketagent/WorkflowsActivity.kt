package com.corbin.pocketagent

import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Piece 28 workflows list: name, trigger, last run/result, on/off, Run now, Edit, Mesh. */
class WorkflowsActivity : AppCompatActivity() {
    private lateinit var store: LrwStore
    private lateinit var files: FileStore
    private lateinit var palette: Palette
    private var d = 1f
    private lateinit var list: LinearLayout
    private var runningCustom = false

    private fun mode(): Mode =
        if (intent.getStringExtra("mode") == Mode.ABLITERATED.name) Mode.ABLITERATED else Mode.NORMAL

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val incognito = mode() == Mode.ABLITERATED
        palette = Palettes.forMode(mode())
        d = resources.displayMetrics.density
        val docsDir = getExternalFilesDir(android.os.Environment.DIRECTORY_DOCUMENTS) ?: File(filesDir, "documents")
        files = FileStore(docsDir, File(cacheDir, "incognito_files")) { incognito }
        store = LrwStore(File(filesDir, "lrw"), incognito = { incognito })

        val root = ScrollView(this).apply { isFillViewport = true; clipToPadding = false }
        Ui.applyEdgeToEdge(this, root, root)
        Ui.styleScreen(root, palette)
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(28))
        }
        root.addView(column, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        setContentView(root)

        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(56)
        }
        val back = ImageButton(this).apply {
            setImageResource(R.drawable.ic_arrow_back)
            background = null
            contentDescription = "Back"
            setOnClickListener { finish() }
        }
        Ui.iconButton(back, palette, d)
        top.addView(back, LinearLayout.LayoutParams(dp(40), dp(40)))
        top.addView(TextView(this).apply {
            text = "Workflows"
            textSize = 19f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(palette.textPrimary)
            setPadding(dp(8), 0, 0, 0)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val add = Button(this).apply { text = "New"; isAllCaps = false }
        Ui.primaryButton(add, palette, d, 12f)
        add.setOnClickListener {
            if (mode() == Mode.ABLITERATED) return@setOnClickListener
            startActivity(Intent(this, WorkflowBuilderActivity::class.java).putExtra("new", true).putExtra("mode", mode().name))
            finish()
        }
        top.addView(add, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(40)))
        column.addView(top)

        column.addView(TextView(this).apply {
            text = "Set up plain steps. Each workflow is saved as nodes and links and can be drawn as a mesh. Local Reach Workshop is the default and edits the same way. Abliterated mode never reads or writes workflows."
            textSize = 13f
            setTextColor(palette.textSecondary)
            setLineSpacing(dp(3).toFloat(), 1f)
            setPadding(dp(2), 0, dp(2), dp(10))
        })

        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        column.addView(list)
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun dp(v: Int): Int = (v * d).toInt()

    private fun refresh() {
        list.removeAllViews()
        if (mode() == Mode.ABLITERATED) {
            list.addView(card("Abliterated mode", "Workflows are off. Nothing is read or written. Switch to Normal to open workflows."))
            return
        }
        val ws = store.load()
        val arr = WorkflowRules.workflows(ws)
        for (i in 0 until arr.length()) {
            val wf = arr.optJSONObject(i) ?: continue
            list.addView(workflowCard(wf, ws))
        }
    }

    private fun card(title: String, text: String): LinearLayout {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = Ui.cardBackground(d, palette.cardTop, palette.cardBottom, palette.cardStroke, 16f)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) }
        }
        box.addView(TextView(this).apply {
            this.text = title
            textSize = 13f
            setTextColor(palette.textSecondary)
        })
        box.addView(TextView(this).apply {
            this.text = text
            textSize = 14.5f
            setTextColor(palette.textOnCard)
            setLineSpacing(dp(3).toFloat(), 1f)
            setPadding(0, dp(4), 0, 0)
        })
        return box
    }

    private fun workflowCard(wf: JSONObject, ws: JSONObject): LinearLayout {
        val id = wf.optString("id")
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = Ui.cardBackground(d, palette.cardTop, palette.cardBottom, palette.cardStroke, 16f)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) }
        }
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        head.addView(TextView(this).apply {
            text = wf.optString("name", "Workflow") + (if (id == WorkflowRules.LRW_ID) "  (default)" else "")
            textSize = 16f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(palette.textOnCard)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val sw = Switch(this).apply {
            isChecked = wf.optBoolean("enabled", true)
            contentDescription = "Turn workflow on or off"
            setOnCheckedChangeListener { _, on ->
                val w = store.load()
                val target = WorkflowRules.find(w, id) ?: return@setOnCheckedChangeListener
                target.put("enabled", on)
                WorkflowRules.saveWorkflow(w, target)
                store.save(w)
                if (id == WorkflowRules.LRW_ID) {
                    val sched = w.optJSONObject("schedule") ?: JSONObject().also { w.put("schedule", it) }
                    sched.put("enabled", on)
                    store.save(w)
                    LrwAlarmScheduler.schedule(this@WorkflowsActivity, w)
                }
            }
        }
        head.addView(sw)
        box.addView(head)

        val lastAt = wf.optLong("lastRunAt", 0L)
        val whenText = if (lastAt > 0L) java.text.SimpleDateFormat("MMM d, HH:mm", java.util.Locale.US).format(java.util.Date(lastAt)) else "never"
        val lastResult = wf.optString("lastResult").ifBlank { "no result yet" }.lineSequence().firstOrNull().orEmpty().take(110)
        val nodes = wf.optJSONArray("nodes") ?: JSONArray()
        val links = wf.optJSONArray("links") ?: JSONArray()
        box.addView(TextView(this).apply {
            text = "Trigger: ${WorkflowRules.triggerLine(wf)}\nLast run: $whenText\nResult: $lastResult\n${nodes.length()} nodes · ${links.length()} links"
            textSize = 13.5f
            setTextColor(palette.textSecondary)
            setLineSpacing(dp(2).toFloat(), 1f)
            setPadding(0, dp(6), 0, dp(8))
        })

        val row1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val run = Button(this).apply { text = "Run now"; isAllCaps = false }
        Ui.primaryButton(run, palette, d, 12f)
        run.setOnClickListener { runNow(id) }
        row1.addView(run, LinearLayout.LayoutParams(0, dp(42), 1f))
        val mesh = Button(this).apply { text = "Mesh"; isAllCaps = false }
        Ui.quietButton(mesh, palette, d, 12f)
        mesh.setOnClickListener {
            startActivity(Intent(this, WorkflowMeshActivity::class.java)
                .putExtra("workflow_id", id).putExtra("mode", mode().name))
        }
        row1.addView(mesh, LinearLayout.LayoutParams(0, dp(42), 1f).apply { marginStart = dp(6) })
        box.addView(row1)

        val row2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(6), 0, 0) }
        val edit = Button(this).apply { text = "Edit"; isAllCaps = false }
        Ui.quietButton(edit, palette, d, 12f)
        edit.setOnClickListener {
            startActivity(Intent(this, WorkflowBuilderActivity::class.java)
                .putExtra("workflow_id", id).putExtra("mode", mode().name))
            finish()
        }
        row2.addView(edit, LinearLayout.LayoutParams(0, dp(40), 1f))
        if (id != WorkflowRules.LRW_ID) {
            val del = Button(this).apply { text = "Delete"; isAllCaps = false }
            Ui.quietButton(del, palette, d, 12f)
            del.setOnClickListener {
                val w = store.load()
                if (WorkflowRules.deleteWorkflow(w, id)) {
                    store.save(w)
                    refresh()
                }
            }
            row2.addView(del, LinearLayout.LayoutParams(0, dp(40), 1f).apply { marginStart = dp(6) })
        }
        box.addView(row2)
        return box
    }

    private fun runNow(id: String) {
        if (mode() == Mode.ABLITERATED) return
        if (!LrwAlarmScheduler.hasNetwork(this)) {
            Toast.makeText(this, "No network. A run needs the internet to find real facts.", Toast.LENGTH_LONG).show()
            return
        }
        if (id == WorkflowRules.LRW_ID) {
            val i = Intent(this, LrwRunService::class.java)
                .putExtra("trigger", "manual")
                .putExtra("line", "Local Reach Workshop run started from Workflows.")
            if (android.os.Build.VERSION.SDK_INT >= 26) startForegroundService(i) else startService(i)
            Toast.makeText(this, "Run started. Open Mesh to watch it light up.", Toast.LENGTH_SHORT).show()
            return
        }
        if (runningCustom) return
        runningCustom = true
        Toast.makeText(this, "Running workflow steps…", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            runCustom(id)
            runningCustom = false
            refresh()
        }
    }

    /** Simple real runner for a custom workflow. Outward steps stop at waiting for Corbin's yes. */
    private suspend fun runCustom(id: String) {
        val started = System.currentTimeMillis()
        withContext(Dispatchers.IO) {
            val ws = store.load()
            val wf = WorkflowRules.find(ws, id) ?: return@withContext
            WorkflowRules.resetRun(ws, id)
            WorkflowRules.saveWorkflow(ws, wf)
            store.save(ws)
            val box = LrwToolbox(store = store, files = files, incognito = { false }, approve = { null })
            val nodes = wf.optJSONArray("nodes") ?: JSONArray()
            for (i in 0 until nodes.length()) {
                val n = nodes.optJSONObject(i) ?: continue
                if (!n.optBoolean("enabled", true)) continue
                val nodeId = n.optString("id")
                val type = n.optString("type")
                val instr = n.optString("instruction").ifBlank { n.optString("label") }
                WorkflowRules.setNode(ws, id, nodeId, "running", "Running now")
                WorkflowRules.saveWorkflow(ws, wf); store.save(ws)
                val t0 = System.currentTimeMillis()
                var status = "done"; var detail = ""
                when (type) {
                    "wait_yes", "payment_link", "mail_draft" -> {
                        status = "waiting"
                        detail = if (type == "wait_yes") "Waiting for your yes" else "Waiting for your yes in chat/LRW"
                    }
                    "search_web" -> {
                        val q = instr.ifBlank { "Cleveland Ohio local business" }
                        val res = box.run(ToolCall("web_search", JSONObject().put("query", q).put("max_results", 6)))
                        status = if (res?.ok == true) "done" else "failed"
                        detail = res?.text?.lineSequence()?.firstOrNull()?.take(110) ?: "Search failed"
                        // web_search updates LRW node; keep this custom node too.
                    }
                    "open_page", "read_page" -> {
                        val url = Regex("https?://[^\\s\"']+").find(instr)?.value ?: ""
                        if (url.isBlank()) { status = "failed"; detail = "No real URL in the instruction" }
                        else {
                            val info = BackgroundWeb.fetchPage(url)
                            status = if (info.error == null) "done" else "failed"
                            detail = if (info.error == null) (info.title.ifBlank { url }).take(100) else ("Could not read page: " + info.error!!.take(60))
                        }
                    }
                    "make_file", "edit_file" -> {
                        val name = Regex("[A-Za-z0-9_.-]+\\.(html|txt|md|json)").find(instr)?.value ?: ("workflow-" + nodeId + ".txt")
                        val body = if (name.endsWith(".html")) LrwRules.buildDemoHtml(instr.take(60), "Website", "", "", instr) else instr
                        try {
                            val dir = files.activeDir(); dir.mkdirs()
                            File(dir, File(name).name).writeText(body, Charsets.UTF_8)
                            status = "done"; detail = "Saved ${File(name).name}"
                        } catch (e: Exception) { status = "failed"; detail = "File write failed" }
                    }
                    else -> { status = "skipped"; detail = "Run this step in a Local Reach Workshop run or chat" }
                }
                WorkflowRules.setNode(ws, id, nodeId, status, detail, System.currentTimeMillis() - t0)
                WorkflowRules.saveWorkflow(ws, wf); store.save(ws)
                if (status == "waiting") break
            }
            WorkflowRules.markFinished(wf, "Custom workflow run finished. Nothing was sent.", System.currentTimeMillis())
            WorkflowRules.saveWorkflow(ws, wf)
            ws.optJSONObject("schedule")?.put("lastRunDay", LrwRules.dayKey(System.currentTimeMillis()))
            store.markRun("manual", "Custom workflow ${wf.optString("name")} finished. Nothing was sent.", ws, System.currentTimeMillis())
        }
    }
}
