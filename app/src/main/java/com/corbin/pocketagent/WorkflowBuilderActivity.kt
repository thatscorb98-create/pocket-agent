package com.corbin.pocketagent

import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Piece 28 builder: add, remove, reorder and turn off plain workflow steps, then save. */
class WorkflowBuilderActivity : AppCompatActivity() {
    private data class NodeRow(val node: JSONObject, val label: EditText, val instruction: EditText, val enabled: Switch)

    private lateinit var store: LrwStore
    private lateinit var palette: Palette
    private var d = 1f
    private lateinit var wf: JSONObject
    private var isNew = false
    private lateinit var nameEdit: EditText
    private lateinit var timeEdit: EditText
    private lateinit var hoursEdit: EditText
    private lateinit var triggerBtn: Button
    private lateinit var stepsBox: LinearLayout
    private val rows = mutableListOf<NodeRow>()

    private fun mode(): Mode =
        if (intent.getStringExtra("mode") == Mode.ABLITERATED.name) Mode.ABLITERATED else Mode.NORMAL

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val incognito = mode() == Mode.ABLITERATED
        palette = Palettes.forMode(mode())
        d = resources.displayMetrics.density
        store = LrwStore(File(filesDir, "lrw"), incognito = { incognito })
        val id = intent.getStringExtra("workflow_id")
        isNew = intent.getBooleanExtra("new", false)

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
            text = if (isNew) "New workflow" else "Edit workflow"
            textSize = 19f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(palette.textPrimary)
            setPadding(dp(8), 0, 0, 0)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        column.addView(top)

        if (incognito) {
            column.addView(TextView(this).apply {
                text = "Abliterated mode: Workflows are off. Nothing is read or written. Switch to Normal to edit a workflow."
                textSize = 15f
                setTextColor(palette.textOnCard)
                setPadding(dp(2), dp(16), dp(2), 0)
            })
            return
        }

        val ws = store.load()
        wf = if (isNew) WorkflowRules.newWorkflow("New workflow")
        else JSONObject((WorkflowRules.find(ws, id ?: WorkflowRules.LRW_ID) ?: WorkflowRules.defaultLrwWorkflow()).toString())

        column.addView(fieldLabel("Name"))
        nameEdit = editText(wf.optString("name", "Workflow"), "Workflow name")
        column.addView(nameEdit)

