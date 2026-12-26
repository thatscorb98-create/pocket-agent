package com.corbin.pocketagent

import android.content.Intent
import android.graphics.Typeface
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.json.JSONObject

/** Routine screen: list, add/edit form, pause/resume, delete, run now, run history and suggestions. */
class RoutineActivity : RookScreen("Routines") {
    private lateinit var db: MemoryDb
    private lateinit var scheduler: RoutineScheduler
    private val scope = CoroutineScope(Dispatchers.Main)

    private var editing: Routine? = null
    private var nameField: EditText? = null
    private var whatField: EditText? = null
    private var triggerSpinner: Spinner? = null
    private var everyField: EditText? = null
    private var timeField: EditText? = null
    private var filterField: EditText? = null
    private var urlField: EditText? = null
    private var needleField: EditText? = null
    private var botSpinner: Spinner? = null
    private var botIds: List<Long> = listOf(BotRules.ROOK_ID)
    private var formMessage: String = ""

    override fun onCreateScreen() {
        db = MemoryDb(this)
        scheduler = RoutineScheduler(
            store = db,
            work = RoutineWorkManagerOps,
            abliterated = { mode == Mode.ABLITERATED },
            gmailReady = {
                val st = GoogleAuth.status(this)
                st.connected && st.hasGmail
            }
        )
        if (mode == Mode.ABLITERATED) {
            column.addView(label("Routines are off in Abliterated mode.", 16f, palette.textPrimary, true))
            column.addView(label("No routine runs and nothing is saved. Routines that come due wait and run when you switch back to Normal.", 14f, palette.textSecondary))
            return
        }
        val prefill = intent.getStringExtra("prefill")
        if (!prefill.isNullOrBlank()) openFormFromPayload(prefill) else rebuildList()
    }

    override fun onResume() {
        super.onResume()
        if (created && mode == Mode.NORMAL && editing == null && triggerSpinner == null) rebuildList()
    }

    override fun renderNow() {
        if (mode == Mode.ABLITERATED) {
            column.removeAllViews()
            column.addView(label("Routines are off in Abliterated mode.", 16f, palette.textPrimary, true))
            column.addView(label("No routine runs and nothing is saved. Routines that come due wait and run when you switch back to Normal.", 14f, palette.textSecondary))
        } else rebuildList()
    }

    private fun rebuildList() {
        column.removeAllViews()
        val routines = db.routines()
        val active = routines.count { it.enabled }
        column.addView(label("Routines", 20f, palette.textPrimary, true))
        val sub = if (routines.isEmpty()) "Rook can work while you are away. Add a routine with the button below."
        else "${routines.size} routine(s), $active on."
        column.addView(label(sub, 13f, palette.textSecondary))
        val warn = RoutineRules.lateWarning(active)
        if (warn.isNotBlank()) {
            column.addView(label(warn, 14f, palette.errorText, true).apply {
                setPadding(0, dp(6), 0, 0)
            })
        }
        val add = Button(this).apply {
            text = "New routine"
            stateListAnimator = null
            Ui.primaryButton(this, palette, d, 14f)
            setOnClickListener { openForm(null) }
        }
        column.addView(add, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(46)).apply { setMargins(0, dp(10), 0, dp(8)) })

