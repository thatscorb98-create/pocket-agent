package com.corbin.pocketagent

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import org.json.JSONObject
import java.io.File

/** Piece 28 live mesh canvas: draws a workflow, follows a run as it happens, opens node details. */
class WorkflowMeshActivity : AppCompatActivity() {
    private lateinit var store: LrwStore
    private lateinit var palette: Palette
    private var d = 1f
    private var wfId: String = WorkflowRules.LRW_ID
    private lateinit var mesh: WorkflowMeshView
    private lateinit var statusLine: TextView
    private lateinit var runBtn: Button
    private val handler = Handler(Looper.getMainLooper())
    private var lastFingerprint = ""
    private var incognito = false

    private fun mode(): Mode =
        if (intent.getStringExtra("mode") == Mode.ABLITERATED.name) Mode.ABLITERATED else Mode.NORMAL

    private val poll = object : Runnable {
        override fun run() {
            refresh()
            handler.postDelayed(this, 350L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        incognito = mode() == Mode.ABLITERATED
        palette = Palettes.forMode(mode())
        d = resources.displayMetrics.density
        wfId = intent.getStringExtra("workflow_id") ?: WorkflowRules.LRW_ID
        store = LrwStore(File(filesDir, "lrw"), incognito = { incognito })

        val root = ScrollView(this).apply { isFillViewport = true; clipToPadding = false }
        Ui.applyEdgeToEdge(this, root, root)
        Ui.styleScreen(root, palette)
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(24))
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
            text = "Workflow mesh"
            textSize = 19f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(palette.textPrimary)
            setPadding(dp(8), 0, 0, 0)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val edit = Button(this).apply { text = "Edit"; isAllCaps = false }
        Ui.quietButton(edit, palette, d, 12f)
        edit.setOnClickListener {
            startActivity(Intent(this, WorkflowBuilderActivity::class.java)
                .putExtra("workflow_id", wfId)
                .putExtra("mode", mode().name))
            finish()
        }
        top.addView(edit, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(40)))
        column.addView(top)

        statusLine = TextView(this).apply {
            textSize = 13f
            setTextColor(palette.textSecondary)
            setPadding(dp(2), 0, dp(2), dp(8))
            setLineSpacing(dp(2).toFloat(), 1f)
        }
        column.addView(statusLine)

        mesh = WorkflowMeshView(this) { box -> showNodeDetail(box) }
        mesh.setPalette(palette)
        column.addView(mesh, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val legend = TextView(this).apply {
            text = "● waiting   ● running   ● done   ● failed   ● skipped\nTap a node for its detail card. The mesh follows a run as it happens."
            textSize = 12f
            setTextColor(palette.textSecondary)
            setPadding(dp(4), dp(8), dp(4), dp(8))
        }
        column.addView(legend)

        runBtn = Button(this).apply { text = "Run now"; isAllCaps = false }
        Ui.primaryButton(runBtn, palette, d, 14f)
        runBtn.setOnClickListener { startRunNow() }
        column.addView(runBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)).apply { topMargin = dp(4) })
        column.addView(TextView(this).apply {
            text = "Run now starts Local Reach Workshop in a foreground service. It shows in the notification bar, stops after 20 minutes at most, and never runs in Abliterated mode. Every send or payment still waits for your yes."
            textSize = 12f
            setTextColor(palette.textSecondary)
            setLineSpacing(dp(2).toFloat(), 1f)
            setPadding(dp(2), dp(8), dp(2), 0)
        })
        refresh()
    }

    private fun dp(v: Int): Int = (v * d).toInt()

    override fun onResume() {
        super.onResume()
        handler.removeCallbacks(poll)
        handler.post(poll)
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(poll)
    }

    private fun currentWorkflow(ws: JSONObject?): JSONObject? {
        if (incognito) return WorkflowRules.defaultLrwWorkflow().apply {
            val nodes = getJSONArray("nodes")
            for (i in 0 until nodes.length()) {
                val n = nodes.getJSONObject(i)
                n.put("status", "skipped")
                n.put("detail", "Abliterated mode")
            }
        }
        val w = ws ?: return null
        return WorkflowRules.find(w, wfId)
    }

    private fun refresh() {
        val ws = if (incognito) null else try { store.load() } catch (e: Exception) { null }
        val wf = currentWorkflow(ws) ?: return
        mesh.setWorkflow(wf)
        val name = wf.optString("name", "First money loop")
        val trig = WorkflowRules.triggerLine(wf)
        val lastAt = wf.optLong("lastRunAt", 0L)
        val last = wf.optString("lastResult").ifBlank { "no run yet" }.lineSequence().firstOrNull().orEmpty().take(90)
        val whenText = if (lastAt > 0L) java.text.SimpleDateFormat("MMM d, HH:mm", java.util.Locale.US).format(java.util.Date(lastAt)) else "never"
        val anyRunning = wf.optJSONArray("nodes")?.let { nodes ->
            (0 until nodes.length()).any { WorkflowRules.mapStatus(nodes.getJSONObject(it).optString("status")) == "running" }
        } ?: false
        statusLine.text = if (incognito) {
            "Abliterated mode: Local Reach Workshop is off. Preview only; nothing is read or written."
        } else {
            "$name · $trig · Last run: $whenText\nLast result: $last\n${if (anyRunning) "Running now — watching live." else "Idle."}"
        }
        runBtn.text = if (anyRunning) "Running now…" else "Run now"
        runBtn.isEnabled = !incognito && !anyRunning
        runBtn.alpha = if (runBtn.isEnabled) 1f else 0.55f
    }

    private fun startRunNow() {
        if (incognito) return
        if (wfId != WorkflowRules.LRW_ID) {
            Toast.makeText(this, "Run this custom workflow from the Workflows list or chat.", Toast.LENGTH_LONG).show()
            return
        }
        val ws = store.load()
        if (!LrwAlarmScheduler.hasNetwork(this)) {
            Toast.makeText(this, "No network. Local Reach Workshop needs the internet.", Toast.LENGTH_LONG).show()
            return
        }
        val sched = ws.optJSONObject("schedule")
        if (sched != null && sched.optString("lastRunDay", "") == LrwRules.dayKey(System.currentTimeMillis()) && wfId == WorkflowRules.LRW_ID) {
            // Manual Run now is allowed even after today's automatic run.
        }
        val i = Intent(this, LrwRunService::class.java)
            .putExtra("trigger", "manual")
            .putExtra("line", "Local Reach Workshop run started from the mesh.")
        if (android.os.Build.VERSION.SDK_INT >= 26) startForegroundService(i) else startService(i)
        Toast.makeText(this, "Run started. The mesh will light up as steps finish.", Toast.LENGTH_SHORT).show()
        handler.postDelayed({ refresh() }, 250L)
    }

    private fun showNodeDetail(box: MeshBox) {
        val ws = if (incognito) null else try { store.load() } catch (e: Exception) { null }
        val wf = currentWorkflow(ws) ?: return
        val nodes = wf.optJSONArray("nodes") ?: return
        var node: JSONObject? = null
        for (i in 0 until nodes.length()) {
            val n = nodes.optJSONObject(i) ?: continue
            if (n.optString("id") == box.id) { node = n; break }
        }
        val n = node ?: return
        val ms = n.optLong("lastMs", 0L)
        val duration = when {
            ms >= 1000L -> String.format(java.util.Locale.US, "%.1f s", ms / 1000.0)
            ms > 0L -> "$ms ms"
            else -> "not run yet"
        }
        val instruction = n.optString("instruction").ifBlank { "No extra instruction." }
        val result = n.optString("detail").ifBlank { WorkflowRules.shortDetail(n) }
        val stepIndex = n.optInt("stepIndex", -1)
        val message = "What it is: ${WorkflowRules.typeLabel(n.optString("type"))}\n" +
            "Status: ${WorkflowRules.mapStatus(n.optString("status"))}\n" +
            "Instruction: $instruction\n" +
            "Last result: $result\n" +
            "How long it took: $duration"
        val builder = AlertDialog.Builder(this)
            .setTitle(n.optString("label", "Step"))
            .setMessage(message)
            .setNegativeButton("Close", null)
        if (!incognito) {
            builder.setNeutralButton("Edit workflow") { _, _ ->
                startActivity(Intent(this, WorkflowBuilderActivity::class.java)
                    .putExtra("workflow_id", wfId)
                    .putExtra("mode", mode().name))
                finish()
            }
            builder.setPositiveButton("Show step in chat") { _, _ ->
                val i = Intent(this, MainActivity::class.java)
                    .putExtra("show_step_index", stepIndex)
                    .putExtra("step_label", n.optString("label"))
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                startActivity(i)
                finish()
            }
        }
        builder.show()
    }
}
