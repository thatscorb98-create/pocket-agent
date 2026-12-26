package com.corbin.pocketagent

import android.content.Intent
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Local Reach Workshop workspace screen: memory, plain money view, schedule, Run now and drafts. */
class LrwActivity : AppCompatActivity() {
    private lateinit var store: LrwStore
    private lateinit var files: FileStore
    private val incognito: () -> Boolean = { mode() == Mode.ABLITERATED }
    private fun mode(): Mode =
        if (intent.getStringExtra("mode") == Mode.ABLITERATED.name) Mode.ABLITERATED else Mode.NORMAL
    private lateinit var palette: Palette
    private var d = 1f
    private lateinit var list: LinearLayout
    private lateinit var moneyText: TextView
    private lateinit var keyText: TextView
    private lateinit var scheduleEdit: EditText
    private lateinit var scheduleLine: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        palette = Palettes.forMode(mode())
        d = resources.displayMetrics.density
        val docsDir = getExternalFilesDir(android.os.Environment.DIRECTORY_DOCUMENTS) ?: File(filesDir, "documents")
        files = FileStore(docsDir, File(cacheDir, "incognito_files")) { incognito() }
        store = LrwStore(File(filesDir, "lrw"), incognito = { incognito() })
        OwnEmailRuntime.init(this)
        if (!incognito() && OwnEmailRuntime.service().stored() == null) {
            lifecycleScope.launch {
                withContext(Dispatchers.IO) { OwnEmailRuntime.service().ensureInbox() }
            }
        }