        column.addView(fieldLabel("Trigger"))
        triggerBtn = Button(this).apply {
            text = WorkflowRules.triggerLine(wf)
            isAllCaps = false
        }
        Ui.quietButton(triggerBtn, palette, d, 14f)
        triggerBtn.setOnClickListener { chooseTrigger() }
        column.addView(triggerBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44)).apply { topMargin = dp(4) })
        val trig = wf.optJSONObject("trigger") ?: JSONObject().also { wf.put("trigger", it) }
        val timeRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(6), 0, 0) }
        timeRow.addView(TextView(this).apply { text = "Daily time (24h)"; textSize = 13f; setTextColor(palette.textSecondary) }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        timeEdit = editText(trig.optString("time", LrwRules.DEFAULT_TIME), "09:00").apply {
            inputType = InputType.TYPE_CLASS_DATETIME
            setSingleLine(true)
        }
        timeRow.addView(timeEdit, LinearLayout.LayoutParams(dp(110), dp(44)))
        column.addView(timeRow)
        val hourRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(4), 0, 0) }
        hourRow.addView(TextView(this).apply { text = "Every N hours"; textSize = 13f; setTextColor(palette.textSecondary) }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        hoursEdit = editText(trig.optInt("hours", 4).toString(), "4").apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            setSingleLine(true)
        }
        hourRow.addView(hoursEdit, LinearLayout.LayoutParams(dp(110), dp(44)))
        column.addView(hourRow)

        column.addView(fieldLabel("Steps"))
        column.addView(TextView(this).apply {
            text = "Each step has one short label, one instruction and an on/off switch. Use Up and Down to reorder. Links rebuild in reading order."
            textSize = 12.5f
            setTextColor(palette.textSecondary)
            setLineSpacing(dp(2).toFloat(), 1f)
            setPadding(0, 0, 0, dp(6))
        })
        stepsBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        column.addView(stepsBox)
        buildSteps()

        val add = Button(this).apply { text = "Add step"; isAllCaps = false }
        Ui.quietButton(add, palette, d, 14f)
        add.setOnClickListener { chooseStepType() }
        column.addView(add, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(46)).apply { topMargin = dp(8) })

        val save = Button(this).apply { text = "Save workflow"; isAllCaps = false }
        Ui.primaryButton(save, palette, d, 14f)
        save.setOnClickListener { saveWorkflow() }
        column.addView(save, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(50)).apply { topMargin = dp(10) })

        val cancel = Button(this).apply { text = "Cancel"; isAllCaps = false }
        Ui.quietButton(cancel, palette, d, 13f)
        cancel.setOnClickListener { finish() }
        column.addView(cancel, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44)).apply { topMargin = dp(6) })
    }

    private fun dp(v: Int): Int = (v * d).toInt()

    private fun fieldLabel(text: String) = TextView(this).apply {
        this.text = text
        textSize = 13f
        setTextColor(palette.textSecondary)
        setPadding(0, dp(10), 0, dp(2))
    }

    private fun editText(value: String, hint: String) = EditText(this).apply {
        setText(value)
        this.hint = hint
        textSize = 14.5f
        setTextColor(palette.textPrimary)
        setHintTextColor(palette.textSecondary)
        setSingleLine(false)
        maxLines = 4
        setPadding(dp(8), dp(6), dp(8), dp(6))
    }

    private fun chooseTrigger() {
        val labels = arrayOf("Daily at a time", "Every N hours", "On open", "Manual")
        val types = arrayOf(WorkflowRules.DAILY, WorkflowRules.HOURS, WorkflowRules.ON_OPEN, WorkflowRules.MANUAL)
        val trig = wf.optJSONObject("trigger") ?: JSONObject().also { wf.put("trigger", it) }
        val cur = types.indexOf(trig.optString("type", WorkflowRules.MANUAL)).coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle("Trigger")
            .setSingleChoiceItems(labels, cur) { dialog, which ->
                trig.put("type", types[which])
                triggerBtn.text = WorkflowRules.triggerLine(wf)
                dialog.dismiss()
            }
            .show()
    }

    private fun chooseStepType() {
        val labels = WorkflowRules.NODE_TYPES.map { it.second }.toTypedArray()
        val keys = WorkflowRules.NODE_TYPES.map { it.first }
        AlertDialog.Builder(this)
            .setTitle("Add a step")
            .setItems(labels) { _, which ->
                collect()
                WorkflowRules.addNode(wf, keys[which], labels[which])
                buildSteps()
            }
            .show()
    }

    private fun collect() {
        wf.put("name", nameEdit.text.toString().trim().ifBlank { "Workflow" })
        val trig = wf.optJSONObject("trigger") ?: JSONObject().also { wf.put("trigger", it) }
        trig.put("time", timeEdit.text.toString().trim().ifBlank { LrwRules.DEFAULT_TIME })
        trig.put("hours", hoursEdit.text.toString().trim().toIntOrNull()?.coerceIn(1, 24) ?: 4)
        for (r in rows) {
            r.node.put("label", r.label.text.toString().trim().ifBlank { WorkflowRules.typeLabel(r.node.optString("type")) }.take(48))
            r.node.put("instruction", r.instruction.text.toString().trim().take(500))
            r.node.put("enabled", r.enabled.isChecked)
        }
    }

    private fun buildSteps() {
        collectOnlyRows()
        stepsBox.removeAllViews()
        rows.clear()
        val nodes = wf.optJSONArray("nodes") ?: JSONArray()
        for (i in 0 until nodes.length()) {
            val n = nodes.optJSONObject(i) ?: continue
            val box = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(10), dp(8), dp(10), dp(8))
                background = Ui.cardBackground(d, palette.cardTop, palette.cardBottom, palette.cardStroke, 12f)
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) }
            }
            val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            head.addView(TextView(this).apply {
                text = "${i + 1}. ${WorkflowRules.typeLabel(n.optString("type"))}"
                textSize = 12.5f
                setTextColor(palette.warningText)
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            val sw = Switch(this).apply {
                isChecked = n.optBoolean("enabled", true)
                contentDescription = "Step on or off"
                text = if (isChecked) "On" else "Off"
                textSize = 11f
                setTextColor(palette.textSecondary)
                setOnCheckedChangeListener { b, on -> b.text = if (on) "On" else "Off" }
            }
            head.addView(sw)
            box.addView(head)
            val label = editText(n.optString("label"), "Short label").apply { setSingleLine(true) }
            box.addView(label, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            val instruction = editText(n.optString("instruction"), "Instruction for this step")
            box.addView(instruction, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            val controls = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(2), 0, 0) }
            val up = Button(this).apply { text = "Up"; isAllCaps = false }
            Ui.quietButton(up, palette, d, 11f)
            up.setOnClickListener {
                collect()
                val idx = rows.indexOfFirst { it.node === n }
                if (WorkflowRules.moveNode(wf, idx, -1)) buildSteps()
            }
            controls.addView(up, LinearLayout.LayoutParams(0, dp(36), 1f))
            val down = Button(this).apply { text = "Down"; isAllCaps = false }
            Ui.quietButton(down, palette, d, 11f)
            down.setOnClickListener {
                collect()
                val idx = rows.indexOfFirst { it.node === n }
                if (WorkflowRules.moveNode(wf, idx, 1)) buildSteps()
            }
            controls.addView(down, LinearLayout.LayoutParams(0, dp(36), 1f).apply { marginStart = dp(4) })
            val rem = Button(this).apply { text = "Remove"; isAllCaps = false }
            Ui.quietButton(rem, palette, d, 11f)
            rem.setOnClickListener {
                collect()
                val idx = rows.indexOfFirst { it.node === n }
                WorkflowRules.removeNode(wf, idx)
                buildSteps()
            }
            controls.addView(rem, LinearLayout.LayoutParams(0, dp(36), 1f).apply { marginStart = dp(4) })
            box.addView(controls)
            val row = NodeRow(n, label, instruction, sw)
            rows.add(row)
            stepsBox.addView(box)
        }
    }

    /** Before rebuilding, save the row edits that still belong to nodes in the workflow. */
    private fun collectOnlyRows() {
        if (::nameEdit.isInitialized) {
            for (r in rows) {
                r.node.put("label", r.label.text.toString().trim().ifBlank { WorkflowRules.typeLabel(r.node.optString("type")) }.take(48))
                r.node.put("instruction", r.instruction.text.toString().trim().take(500))
                r.node.put("enabled", r.enabled.isChecked)
            }
        }
    }

    private fun saveWorkflow() {
        collect()
        val name = wf.optString("name").ifBlank { "Workflow" }
        wf.put("name", name.take(80))
        val trig = wf.optJSONObject("trigger") ?: JSONObject()
        if (trig.optString("type") == WorkflowRules.DAILY && LrwRules.timeMinutes(trig.optString("time", "")) == null) {
            Toast.makeText(this, "Use a 24-hour time like 09:00 or 17:30.", Toast.LENGTH_SHORT).show()
            return
        }
        WorkflowRules.relink(wf)
        val ws = store.load()
        WorkflowRules.saveWorkflow(ws, wf)
        if (wf.optString("id") == WorkflowRules.LRW_ID) {
            val sched = ws.optJSONObject("schedule") ?: JSONObject().also { ws.put("schedule", it) }
            sched.put("time", trig.optString("time", LrwRules.DEFAULT_TIME))
            sched.put("enabled", wf.optBoolean("enabled", true))
        }
        store.save(ws)
        if (wf.optString("id") == WorkflowRules.LRW_ID) LrwAlarmScheduler.schedule(this, ws)
        Toast.makeText(this, "Saved \"$name\" (${wf.optJSONArray("nodes")?.length() ?: 0} steps).", Toast.LENGTH_SHORT).show()
        finish()
    }
}
