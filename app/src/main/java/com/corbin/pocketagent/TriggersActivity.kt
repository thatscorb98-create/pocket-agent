package com.corbin.pocketagent

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Typeface
import android.text.InputType
import android.view.Gravity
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
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray

/** Phone screen for GitHub and webhook triggers: setup, private link, trigger list and real events. */
class TriggersActivity : RookScreen("Triggers") {
    private lateinit var engine: TriggerEngine
    private lateinit var runner: TriggerRunner
    private val scope = CoroutineScope(Dispatchers.Main)
    private var pollJob: Job? = null
    private var polling = false
    private var revealedLink: String = ""
    private var revealedToken: String = ""
    private var githubRepos: List<String> = emptyList()
    private var workflowIds: List<String> = emptyList()
    private var workflowNames: List<String> = emptyList()

    private var repoField: EditText? = null
    private var branchField: EditText? = null
    private var instructionField: EditText? = null
    private var eventSpinner: Spinner? = null
    private var targetSpinner: Spinner? = null
    private var workflowSpinner: Spinner? = null
    private var repoSpinner: Spinner? = null

    private var wTargetSpinner: Spinner? = null
    private var wWorkflowSpinner: Spinner? = null
    private var wInstructionField: EditText? = null

    override fun onCreateScreen() {
        GitHubSession.store = GitHubSession.store ?: PrefsGitHubStore(this)
        runner = TriggerRunner(this)
        engine = TriggerEngine(
            context = this,
            abliterated = { mode == Mode.ABLITERATED },
            runInstruction = { instruction, eventText, trigger -> runner.runInstruction(instruction, eventText, trigger) },
            runWorkflow = { workflowId, eventText, trigger -> runner.runWorkflow(workflowId, eventText, trigger) }
        )
        if (mode == Mode.ABLITERATED) {
            column.addView(label("Triggers are off in Abliterated mode.", 17f, palette.textPrimary, true))
            column.addView(label("No trigger is read, run or written. Switch to Normal to open triggers.", 14f, palette.textSecondary).apply { setPadding(0, dp(6), 0, 0) })
            return
        }
        rebuildList()
        loadWorkflows()
        loadRepos()
    }

    override fun onResume() {
        super.onResume()
        startPolling()
    }

    override fun onPause() {
        polling = false
        pollJob?.cancel()
        super.onPause()
    }

    override fun renderNow() {
        if (mode == Mode.ABLITERATED) {
            column.removeAllViews()
            column.addView(label("Triggers are off in Abliterated mode.", 17f, palette.textPrimary, true))
            column.addView(label("No trigger is read, run or written. Switch to Normal to open triggers.", 14f, palette.textSecondary).apply { setPadding(0, dp(6), 0, 0) })
        } else rebuildList()
    }

    private fun startPolling() {
        if (polling || mode == Mode.ABLITERATED) return
        polling = true
        pollJob = scope.launch {
            while (polling) {
                try {
                    val fired = withContext(Dispatchers.IO) { engine.poll(workflowIds) }
                    if (fired && polling && mode == Mode.NORMAL) rebuildList()
                } catch (e: Exception) { }
                delay(4000)
            }
        }
    }