        val root = ScrollView(this).apply {
            isFillViewport = true
            clipToPadding = false
        }
        Ui.applyEdgeToEdge(this, root, root)
        Ui.styleScreen(root, palette)
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(28))
        }
        root.addView(column, android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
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
            text = "Local Reach Workshop"
            textSize = 19f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(palette.textPrimary)
            setPadding(dp(8), 0, 0, 0)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        column.addView(top)

        column.addView(TextView(this).apply {
            text = "The business Rook runs for Corbin: a Cleveland web and marketing shop that builds premium demo sites for local businesses and sells them. This workspace has its own memory, separate from chat memory."
            textSize = 13f
            setTextColor(palette.textSecondary)
            setLineSpacing(dp(3).toFloat(), 1f)
            setPadding(dp(2), dp(2), dp(2), dp(6))
        })
        if (mode() == Mode.NORMAL) {
            val dashBtn = Button(this).apply { text = "Dashboard"; isAllCaps = false }
            Ui.primaryButton(dashBtn, palette, d, 13f)
            dashBtn.setOnClickListener {
                startActivity(Intent(this, DashboardActivity::class.java).putExtra("mode", Mode.NORMAL.name))
            }
            column.addView(dashBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44)).apply { topMargin = dp(2); bottomMargin = dp(6) })
            val shortcuts = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, 0, 0, dp(6)) }
            val workflowsBtn = Button(this).apply { text = "Workflows"; isAllCaps = false }
            Ui.primaryButton(workflowsBtn, palette, d, 13f)
            workflowsBtn.setOnClickListener {
                startActivity(Intent(this, WorkflowsActivity::class.java).putExtra("mode", Mode.NORMAL.name))
            }
            shortcuts.addView(workflowsBtn, LinearLayout.LayoutParams(0, dp(44), 1f))
            val meshBtn = Button(this).apply { text = "Workflow mesh"; isAllCaps = false }
            Ui.quietButton(meshBtn, palette, d, 13f)
            meshBtn.setOnClickListener {
                startActivity(Intent(this, WorkflowMeshActivity::class.java).putExtra("mode", Mode.NORMAL.name).putExtra("workflow_id", WorkflowRules.LRW_ID))
            }
            shortcuts.addView(meshBtn, LinearLayout.LayoutParams(0, dp(44), 1f).apply { marginStart = dp(6) })
            column.addView(shortcuts)
        }

        if (mode() == Mode.ABLITERATED) {
            column.addView(card(TextView(this).apply {
                text = "Abliterated mode: Local Reach Workshop is off. Nothing is read or written. Switch to Normal to open the workshop."
                textSize = 15f
                setTextColor(palette.textOnCard)
                setLineSpacing(dp(3).toFloat(), 1f)
            }))
            return
        }

        // Plain money view: real numbers only, zeros when nothing has happened.
        moneyText = TextView(this).apply {
            textSize = 16f
            setTextColor(palette.textOnCard)
            setLineSpacing(dp(3).toFloat(), 1f)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
        column.addView(card(moneyText, title = "Money so far"))

        // Schedule + Run now.
        val control = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = Ui.cardBackground(d, palette.cardTop, palette.cardBottom, palette.cardStroke, 16f)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) }
        }
        control.addView(TextView(this).apply {
            text = "Daily start time"
            textSize = 13f
            setTextColor(palette.textSecondary)
            letterSpacing = 0.04f
        })
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6), 0, 0)
        }
        scheduleEdit = EditText(this).apply {
            hint = "09:00"
            inputType = InputType.TYPE_CLASS_DATETIME
            textSize = 16f
            setTextColor(palette.textPrimary)
            setHintTextColor(palette.textSecondary)
            setSingleLine(true)
        }
        row.addView(scheduleEdit, LinearLayout.LayoutParams(0, dp(48), 1f))
        val saveBtn = Button(this).apply { text = "Save time"; isAllCaps = false }
        Ui.primaryButton(saveBtn, palette, d, 14f)
        saveBtn.setOnClickListener {
            val t = scheduleEdit.text.toString().trim()
            if (LrwRules.timeMinutes(t) == null) {
                Toast.makeText(this, "Use a 24-hour time like 09:00 or 17:30.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val ws = store.load()
            val sched = ws.optJSONObject("schedule") ?: JSONObject().also { ws.put("schedule", it) }
            sched.put("time", t)
            sched.put("enabled", true)
            store.save(ws)
            LrwAlarmScheduler.schedule(this, ws)
            Toast.makeText(this, "Daily Local Reach Workshop run set to $t. The alarm is armed even when Rook is closed.", Toast.LENGTH_SHORT).show()
            refresh()
        }
        row.addView(saveBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(44)).apply { marginStart = dp(8) })
        control.addView(row)
        scheduleLine = TextView(this).apply {
            textSize = 13f
            setTextColor(palette.textSecondary)
            setLineSpacing(dp(2).toFloat(), 1f)
            setPadding(0, dp(6), 0, dp(8))
        }
        control.addView(scheduleLine)
        val runBtn = Button(this).apply { text = "Run now"; isAllCaps = false }
        Ui.primaryButton(runBtn, palette, d, 14f)
        runBtn.setOnClickListener {
            val t = scheduleEdit.text.toString().trim()
            if (LrwRules.timeMinutes(t) != null) {
                val ws = store.load()
                val sched = ws.optJSONObject("schedule") ?: JSONObject().also { ws.put("schedule", it) }
                if (sched.optString("time", LrwRules.DEFAULT_TIME) != t) {
                    sched.put("time", t)
                    store.save(ws)
                }
            }
            val i = Intent(this, MainActivity::class.java)
                .putExtra("lrw_run_now", true)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            startActivity(i)
            finish()
        }
        control.addView(runBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)))
        control.addView(TextView(this).apply {
            text = "Rook arms a system alarm and a foreground service, so this daily run starts even when Rook is closed. It runs at most once a day, stops after 20 minutes at most, skips if there is no network, and never runs in Abliterated mode. The schedule comes back after a reboot. Every send or charge still waits for your yes on the approval card."
            textSize = 12.5f
            setTextColor(palette.textSecondary)
            setLineSpacing(dp(2).toFloat(), 1f)
            setPadding(0, dp(8), 0, 0)
        })
        column.addView(control)

        keyText = TextView(this).apply {
            textSize = 12.5f
            setTextColor(palette.textSecondary)
            setLineSpacing(dp(2).toFloat(), 1f)
            setPadding(dp(2), dp(10), dp(2), dp(4))
            text = "Keys: " + BuiltInKeys.lrwStatusLine()
        }
        column.addView(keyText)

        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        column.addView(list, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    override fun onResume() {
        super.onResume()
        if (mode() == Mode.NORMAL) {
            try {
                val ws = store.load()
                LrwAlarmScheduler.schedule(this, ws)
            } catch (e: Exception) { }
            refresh()
        }
    }

    private fun dp(v: Int): Int = (v * d).toInt()

    private fun card(child: View, title: String? = null): LinearLayout {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = Ui.cardBackground(d, palette.cardTop, palette.cardBottom, palette.cardStroke, 16f)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) }
        }
        if (title != null) {
            box.addView(TextView(this).apply {
                text = title
                textSize = 13f
                setTextColor(palette.textSecondary)
                letterSpacing = 0.04f
                setPadding(0, 0, 0, dp(4))
            })
        }
        box.addView(child)
        return box
    }

    private fun section(title: String, text: String): LinearLayout {
        val tv = TextView(this).apply {
            this.text = text
            textSize = 14.5f
            setTextColor(palette.textOnCard)
            setLineSpacing(dp(3).toFloat(), 1f)
        }
        return card(tv, title)
    }

    private fun sectionList(title: String, rows: List<View>): LinearLayout {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = Ui.cardBackground(d, palette.cardTop, palette.cardBottom, palette.cardStroke, 16f)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) }
        }
        box.addView(TextView(this).apply {
            text = title
            textSize = 13f
            setTextColor(palette.textSecondary)
            letterSpacing = 0.04f
            setPadding(0, 0, 0, dp(6))
        })
        for (r in rows) box.addView(r)
        return box
    }

    private fun refresh() {
        val ws = store.load()
        moneyText.text = "${LrwRules.moneyLine(ws)}\nTotal earned ${LrwRules.dollars(ws.optJSONObject("money")?.optLong("earnedCents", 0L) ?: 0L)} · Pending ${LrwRules.dollars(ws.optJSONObject("money")?.optLong("pendingCents", 0L) ?: 0L)}"
        val sched = ws.optJSONObject("schedule") ?: JSONObject()
        if (scheduleEdit.text.isNullOrBlank()) scheduleEdit.setText(sched.optString("time", LrwRules.DEFAULT_TIME))
        val lastAt = sched.optLong("lastRunAt", 0L)
        val lastDay = sched.optString("lastRunDay", "")
        val lastText = if (lastAt > 0L) java.text.SimpleDateFormat("MMM d, HH:mm", java.util.Locale.US).format(java.util.Date(lastAt)) else "never"
        val alarmAt = LrwAlarmScheduler.scheduledAt(this)
        val alarmText = if (alarmAt > 0L) java.text.SimpleDateFormat("MMM d, HH:mm", java.util.Locale.US).format(java.util.Date(alarmAt)) else "not armed"
        val autoAt = sched.optLong("lastAutoRunAt", 0L)
        val autoText = if (autoAt > 0L) java.text.SimpleDateFormat("MMM d, HH:mm", java.util.Locale.US).format(java.util.Date(autoAt)) else "never"
        scheduleLine.text = "Daily run at ${sched.optString("time", LrwRules.DEFAULT_TIME)} · Last run: $lastText" + (if (lastDay.isNotBlank()) " ($lastDay)" else "") + "\nNext system alarm: $alarmText · Last automatic run: $autoText"
        keyText.text = "Keys: " + BuiltInKeys.lrwStatusLine()

        list.removeAllViews()
        val brief = ws.optJSONObject("brief") ?: JSONObject()
        val prices = brief.optJSONArray("prices") ?: JSONArray()
        val priceText = StringBuilder()
        for (i in 0 until prices.length()) {
            val p = prices.optJSONObject(i) ?: continue
            priceText.append("- ${p.optString("service")}: ${p.optString("price")} — ${p.optString("note")}\n")
        }
        list.addView(section("What it sells", "${brief.optString("sells", LrwRules.SELLS)}\nArea: ${brief.optString("area", LrwRules.AREA)}\n$priceText".trim()))

        // Leads
        val leads = ws.optJSONArray("leads") ?: JSONArray()
        if (leads.length() == 0) {
            list.addView(section("Leads found", "No real leads yet. Zeros stay until Rook finds real businesses."))
        } else {
            val rows = mutableListOf<View>()
            for (i in 0 until leads.length()) {
                val l = leads.optJSONObject(i) ?: continue
                val tv = TextView(this).apply {
                    text = "${i + 1}. ${l.optString("name")}\n${l.optString("address").ifBlank { "Address not listed" }}\nGap: ${l.optString("gap")}\n${l.optString("url")}${if (l.optString("phone").isNotBlank()) "\nPhone: " + l.optString("phone") else ""}"
                    textSize = 14f
                    setTextColor(palette.textOnCard)
                    setLineSpacing(dp(2).toFloat(), 1f)
                    setPadding(0, dp(4), 0, dp(8))
                }
                rows.add(tv)
            }
            list.addView(sectionList("Leads found (${leads.length()})", rows))
        }

        // Demos
        val demos = ws.optJSONArray("demos") ?: JSONArray()
        if (demos.length() == 0) {
            list.addView(section("Demos built", "No demo pages yet."))
        } else {
            val rows = mutableListOf<View>()
            for (i in 0 until demos.length()) {
                val dm = demos.optJSONObject(i) ?: continue
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, dp(4), 0, dp(8))
                }
                row.addView(TextView(this).apply {
                    text = "${dm.optString("title")}\nFile: ${dm.optString("file")}"
                    textSize = 14f
                    setTextColor(palette.textOnCard)
                    setLineSpacing(dp(2).toFloat(), 1f)
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                val open = Button(this).apply { text = "Open"; isAllCaps = false }
                Ui.primaryButton(open, palette, d, 12f)
                open.setOnClickListener {
                    val f = File(files.activeDir(), File(dm.optString("file")).name)
                    if (!f.isFile) {
                        Toast.makeText(this, "Demo file not found.", Toast.LENGTH_SHORT).show()
                    } else {
                        val html = f.readText()
                        val intent = Intent(this, LrwDemoActivity::class.java)
                            .putExtra("html", html)
                            .putExtra("file", f.name)
                        startActivity(intent)
                    }
                }
                row.addView(open, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(40)).apply { marginStart = dp(8) })
                rows.add(row)
            }
            list.addView(sectionList("Demos built (${demos.length()})", rows))
        }

        // Drafts
        val drafts = ws.optJSONArray("drafts") ?: JSONArray()
        if (drafts.length() == 0) {
            list.addView(section("Drafts written", "No drafts yet."))
        } else {
            val rows = mutableListOf<View>()
            for (i in 0 until drafts.length()) {
                val dr = drafts.optJSONObject(i) ?: continue
                val box = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(0, dp(6), 0, dp(10))
                }
                val route = dr.optString("contactRoute")
                val routeLine = if (route.isNotBlank()) "Contact route: ${dr.optString("contactType", "contact")} — $route" else "Contact route: none found yet"
                val fromLine = dr.optString("from").ifBlank { OwnEmailRuntime.address() }.ifBlank { "(no address yet)" }
                box.addView(TextView(this).apply {
                    text = "From: $fromLine\nTo: ${dr.optString("to").ifBlank { "no email yet" }}\n$routeLine\nSubject: ${dr.optString("subject")}\nStatus: ${dr.optString("status", "pending")}\n\n${dr.optString("text")}"
                    textSize = 14f
                    setTextColor(palette.textOnCard)
                    setLineSpacing(dp(2).toFloat(), 1f)
                })
                val status = dr.optString("status", "pending")
                if (status != "sent") {
                    val approve = Button(this).apply { text = "Approve & send"; isAllCaps = false }
                    Ui.primaryButton(approve, palette, d, 12f)
                    approve.setOnClickListener { confirmSend(dr, i) }
                    box.addView(approve, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44)).apply { topMargin = dp(8) })
                }
                rows.add(box)
            }
            list.addView(sectionList("Drafts written (${drafts.length()})", rows))
        }

        // Memory worked / failed
        val mem = ws.optJSONObject("memory") ?: JSONObject()
        fun arrText(a: JSONArray): String {
            val out = mutableListOf<String>()
            for (i in 0 until a.length()) out.add("- ${a.optString(i)}")
            return if (out.isEmpty()) "- (nothing yet)" else out.joinToString("\n")
        }
        list.addView(section("What worked", arrText(mem.optJSONArray("worked") ?: JSONArray())))
        list.addView(section("What failed", arrText(mem.optJSONArray("failed") ?: JSONArray())))

        // Runs
        val runs = ws.optJSONArray("runs") ?: JSONArray()
        val runsText = if (runs.length() == 0) "No runs yet." else {
            val sb = StringBuilder()
            for (i in runs.length() - 1 downTo 0) {
                val r = runs.optJSONObject(i) ?: continue
                if (sb.isNotEmpty()) sb.append("\n\n")
                sb.append("Run (${r.optString("trigger")}): leads ${r.optInt("leads")}, demos ${r.optInt("demos")}, drafts ${r.optInt("drafts")}\n")
                sb.append(r.optString("summary").take(700))
            }
            sb.toString()
        }
        list.addView(section("Run history", runsText))

        // Workflow nodes and links (data model only; piece 28 draws the canvas).
        val wf = ws.optJSONObject("workflow") ?: JSONObject()
        val nodes = wf.optJSONArray("nodes") ?: JSONArray()
        val links = wf.optJSONArray("links") ?: JSONArray()
        val wfText = StringBuilder()
        for (i in 0 until nodes.length()) {
            val n = nodes.optJSONObject(i) ?: continue
            wfText.append("${i + 1}. ${n.optString("label")} [${n.optString("status")}]")
            if (n.optString("detail").isNotBlank()) wfText.append(" — ${n.optString("detail")}")
            wfText.append("\n")
        }
        if (links.length() > 0) {
            wfText.append("\nLinks: ")
            val parts = mutableListOf<String>()
            for (i in 0 until links.length()) {
                val l = links.optJSONObject(i) ?: continue
                parts.add("${l.optString("from")} → ${l.optString("to")}")
            }
            wfText.append(parts.joinToString(", "))
        }
        list.addView(section("Workflow: ${wf.optString("name", "First money loop")} (${nodes.length()} nodes, ${links.length()} links)", wfText.toString().trim()))
    }

    /** Existing approval-style card: full recipient, subject and text, then Approve & send or Deny. */
    private fun confirmSend(dr: JSONObject, index: Int) {
        val to = dr.optString("to").trim()
        val route = dr.optString("contactRoute").trim()
        val routeType = dr.optString("contactType", "contact").trim()
        if (to.isBlank()) {
            val routeText = if (route.isBlank()) "No real email, phone or contact form was found in the results. Rook will not guess one." else "Real contact route found: $routeType — $route"
            val msg = "To: no email yet\n$routeText\nSubject: ${dr.optString("subject")}\n\n${dr.optString("text")}\n\nNothing has been sent or called. Corbin can use the real route himself or approve it later."
            val b = AlertDialog.Builder(this)
                .setMessage("Draft waits for your yes (no email yet)\n\n$msg")
                .setPositiveButton("Close", null)
            if (route.startsWith("http://") || route.startsWith("https://")) {
                b.setNeutralButton("Open contact form") { _, _ ->
                    try {
                        startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(route)))
                    } catch (e: Exception) {
                        Toast.makeText(this, "Could not open the contact form URL.", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            val d = b.show()
            styleDialogText(d)
            return
        }
        val subject = dr.optString("subject")
        val text = dr.optString("text")
        val from = dr.optString("from").ifBlank { OwnEmailRuntime.address() }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Approve email?")
            .setMessage(OwnEmailRules.approvalDetail(from, to, subject, text))
            .setNegativeButton("Deny") { _, _ ->
                Toast.makeText(this, "Denied. Nothing was sent.", Toast.LENGTH_SHORT).show()
            }
            .setPositiveButton("Approve & send") { _, _ ->
                lifecycleScope.launch {
                    val res = withContext(Dispatchers.IO) {
                        try {
                            val box = LrwToolbox(
                                store = store,
                                files = files,
                                incognito = { false },
                                approve = { true },
                                ownEmail = OwnEmailRuntime.service()
                            )
                            box.run(ToolCall("mail_send", JSONObject().put("to", to).put("subject", subject).put("text", text)))
                        } catch (e: Exception) {
                            ToolResult("Error: ${BuiltInKeys.mask(e.message ?: "send failed")}", false)
                        }
                    }
                    val r = res ?: ToolResult("Error: send failed", false)
                    Toast.makeText(this@LrwActivity, BuiltInKeys.mask(r.text), Toast.LENGTH_LONG).show()
                    if (r.ok) {
                        val ws = store.load()
                        val drafts = ws.optJSONArray("drafts") ?: JSONArray()
                        val row = drafts.optJSONObject(index)
                        if (row != null) {
                            row.put("status", "sent")
                            if (row.optString("from").isBlank() && from.isNotBlank()) row.put("from", from)
                        }
                        LrwRules.setNode(ws, LrwRules.NODE_APPROVAL, "done", "Corbin approved the send")
                        LrwRules.setNode(ws, LrwRules.NODE_PAYMENT, "pending", "Waiting for a real Stripe payment")
                        store.save(ws)
                        refresh()
                    }
                }
            }
            .show()
        styleDialogText(dialog)
    }

    /** Keeps approval title, message and buttons readable on the default light dialog background. */
    private fun styleDialogText(dialog: androidx.appcompat.app.AlertDialog) {
        val ink = 0xFF111827.toInt()
        fun walk(v: android.view.View) {
            if (v is android.widget.TextView) v.setTextColor(ink)
            if (v is android.view.ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        dialog.window?.decorView?.let { walk(it) }
    }

}