        // Suggestions: stored and shown as "suggested". Rook never adds or changes a routine itself.
        val pending = db.suggestions().filter { it.status == "pending" }
        if (pending.isNotEmpty()) {
            column.addView(label("Suggested", 16f, palette.textPrimary, true).apply { setPadding(0, dp(8), 0, dp(4)) })
            for (s in pending) {
                val card = card()
                card.addView(label(s.text, 14f, palette.textOnCard))
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, dp(8), 0, 0)
                }
                val addB = Button(this).apply {
                    text = "Add"
                    stateListAnimator = null
                    Ui.primaryButton(this, palette, d, 12f)
                    setOnClickListener {
                        db.setSuggestionStatus(s.id, "added")
                        openFormFromPayload(s.payload)
                    }
                }
                val dis = Button(this).apply {
                    text = "Dismiss"
                    stateListAnimator = null
                    Ui.quietButton(this, palette, d, 12f)
                    setOnClickListener {
                        db.setSuggestionStatus(s.id, "dismissed")
                        rebuildList()
                    }
                }
                row.addView(addB, LinearLayout.LayoutParams(dp(86), dp(38)))
                row.addView(dis, LinearLayout.LayoutParams(dp(100), dp(38)).apply { setMargins(dp(8), 0, 0, 0) })
                card.addView(row)
                column.addView(card, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(0, dp(4), 0, dp(4)) })
            }
        }

        if (routines.isEmpty()) {
            column.addView(label("No routines yet.", 14f, palette.textSecondary).apply { setPadding(0, dp(12), 0, 0) })
        }
        for (r in routines) {
            column.addView(routineCard(r), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(0, dp(6), 0, dp(6)) })
        }

        // Timers: one-shot reminders and repeating alarms.
        val timers = db.timers()
        column.addView(label("Timers", 16f, palette.textPrimary, true).apply { setPadding(0, dp(16), 0, dp(4)) })
        if (timers.isEmpty()) {
            column.addView(label("No timers yet. Ask Rook to remind you at a time.", 13f, palette.textSecondary))
        }
        val timerSched = TimerScheduler(
            store = db, ops = TimerAlarmOps,
            abliterated = { mode == Mode.ABLITERATED },
            notifyNow = { t -> Notifier.postTimer(this, t.id, t.text, t.kind != "once") }
        )
        for (t in timers) {
            val tCard = card()
            tCard.addView(label(t.text, 15f, palette.textOnCard, true))
            val state = when {
                !t.enabled -> "Paused"
                t.kind == "once" -> "Fires " + TimerRules.formatTime(t.fireAt)
                else -> TimerRules.describe(t) + "\nNext: " + TimerRules.formatTime(t.nextFireAt)
            }
            tCard.addView(label(state, 12f, palette.textSecondary))
            val tRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(8), 0, 0) }
            val toggle = Button(this).apply {
                text = if (t.enabled) "Pause" else "Resume"
                stateListAnimator = null
                Ui.quietButton(this, palette, d, 11f)
                setOnClickListener {
                    val msg = if (t.enabled) timerSched.pause(t) else timerSched.resume(t)
                    Toast.makeText(this@RoutineActivity, msg, Toast.LENGTH_SHORT).show()
                    rebuildList()
                }
            }
            val test = Button(this).apply {
                text = "Test now"
                stateListAnimator = null
                Ui.quietButton(this, palette, d, 11f)
                setOnClickListener {
                    val msg = timerSched.testNow(t)
                    Toast.makeText(this@RoutineActivity, msg, Toast.LENGTH_SHORT).show()
                }
            }
            val del = Button(this).apply {
                text = "Delete"
                stateListAnimator = null
                Ui.quietButton(this, palette, d, 11f)
                setOnClickListener {
                    timerSched.delete(t)
                    rebuildList()
                }
            }
            tRow.addView(toggle, LinearLayout.LayoutParams(dp(82), dp(36)))
            tRow.addView(test, LinearLayout.LayoutParams(dp(92), dp(36)).apply { setMargins(dp(6), 0, 0, 0) })
            tRow.addView(del, LinearLayout.LayoutParams(dp(82), dp(36)).apply { setMargins(dp(6), 0, 0, 0) })
            tCard.addView(tRow)
            column.addView(tCard, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(0, dp(5), 0, dp(5)) })
        }

        // Run history: last 20 runs, with time, one-line result, late marker and a link to the chat.
        val runs = db.routineRuns(RoutineRules.RUN_HISTORY)
        column.addView(label("Run history (last 20)", 16f, palette.textPrimary, true).apply { setPadding(0, dp(16), 0, dp(4)) })
        if (runs.isEmpty()) {
            column.addView(label("No runs yet.", 13f, palette.textSecondary))
        }
        for (run in runs) {
            val card = card()
            val head = RoutineRules.formatRunTime(run.ranAt) + (if (run.late) "  \u2022 LATE" else "")
            card.addView(label(head, 12f, if (run.late) palette.errorText else palette.textSecondary, true))
            card.addView(label("${run.routineName}: ${run.result}", 13f, palette.textOnCard))
            val open = Button(this).apply {
                text = "Open chat"
                stateListAnimator = null
                Ui.quietButton(this, palette, d, 11f)
                setOnClickListener { openChat(run.botId) }
            }
            card.addView(open, LinearLayout.LayoutParams(dp(110), dp(34)).apply { setMargins(0, dp(4), 0, 0) })
            column.addView(card, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(0, dp(3), 0, dp(3)) })
        }
    }

    private fun routineCard(r: Routine): LinearLayout {
        val card = card()
        val title = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        title.addView(label(r.name, 16f, palette.textPrimary, true), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        title.addView(label(if (r.enabled) "ON" else "PAUSED", 11f, if (r.enabled) palette.accentTop else palette.textSecondary, true))
        card.addView(title)
        card.addView(label(RoutineRules.whenText(r) + " \u2022 " + db.botName(r.botId), 12f, palette.textSecondary))
        card.addView(label(r.what, 13f, palette.textOnCard).apply { setPadding(0, dp(4), 0, 0) })
        if (r.trigger != "GMAIL" && r.trigger != "WATCH") {
            card.addView(label("Next: ${RoutineRules.formatTime(r.nextRunAt)}", 12f, palette.textSecondary).apply { setPadding(0, dp(4), 0, 0) })
        }
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(8), 0, 0) }
        val toggle = Button(this).apply {
            text = if (r.enabled) "Pause" else "Resume"
            stateListAnimator = null
            Ui.quietButton(this, palette, d, 11f)
            setOnClickListener {
                val msg = if (r.enabled) scheduler.pause(r) else scheduler.resume(r)
                Toast.makeText(this@RoutineActivity, msg, Toast.LENGTH_SHORT).show()
                rebuildList()
            }
        }
        val run = Button(this).apply {
            text = "Run now"
            stateListAnimator = null
            Ui.quietButton(this, palette, d, 11f)
            setOnClickListener {
                Toast.makeText(this@RoutineActivity, scheduler.runNow(r), Toast.LENGTH_SHORT).show()
            }
        }
        val edit = Button(this).apply {
            text = "Edit"
            stateListAnimator = null
            Ui.quietButton(this, palette, d, 11f)
            setOnClickListener { openForm(r) }
        }
        val del = Button(this).apply {
            text = "Delete"
            stateListAnimator = null
            Ui.quietButton(this, palette, d, 11f)
            setOnClickListener {
                Toast.makeText(this@RoutineActivity, scheduler.delete(r), Toast.LENGTH_SHORT).show()
                rebuildList()
            }
        }
        for (b in listOf(toggle, run, edit, del)) row.addView(b, LinearLayout.LayoutParams(0, dp(36), 1f))
        card.addView(row)
        return card
    }

    private fun openFormFromPayload(payload: String) {
        val r = try {
            val o = JSONObject(payload)
            val name = o.optString("name", "")
            val dup = db.routines().any { it.name.equals(name.trim(), ignoreCase = true) }
            if (dup) null else Routine(
                id = 0, name = name, what = o.optString("what", ""), trigger = o.optString("trigger", "DAILY"),
                everyMinutes = o.optLong("every", 0), atHour = o.optInt("hour", 9), atMinute = o.optInt("minute", 0),
                filter = o.optString("filter", ""), watchUrl = o.optString("url", ""), watchNeedle = o.optString("needle", "")
            )
        } catch (e: Exception) { null }
        openForm(r)
    }

    private fun openForm(existing: Routine?) {
        editing = existing
        formMessage = ""
        column.removeAllViews()
        column.addView(label(if (existing == null || existing.id == 0L) "New routine" else "Edit routine", 20f, palette.textPrimary, true))
        column.addView(label("A routine runs on its own in the background, even when the app is closed, using its bot's chat and memory.", 13f, palette.textSecondary).apply { setPadding(0, 0, 0, dp(8)) })

        nameField = inputField("Name", existing?.name.orEmpty(), false)
        whatField = inputField("What to do, in plain words", existing?.what.orEmpty(), true)
        column.addView(fieldLabel("Name")); column.addView(nameField)
        column.addView(fieldLabel("What to do")); column.addView(whatField)

        val triggers = RoutineRules.TRIGGERS
        val labels = triggers.map { RoutineRules.label(it) }
        triggerSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(this@RoutineActivity, android.R.layout.simple_spinner_dropdown_item, labels)
            val idx = triggers.indexOf(existing?.trigger ?: "MINUTES")
            if (idx >= 0) setSelection(idx)
        }
        column.addView(fieldLabel("When")); column.addView(triggerSpinner)

        everyField = inputField("Every N minutes (minimum 5; watch minimum 15)", (existing?.everyMinutes?.takeIf { it > 0 } ?: 15L).toString(), false, InputType.TYPE_CLASS_NUMBER)
        column.addView(fieldLabel("Every N minutes")); column.addView(everyField)

        timeField = inputField("Time HH:MM (daily and weekdays)", "%02d:%02d".format(java.util.Locale.US, existing?.atHour ?: 9, existing?.atMinute ?: 0), false)
        column.addView(fieldLabel("Time (daily / weekdays)")); column.addView(timeField)

        filterField = inputField("Gmail filter, like from:boss@example.com or subject:invoice", existing?.filter.orEmpty(), false)
        column.addView(fieldLabel("Gmail filter (Gmail trigger)")); column.addView(filterField)

        urlField = inputField("Web page link (http or https)", existing?.watchUrl.orEmpty(), false, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
        column.addView(fieldLabel("Web page to watch (page watch trigger)")); column.addView(urlField)

        needleField = inputField("Text or part of the page to compare (blank = whole page)", existing?.watchNeedle.orEmpty(), false)
        column.addView(fieldLabel("Watch text")); column.addView(needleField)

        val bots = db.bots().filter { !it.archived }.ifEmpty { listOf(Bot(BotRules.ROOK_ID, "Rook", "", "blue")) }
        botIds = bots.map { it.id }
        botSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(this@RoutineActivity, android.R.layout.simple_spinner_dropdown_item, bots.map { it.name })
            val idx = botIds.indexOf(existing?.botId ?: BotRules.ROOK_ID)
            if (idx >= 0) setSelection(idx)
        }
        column.addView(fieldLabel("Which bot runs it")); column.addView(botSpinner)

        if (formMessage.isNotBlank()) column.addView(label(formMessage, 13f, palette.errorText, true).apply { setPadding(0, dp(8), 0, 0) })

        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(12), 0, 0) }
        val save = Button(this).apply {
            text = "Save"
            stateListAnimator = null
            Ui.primaryButton(this, palette, d, 14f)
            setOnClickListener { saveForm() }
        }
        val cancel = Button(this).apply {
            text = "Cancel"
            stateListAnimator = null
            Ui.quietButton(this, palette, d, 14f)
            setOnClickListener { rebuildList() }
        }
        row.addView(save, LinearLayout.LayoutParams(0, dp(46), 1f))
        row.addView(cancel, LinearLayout.LayoutParams(0, dp(46), 1f).apply { setMargins(dp(8), 0, 0, 0) })
        column.addView(row)
    }

    private fun fieldLabel(text: String): TextView = label(text, 12f, palette.textSecondary, true).apply { setPadding(0, dp(8), 0, dp(2)) }

    private fun inputField(hint: String, value: String, multi: Boolean, inputType: Int = -1): EditText = EditText(this).apply {
        this.hint = hint
        setText(value)
        textSize = 14f
        setTextColor(palette.textPrimary)
        setHintTextColor(palette.textSecondary)
        if (inputType != -1) this.inputType = inputType
        if (multi) { minLines = 2; gravity = Gravity.TOP }
    }

    private fun saveForm() {
        val trigger = RoutineRules.TRIGGERS[triggerSpinner?.selectedItemPosition ?: 0]
        val every = everyField?.text?.toString()?.trim()?.toLongOrNull() ?: 0L
        val time = timeField?.text?.toString()?.trim().orEmpty()
        val parts = time.split(":")
        val hour = parts.getOrNull(0)?.trim()?.toIntOrNull() ?: -1
        val minute = parts.getOrNull(1)?.trim()?.toIntOrNull() ?: -1
        val base = editing
        val input = Routine(
            id = base?.id ?: 0,
            name = nameField?.text?.toString().orEmpty(),
            what = whatField?.text?.toString().orEmpty(),
            trigger = trigger,
            everyMinutes = every,
            atHour = hour,
            atMinute = minute,
            botId = botIds.getOrElse(botSpinner?.selectedItemPosition ?: 0) { BotRules.ROOK_ID },
            filter = filterField?.text?.toString().orEmpty(),
            watchUrl = urlField?.text?.toString().orEmpty(),
            watchNeedle = needleField?.text?.toString().orEmpty(),
            createdAt = base?.createdAt ?: System.currentTimeMillis()
        )
        scope.launch {
            val msg = scheduler.save(input)
            if (msg.startsWith("Error:") || msg.startsWith("Not saved") || msg.startsWith("Gmail is not connected")) {
                formMessage = msg.removePrefix("Error: ")
                val scroll = (column.parent as? android.widget.ScrollView)
                val keep = editing
                openForm(keep)
                scroll?.post { scroll.scrollTo(0, scroll.getChildAt(0)?.height ?: 0) }
            } else {
                Toast.makeText(this@RoutineActivity, msg, Toast.LENGTH_LONG).show()
                editing = null
                rebuildList()
                column.post { (column.parent as? android.widget.ScrollView)?.scrollTo(0, 0) }
            }
        }
    }

    private fun openChat(botId: Long) {
        try { BotPrefs.setActive(this, botId) } catch (e: Exception) { }
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP))
    }
}