    private fun loadWorkflows() {
        scope.launch {
            val (ids, names) = withContext(Dispatchers.IO) {
                try {
                    val store = LrwStore(java.io.File(filesDir, "lrw"), incognito = { false })
                    val arr = WorkflowRules.workflows(store.load())
                    val idList = ArrayList<String>()
                    val nameList = ArrayList<String>()
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        idList.add(o.optString("id"))
                        nameList.add(o.optString("name", o.optString("id")))
                    }
                    idList to nameList
                } catch (e: Exception) { emptyList<String>() to emptyList<String>() }
            }
            workflowIds = ids
            workflowNames = names
            if (workflowSpinner != null && created && mode == Mode.NORMAL) rebuildList()
        }
    }

    private fun loadRepos() {
        val token = GitHubSession.store?.token()?.takeIf { it.isNotBlank() }
        if (token == null) return
        scope.launch {
            val list = withContext(Dispatchers.IO) {
                try { GitHubClient(token).repoNames(40) } catch (e: Exception) { emptyList() }
            }
            if (list.isNotEmpty()) {
                githubRepos = list
                if (created && mode == Mode.NORMAL && repoSpinner != null) {
                    val field = repoField?.text?.toString().orEmpty()
                    rebuildList()
                    repoField?.setText(field)
                }
            }
        }
    }

    private fun targetOptions(): List<Pair<String, String>> = listOf(
        TriggerRules.TARGET_INSTRUCTION to "Saved instruction",
        TriggerRules.TARGET_WORKFLOW to "Workflow"
    )

    private fun setSpinner(sp: Spinner, items: List<String>, selected: String) {
        sp.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, items)
        val idx = items.indexOf(selected)
        if (idx >= 0) sp.setSelection(idx)
    }

    private fun rebuildList() {
        if (mode == Mode.ABLITERATED) return
        column.removeAllViews()
        val nowText = TriggerRules.formatTime(System.currentTimeMillis())
        column.addView(label("Triggers", 20f, palette.textPrimary, true))
        column.addView(label("Start Rook from GitHub events or a private webhook link. Last checked $nowText. Rook checks every few seconds while this screen is open.", 13f, palette.textSecondary).apply { setPadding(0, dp(2), 0, dp(8)) })

        val check = Button(this).apply {
            text = "Check now"
            stateListAnimator = null
            Ui.quietButton(this, palette, d, 12f)
            setOnClickListener {
                scope.launch {
                    val fired = withContext(Dispatchers.IO) { try { engine.poll(workflowIds) } catch (e: Exception) { false } }
                    Toast.makeText(this@TriggersActivity, if (fired) "A trigger fired." else "Checked. No new event.", Toast.LENGTH_SHORT).show()
                    rebuildList()
                }
            }
        }
        column.addView(check, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44)))

        // Recent trigger events
        val events = engine.events(10)
        column.addView(section("Recent trigger events"))
        if (events.isEmpty()) column.addView(label("No trigger events yet. Real events will show here with their real time, what started, and the result.", 13f, palette.textSecondary))
        for (ev in events) {
            val c = card()
            c.addView(label(TriggerRules.formatTime(ev.at) + "  •  " + TriggerRules.kindLabel(ev.kind), 12f, palette.textSecondary, true))
            c.addView(label("${ev.triggerName}: ${ev.summary}", 14f, palette.textOnCard, true).apply { setPadding(0, dp(2), 0, 0) })
            c.addView(label("Started: ${ev.startedType} — ${ev.startedName}", 12f, palette.textSecondary).apply { setPadding(0, dp(2), 0, 0) })
            c.addView(label((if (ev.ok) "Result: " else "Failed: ") + ev.result.ifBlank { "(no answer)" }, 13f, if (ev.ok) palette.textOnCard else palette.errorText).apply { setPadding(0, dp(2), 0, 0) })
            column.addView(c, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(0, dp(3), 0, dp(3)) })
        }

        // GitHub trigger setup
        column.addView(section("New GitHub trigger"))
        val cg = card()
        cg.addView(label("Repository", 12f, palette.textSecondary, true))
        repoField = edit("owner/repo, like thatscorb98-create/pocket-agent", TriggerRules.splitRepo(engine.triggers().firstOrNull { it.kind == TriggerRules.KIND_GITHUB }?.repo.orEmpty())?.let { it.first + "/" + it.second }.orEmpty(), false)
        cg.addView(repoField)
        if (githubRepos.isNotEmpty()) {
            repoSpinner = Spinner(this).apply {
                adapter = ArrayAdapter(this@TriggersActivity, android.R.layout.simple_spinner_dropdown_item, githubRepos)
                setSelection(0)
            }
            cg.addView(label("Or pick from your GitHub repositories", 12f, palette.textSecondary, true).apply { setPadding(0, dp(6), 0, 0) })
            cg.addView(repoSpinner)
            val use = Button(this).apply {
                text = "Use picked repository"
                stateListAnimator = null
                Ui.quietButton(this, palette, d, 11f)
                setOnClickListener {
                    val sel = repoSpinner?.selectedItem?.toString().orEmpty()
                    if (sel.isNotBlank()) repoField?.setText(sel)
                }
            }
            cg.addView(use, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(38)).apply { setMargins(0, dp(4), 0, 0) })
        } else {
            cg.addView(label(if (GitHubSession.store?.token().isNullOrBlank()) "GitHub is not connected on this phone. Type owner/repo above; public repos still fire real GitHub events." else "Your GitHub repositories are loading. You can type owner/repo now.", 12f, palette.textSecondary).apply { setPadding(0, dp(4), 0, 0) })
        }
        cg.addView(label("Event", 12f, palette.textSecondary, true).apply { setPadding(0, dp(8), 0, 2) })
        eventSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(this@TriggersActivity, android.R.layout.simple_spinner_dropdown_item, TriggerRules.EVENTS.map { TriggerRules.eventLabel(it) })
            setSelection(0)
        }
        cg.addView(eventSpinner)
        cg.addView(label("Branch (only for a commit on a branch)", 12f, palette.textSecondary, true).apply { setPadding(0, dp(6), 0, 2) })
        branchField = edit("main", "main", false)
        cg.addView(branchField)
        cg.addView(label("What Rook should do", 12f, palette.textSecondary, true).apply { setPadding(0, dp(8), 0, 2) })
        targetSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(this@TriggersActivity, android.R.layout.simple_spinner_dropdown_item, targetOptions().map { it.second })
            setSelection(0)
        }
        cg.addView(targetSpinner)
        instructionField = edit("Saved instruction in plain words, like: Tell me in one short line what opened and its title.", "", true)
        cg.addView(label("Saved instruction", 12f, palette.textSecondary, true).apply { setPadding(0, dp(6), 0, 2) })
        cg.addView(instructionField)
        cg.addView(label("Workflow (used when you pick Workflow above)", 12f, palette.textSecondary, true).apply { setPadding(0, dp(6), 0, 2) })
        workflowSpinner = Spinner(this).apply {
            val labels = if (workflowNames.isEmpty()) listOf("First money loop") else workflowNames
            adapter = ArrayAdapter(this@TriggersActivity, android.R.layout.simple_spinner_dropdown_item, labels)
            setSelection(0)
        }
        cg.addView(workflowSpinner)
        val saveG = Button(this).apply {
            text = "Save GitHub trigger"
            stateListAnimator = null
            Ui.primaryButton(this, palette, d, 13f)
            setOnClickListener { saveGithub() }
        }
        cg.addView(saveG, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(46)).apply { setMargins(0, dp(10), 0, 0) })
        column.addView(cg, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(0, dp(4), 0, dp(4)) })

        // Webhook section
        column.addView(section("Private webhook link"))
        val hook = engine.webhookState()
        val wTrigger = engine.triggers().firstOrNull { it.kind == TriggerRules.KIND_WEBHOOK }
        val cw = card()
        if (revealedLink.isNotBlank()) {
            cw.addView(label("Your private webhook link (shown once)", 13f, palette.textPrimary, true))
            val linkView = label(revealedLink, 14f, palette.accentTop, true).apply { setTextIsSelectable(true); setPadding(0, dp(4), 0, dp(2)) }
            cw.addView(linkView)
            cw.addView(label("Token: $revealedToken", 12f, palette.textSecondary).apply { setTextIsSelectable(true) })
            cw.addView(label("Send any HTTP POST with text to this link. The posted text is passed into the run. Copy it now: the link is hidden after you leave this screen.", 12f, palette.textSecondary).apply { setPadding(0, dp(4), 0, 0) })
            val copy = Button(this).apply {
                text = "Copy link"
                stateListAnimator = null
                Ui.primaryButton(this, palette, d, 12f)
                setOnClickListener {
                    val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    cm?.setPrimaryClip(ClipData.newPlainText("Rook webhook link", revealedLink))
                    Toast.makeText(this@TriggersActivity, "Webhook link copied.", Toast.LENGTH_SHORT).show()
                }
            }
            cw.addView(copy, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44)).apply { setMargins(0, dp(8), 0, 0) })
        } else if (hook.enabled && hook.token.isNotBlank()) {
            cw.addView(label("Private webhook link is ON", 14f, palette.accentTop, true))
            cw.addView(label("The link is hidden. Calls to your private link will start the trigger below. Make a new link to see a new one; the old link stops working.", 13f, palette.textSecondary).apply { setPadding(0, dp(4), 0, 0) })
        } else {
            cw.addView(label("Private webhook link is OFF", 14f, palette.textPrimary, true))
            cw.addView(label("Make a private link and token. Any service that posts text to it starts the run, even from outside Rook. The link is shown once and stays on this phone only.", 13f, palette.textSecondary).apply { setPadding(0, dp(4), 0, 0) })
        }
        cw.addView(label("What a webhook call should start", 12f, palette.textSecondary, true).apply { setPadding(0, dp(10), 0, 2) })
        wTargetSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(this@TriggersActivity, android.R.layout.simple_spinner_dropdown_item, targetOptions().map { it.second })
            val curType = wTrigger?.targetType ?: TriggerRules.TARGET_INSTRUCTION
            setSelection(if (curType == TriggerRules.TARGET_WORKFLOW) 1 else 0)
        }
        cw.addView(wTargetSpinner)
        wInstructionField = edit("Saved instruction. The posted text is passed as {event}.", wTrigger?.instruction ?: "A webhook call arrived. Read the posted text and do what it asks: {event}", true)
        cw.addView(label("Saved instruction", 12f, palette.textSecondary, true).apply { setPadding(0, dp(6), 0, 2) })
        cw.addView(wInstructionField)
        wWorkflowSpinner = Spinner(this).apply {
            val labels = if (workflowNames.isEmpty()) listOf("First money loop") else workflowNames
            adapter = ArrayAdapter(this@TriggersActivity, android.R.layout.simple_spinner_dropdown_item, labels)
            val curWf = wTrigger?.workflowId.orEmpty()
            val idx = workflowIds.indexOf(curWf)
            if (idx >= 0) setSelection(idx)
        }
        cw.addView(label("Workflow (used when you pick Workflow above)", 12f, palette.textSecondary, true).apply { setPadding(0, dp(6), 0, 2) })
        cw.addView(wWorkflowSpinner)
        val hookRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(10), 0, 0) }
        val make = Button(this).apply {
            text = if (revealedLink.isNotBlank()) "New link" else if (hook.enabled) "New link" else "Make private link"
            stateListAnimator = null
            Ui.primaryButton(this, palette, d, 12f)
            setOnClickListener { makeWebhook() }
        }
        hookRow.addView(make, LinearLayout.LayoutParams(0, dp(44), 1f))
        if (hook.enabled && hook.token.isNotBlank()) {
            val off = Button(this).apply {
                text = "Turn off"
                stateListAnimator = null
                Ui.quietButton(this, palette, d, 12f)
                setOnClickListener {
                    val msg = engine.setWebhookEnabled(false)
                    revealedLink = ""; revealedToken = ""
                    Toast.makeText(this@TriggersActivity, msg, Toast.LENGTH_SHORT).show()
                    rebuildList()
                }
            }
            hookRow.addView(off, LinearLayout.LayoutParams(0, dp(44), 1f).apply { setMargins(dp(8), 0, 0, 0) })
        }
        cw.addView(hookRow)
        column.addView(cw, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(0, dp(4), 0, dp(4)) })

        // Trigger list
        column.addView(section("Your triggers"))
        val list = engine.triggers()
        if (list.isEmpty()) column.addView(label("No triggers yet.", 13f, palette.textSecondary))
        for (t in list) {
            val c = card()
            val title = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            title.addView(label(t.name, 15f, palette.textPrimary, true), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            title.addView(label(if (t.enabled) "ON" else "OFF", 11f, if (t.enabled) palette.accentTop else palette.textSecondary, true))
            c.addView(title)
            val whenLine = if (t.kind == TriggerRules.KIND_WEBHOOK) "Private webhook link" else {
                val repo = TriggerRules.splitRepo(t.repo)?.let { it.first + "/" + it.second } ?: t.repo
                "GitHub $repo • ${TriggerRules.eventLabel(t.event)}" + (if (t.event == TriggerRules.EVENT_PUSH) " • branch ${t.branch}" else "")
            }
            c.addView(label(whenLine, 12f, palette.textSecondary).apply { setPadding(0, dp(2), 0, 0) })
            c.addView(label("Starts " + TriggerRules.targetLabel(t), 13f, palette.textOnCard).apply { setPadding(0, dp(4), 0, 0) })
            if (t.lastFiredAt > 0L) c.addView(label("Last fired: ${TriggerRules.formatTime(t.lastFiredAt)}", 12f, palette.textSecondary).apply { setPadding(0, dp(2), 0, 0) })
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(6), 0, 0) }
            val toggle = Button(this).apply {
                text = if (t.enabled) "Turn off" else "Turn on"
                stateListAnimator = null
                Ui.quietButton(this, palette, d, 11f)
                setOnClickListener {
                    val msg = engine.setTriggerEnabled(t.id, !t.enabled)
                    if (t.kind == TriggerRules.KIND_WEBHOOK) { revealedLink = ""; revealedToken = "" }
                    Toast.makeText(this@TriggersActivity, msg, Toast.LENGTH_SHORT).show()
                    rebuildList()
                }
            }
            val del = Button(this).apply {
                text = "Delete"
                stateListAnimator = null
                Ui.quietButton(this, palette, d, 11f)
                setOnClickListener {
                    Toast.makeText(this@TriggersActivity, engine.deleteTrigger(t.id), Toast.LENGTH_SHORT).show()
                    rebuildList()
                }
            }
            row.addView(toggle, LinearLayout.LayoutParams(0, dp(38), 1f))
            row.addView(del, LinearLayout.LayoutParams(0, dp(38), 1f).apply { setMargins(dp(8), 0, 0, 0) })
            c.addView(row)
            column.addView(c, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(0, dp(4), 0, dp(4)) })
        }
        column.addView(label("Abliterated mode turns every trigger off. Nothing is read or written.", 12f, palette.textSecondary).apply { setPadding(0, dp(14), 0, dp(30)) })
    }

    private fun section(text: String): TextView = label(text, 16f, palette.textPrimary, true).apply { setPadding(0, dp(16), 0, dp(4)) }

    private fun edit(hint: String, value: String, multi: Boolean): EditText = EditText(this).apply {
        this.hint = hint
        setText(value)
        textSize = 14f
        setTextColor(palette.textPrimary)
        setHintTextColor(palette.textSecondary)
        if (multi) { minLines = 2; gravity = Gravity.TOP }
        else inputType = InputType.TYPE_CLASS_TEXT
    }

    private fun chosenWorkflowId(sp: Spinner?): String {
        val idx = sp?.selectedItemPosition ?: 0
        return workflowIds.getOrNull(idx) ?: workflowIds.firstOrNull() ?: WorkflowRules.LRW_ID
    }

    private fun saveGithub() {
        val event = TriggerRules.EVENTS.getOrElse(eventSpinner?.selectedItemPosition ?: 0) { TriggerRules.EVENT_ISSUE }
        val targetType = if ((targetSpinner?.selectedItemPosition ?: 0) == 1) TriggerRules.TARGET_WORKFLOW else TriggerRules.TARGET_INSTRUCTION
        val repo = repoField?.text?.toString().orEmpty()
        val name = (TriggerRules.splitRepo(repo)?.second ?: "GitHub") + " " + TriggerRules.eventLabel(event).lowercase()
        val input = TriggerItem(
            id = "", name = name, kind = TriggerRules.KIND_GITHUB, repo = repo, event = event,
            branch = branchField?.text?.toString().orEmpty().ifBlank { "main" }, targetType = targetType,
            instruction = instructionField?.text?.toString().orEmpty(), workflowId = if (targetType == TriggerRules.TARGET_WORKFLOW) chosenWorkflowId(workflowSpinner) else ""
        )
        val msg = engine.saveTrigger(input, workflowIds)
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
        if (!msg.startsWith("Error")) rebuildList()
    }

    private fun makeWebhook() {
        val targetType = if ((wTargetSpinner?.selectedItemPosition ?: 0) == 1) TriggerRules.TARGET_WORKFLOW else TriggerRules.TARGET_INSTRUCTION
        val instruction = wInstructionField?.text?.toString().orEmpty()
        val wf = if (targetType == TriggerRules.TARGET_WORKFLOW) chosenWorkflowId(wWorkflowSpinner) else ""
        val existing = engine.triggers().firstOrNull { it.kind == TriggerRules.KIND_WEBHOOK }
        val input = TriggerItem(
            id = existing?.id ?: "trg-webhook", name = existing?.name ?: "Private webhook", kind = TriggerRules.KIND_WEBHOOK,
            targetType = targetType, instruction = instruction, workflowId = wf, enabled = true,
            createdAt = existing?.createdAt ?: System.currentTimeMillis()
        )
        val saved = engine.saveTrigger(input, workflowIds)
        if (saved.startsWith("Error")) { Toast.makeText(this, saved, Toast.LENGTH_LONG).show(); return }
        val (_, link) = engine.rotateWebhook()
        revealedLink = link
        revealedToken = link.removePrefix(TriggerRules.NTFY_BASE)
        rebuildList()
        Toast.makeText(this, "Private webhook link made. Copy it now; it is shown once.", Toast.LENGTH_LONG).show()
        column.post { (column.parent as? android.widget.ScrollView)?.scrollTo(0, dp(560)) }
    }
}
