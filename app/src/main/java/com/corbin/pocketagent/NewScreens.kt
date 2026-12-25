package com.corbin.pocketagent

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Shared screen shell for the v1.2.0 Tools screens: edge-to-edge gradient, top bar with 24dp line icon, scroll column. */
abstract class RookScreen(private val screenTitle: String) : AppCompatActivity() {
    protected lateinit var palette: Palette
    protected var mode: Mode = Mode.NORMAL
    protected lateinit var rootView: FrameLayout
    protected lateinit var column: LinearLayout
    protected var message: String = ""
    protected val d: Float get() = resources.displayMetrics.density
    protected var created: Boolean = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        JobApp.context = applicationContext
        mode = if (intent.getStringExtra("mode") == Mode.ABLITERATED.name) Mode.ABLITERATED else Mode.NORMAL
        palette = Palettes.forMode(mode)
        rootView = FrameLayout(this)
        val contentView = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), 0)
        }
        rootView.addView(contentView, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        setContentView(rootView)
        Ui.applyEdgeToEdge(this, rootView, contentView)
        rootView.background = Ui.screenBackground(palette)

        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(56)
        }
        val back = ImageButton(this).apply {
            setImageResource(R.drawable.ic_arrow_back)
            contentDescription = "Back"
            background = null
        }
        Ui.iconButton(back, palette, d)
        back.setOnClickListener { finish() }
        bar.addView(back, LinearLayout.LayoutParams(dp(40), dp(40)))
        bar.addView(TextView(this).apply {
            text = screenTitle
            textSize = 17f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(palette.textPrimary)
            setPadding(dp(8), 0, 0, 0)
        })
        contentView.addView(bar)

        val scroll = ScrollView(this).apply {
            isFillViewport = true
            clipToPadding = false
        }
        column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(4), 0, dp(28))
        }
        scroll.addView(column)
        contentView.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0).apply { weight = 1f })
        onCreateScreen()
        created = true
    }

    abstract fun onCreateScreen()

    protected fun dp(v: Int): Int = (v * d).toInt()

    protected fun gapTop(topDp: Int): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(topDp)
        }

    protected fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = Ui.cardBackground(d, palette.cardTop, palette.cardBottom, palette.cardStroke, 20f)
        Ui.elevate(this, d, 1f, null)
        setPadding(dp(16), dp(14), dp(16), dp(14))
    }

    protected fun addCard(card: View) {
        column.addView(card, gapTop(12))
    }

    protected fun label(text: String, size: Float = 15f, color: Int = palette.textPrimary, bold: Boolean = false): TextView =
        TextView(this).apply {
            this.text = text
            textSize = size
            setTextColor(color)
            setLineSpacing(3f * d, 1f)
            if (bold) setTypeface(typeface, Typeface.BOLD)
        }

    protected fun statusCard(text: String) {
        if (text.isBlank()) return
        val c = card()
        val tv = label(text, 14f, palette.textOnCard)
        c.addView(tv)
        addCard(c)
    }

    protected fun field(hint: String, value: String = "", multiline: Boolean = false, numeric: Boolean = false): EditText =
        EditText(this).apply {
            this.hint = hint
            setText(value)
            textSize = 15f
            setTextColor(palette.inputText)
            setHintTextColor(palette.inputHint)
            background = Ui.gradient(d, palette.inputFill, palette.inputFill, palette.inputStroke, 1f, 12f)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            if (multiline) {
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
                minLines = 3
                gravity = Gravity.TOP
            } else if (numeric) {
                inputType = InputType.TYPE_CLASS_NUMBER
            } else {
                isSingleLine = true
            }
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(8)
            }
        }

    protected fun button(text: String, primary: Boolean = true): Button =
        Button(this).apply {
            this.text = text
            isAllCaps = false
            textSize = 14f
            minHeight = dp(44)
            minWidth = 0
            stateListAnimator = null
            setPadding(dp(8), dp(8), dp(8), dp(8))
            if (primary) Ui.primaryButton(this, palette, d, 12f)
            else Ui.quietButton(this, palette, d, 12f)
        }

    protected fun dangerButton(text: String): Button =
        button(text, false).apply { dangerButton(this) }

    private fun dangerButton(b: Button) {
        Ui.dangerButton(b, palette, d, 12f)
    }

    /** Horizontal row of equal-weight buttons with small gaps. */
    protected fun buttonRow(vararg buttons: Button): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(10)
            }
            for ((i, b) in buttons.withIndex()) {
                addView(b, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = if (i == 0) 0 else dp(8)
                })
            }
        }

    protected fun closeKeyboard() {
        try {
            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager
            imm?.hideSoftInputFromWindow(column.windowToken, 0)
        } catch (e: Exception) {
        }
    }

    protected fun launchBusy(startMessage: String, block: suspend () -> Unit) {
        message = startMessage
        renderNow()
        lifecycleScope.launch {
            try {
                block()
            } catch (e: Exception) {
                message = e.message ?: "Something went wrong."
            }
            renderNow()
        }
    }

    protected abstract fun renderNow()
}

// =====================================================================================
// Tools hub
// =====================================================================================
class ToolsActivity : RookScreen("Tools") {
    override fun onCreateScreen() {
        renderNow()
    }

    override fun onResume() {
        super.onResume()
        if (created) renderNow()
    }

    override fun renderNow() {
        column.removeAllViews()
        val status = GoogleAuth.status(this)
        column.addView(label("Real tools on this phone. Each one says plainly what it needs.", 14f, palette.textSecondary))
        val mailSub = when {
            !status.connected -> "Not connected yet. Add your Google client, then connect."
            status.hasGmail -> "Connected" + (if (status.email.isNotBlank()) " as ${status.email}" else "") + ". Read, search, draft and send."
            else -> "Google is connected for Calendar only. Connect Gmail when you want mail."
        }
        val calSub = "Reads and writes the phone's own calendar with no sign-in. Google Calendar is optional."
        val rows = listOf(
            Triple(R.drawable.ic_people, "Bots", "Named bots with their own chat, memory and skills. Rook is always the primary bot.") to BotsActivity::class.java,
            Triple(R.drawable.ic_star, "Skills", "Saved methods in plain words: name, when to use, steps. Per bot, with copy.") to SkillsActivity::class.java,
            Triple(R.drawable.ic_search, "Search", "One field across chats, bots, files, skills, routines and run history. Works offline.") to SearchActivity::class.java,
            Triple(R.drawable.ic_library, "Library", "Everything Rook made or received: files, images, docs, sheets, slides and links. Filter by kind or bot.") to LibraryActivity::class.java,
            Triple(R.drawable.ic_file, "Media", "What Rook can read and make: sheets, slides, documents, images, data. Audio and video status.") to MediaActivity::class.java,
            Triple(R.drawable.ic_shortcut, "Connectors", "GitHub one-tap connect, Google status, custom MCP server, approval and payment limits.") to ConnectorsActivity::class.java,
            Triple(R.drawable.ic_clock, "Cloud", "Free GitHub Actions computer: set up rook-machine, see ready state, last 5 runs and the free limit.") to CloudActivity::class.java,
            Triple(R.drawable.ic_mail, "Mail", mailSub) to MailActivity::class.java,
            Triple(R.drawable.ic_calendar, "Calendar", calSub) to CalendarActivity::class.java,
            Triple(R.drawable.ic_people, "Contacts & SMS", "Search contacts, review a text, then send or open your messaging app.") to ContactsActivity::class.java,
            Triple(R.drawable.ic_task, "Tasks", "Repeating background jobs: gather, compare, notify. Run now, pause, resume.") to TasksActivity::class.java,
            Triple(R.drawable.ic_shortcut, "Shortcuts", "Deep links to Spotify, Google Maps and a notes app, plus quick actions.") to ShortcutsActivity::class.java,
            Triple(R.drawable.ic_clock, "Routines", "Background routines: clock and event triggers, pause and resume, run now, suggestions and run history.") to RoutineActivity::class.java
        )
        for ((info, target) in rows) {
            val c = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = Ui.cardBackground(d, palette.cardTop, palette.cardBottom, palette.cardStroke, 18f)
                Ui.elevate(this, d, 1f, null)
                setPadding(dp(14), dp(12), dp(12), dp(12))
                isClickable = true
            }
            val icon = ImageView(this).apply {
                setImageResource(info.first)
                imageTintList = android.content.res.ColorStateList.valueOf(palette.accentTop)
            }
            c.addView(icon, LinearLayout.LayoutParams(dp(24), dp(24)))
            val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            texts.addView(label(info.second, 15f, palette.textPrimary, true))
            texts.addView(label(info.third, 12.5f, palette.textSecondary))
            c.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(12) })
            val chev = ImageView(this).apply {
                setImageResource(R.drawable.ic_chevron_right)
                imageTintList = android.content.res.ColorStateList.valueOf(palette.textSecondary)
            }
            c.addView(chev, LinearLayout.LayoutParams(dp(24), dp(24)).apply { marginStart = dp(6) })
            c.setOnClickListener {
                startActivity(Intent(this, target).putExtra("mode", mode.name))
            }
            column.addView(c, gapTop(10))
        }
    }
}

// =====================================================================================
// Mail
// =====================================================================================
class MailActivity : RookScreen("Mail") {
    private var clientIdInput: EditText? = null
    private var clientSecretInput: EditText? = null
    private var searchInput: EditText? = null
    private var toInput: EditText? = null
    private var subjectInput: EditText? = null
    private var bodyInput: EditText? = null
    private var query = ""
    private var messages: List<GmailMessage> = emptyList()
    private var searched = false
    private var opened: GmailMessage? = null
    private var summary = ""
    private var summaryFor = ""
    private var summaryBusy = false
    private var composeOpen = false
    private var pendingSend: Triple<String, String, String>? = null
    private var working = false
    private val client: GmailClient get() = GmailClient.forContext(this)

    override fun onCreateScreen() {
        renderNow()
    }

    override fun onResume() {
        super.onResume()
        if (created && !working) renderNow()
    }

    override fun renderNow() {
        column.removeAllViews()
        statusCard(message)
        val st = GoogleAuth.status(this)
        if (!st.configured) {
            renderSetup("Gmail is not connected yet. Rook needs a Google OAuth \"Desktop app\" client once: create one in Google Cloud Console, enable the Gmail API, add yourself as a test user, then paste the client ID and secret here. They are stored encrypted on this phone.")
            return
        }
        if (!st.hasGmail) {
            val c = card()
            c.addView(label("Gmail is not connected yet", 16f, palette.textPrimary, true))
            c.addView(label(
                if (st.connected) "Google is connected for Calendar only. Gmail was not requested, so Rook has no mail access. Tap Connect Gmail to ask for mail access only."
                else "Rook will open Google's sign-in page and ask only for Gmail access (read, compose and send). Nothing else in Rook changes if you skip this.",
                14f, palette.textSecondary
            ).apply { layoutParams = gapTop(6) })
            val b = button(if (st.connected) "Connect Gmail" else "Connect Google")
            b.setOnClickListener {
                closeKeyboard()
                message = "Finish Google sign-in in the browser. This screen updates when you come back."
                renderNow()
                lifecycleScope.launch {
                    val r = GoogleAuth.authorize(this@MailActivity, if (st.connected) GoogleScopes.GMAIL else GoogleScopes.WORKSPACE)
                    message = when (r) {
                        is AuthResult.Ok -> "Connected to Google" + (if (r.email.isNotBlank()) " as ${r.email}" else "") + ". Scopes: " + r.scopes.joinToString(", ") { GoogleScopes.label(it) } + "."
                        is AuthResult.Error -> r.message
                    }
                    renderNow()
                }
            }
            c.addView(b, gapTop(12))
            if (st.connected) {
                val d = button("Disconnect Google", false)
                d.setOnClickListener { GoogleAuth.disconnect(this); message = "Disconnected Google. Calendar on this phone still works."; renderNow() }
                c.addView(d, gapTop(8))
            }
            addCard(c)
            renderSetupIfNeeded(st.configured)
            return
        }
        // Connected
        val head = card()
        head.addView(label("Connected" + (if (st.email.isNotBlank()) " as ${st.email}" else ""), 15f, palette.textPrimary, true))
        head.addView(label("Gmail access: read, compose and send. Tokens are stored encrypted on this phone.", 13f, palette.textSecondary).apply { layoutParams = gapTop(4) })
        val disconnect = button("Disconnect Google", false)
        disconnect.setOnClickListener {
            GoogleAuth.disconnect(this)
            messages = emptyList(); opened = null; searched = false; summary = ""
            message = "Disconnected Google. Your mail is no longer reachable from Rook."
            renderNow()
        }
        head.addView(disconnect, gapTop(10))
        addCard(head)

        // Search
        val s = card()
        s.addView(label("Inbox", 15f, palette.textPrimary, true))
        searchInput = field("Search mail, for example from:bank newer_than:7d (empty = latest)", query)
        s.addView(searchInput)
        val sb = button(if (working) "Searching…" else "Search mail")
        sb.isEnabled = !working
        sb.setOnClickListener {
            val q = searchInput?.text?.toString()?.trim().orEmpty()
            query = q
            closeKeyboard()
            working = true
            message = "Reading Gmail…"
            renderNow()
            lifecycleScope.launch {
                try {
                    messages = client.search(q, 8)
                    searched = true
                    opened = null
                    message = if (messages.isEmpty()) "No messages matched \"$q\"." + (if (q.isBlank()) " Your inbox is empty." else "") else "${messages.size} message(s), newest first. Tap Open to read one."
                } catch (e: Exception) {
                    messages = emptyList(); searched = true
                    message = e.message ?: "Could not read Gmail."
                }
                working = false
                renderNow()
            }
        }
        s.addView(sb)
        addCard(s)

        for (m in messages) {
            val c = card()
            c.addView(label(m.subject.ifBlank { "(no subject)" }, 15f, palette.textPrimary, true))
            c.addView(label("From: ${m.from}\n${m.date}", 12.5f, palette.textSecondary).apply { layoutParams = gapTop(4) })
            if (m.snippet.isNotBlank()) c.addView(label(m.snippet, 14f, palette.textOnCard).apply { layoutParams = gapTop(6) })
            val open = button("Open")
            val sum = button("Summarize", false)
            open.setOnClickListener {
                closeKeyboard()
                working = true
                message = "Opening message…"
                renderNow()
                lifecycleScope.launch {
                    try {
                        opened = client.get(m.id)
                        summary = ""; summaryFor = ""
                        message = ""
                        renderNow()
                        column.post { }
                    } catch (e: Exception) {
                        message = e.message ?: "Could not open that message."
                        working = false
                        renderNow()
                    }
                }
            }
            sum.setOnClickListener {
                closeKeyboard()
                summary = ""; summaryFor = m.id; summaryBusy = true
                message = ""
                renderNow()
                lifecycleScope.launch {
                    try {
                        val full = if (opened?.id == m.id) opened!! else client.get(m.id)
                        opened = full
                        summary = Vision.summarize(GmailRules.summaryPrompt(full), "Summarize this email for Corbin in 2 to 4 short sentences: who sent it, what it wants, any date, amount or action. Use only the email text.")
                        summaryFor = m.id
                    } catch (e: Exception) {
                        summary = "Could not summarize: ${e.message ?: "unknown error"}"
                        summaryFor = m.id
                    }
                    summaryBusy = false
                    renderNow()
                }
            }
            c.addView(buttonRow(open, sum))

            if (opened?.id == m.id) {
                val o = opened!!
                val bodyText = o.body.ifBlank { o.snippet.ifBlank { "(no readable text in this message)" } }
                c.addView(label("Message text", 13f, palette.textSecondary, true).apply { layoutParams = gapTop(12) })
                c.addView(label(bodyText.take(6000), 14f, palette.textOnCard).apply {
                    layoutParams = gapTop(4)
                    setTextIsSelectable(true)
                })
                if (o.attachments.isNotEmpty()) c.addView(label("Attachments: " + o.attachments.joinToString(", "), 12.5f, palette.textSecondary).apply { layoutParams = gapTop(6) })
                if (summaryFor == m.id) {
                    val sText = if (summaryBusy) "Summarizing…" else summary
                    if (sText.isNotBlank()) c.addView(label(sText, 14f, palette.textOnCard).apply { layoutParams = gapTop(10) })
                }
            } else if (summaryFor == m.id) {
                val sText = if (summaryBusy) "Summarizing…" else summary
                if (sText.isNotBlank()) c.addView(label(sText, 14f, palette.textOnCard).apply { layoutParams = gapTop(8) })
            }
            addCard(c)
        }

        // Compose
        val comp = card()
        comp.addView(label("Write a mail", 15f, palette.textPrimary, true))
        if (!composeOpen) {
            val openB = button("New message", false)
            openB.setOnClickListener { composeOpen = true; renderNow() }
            comp.addView(openB, gapTop(10))
        } else {
            toInput = field("To (email address)", toInput?.text?.toString().orEmpty())
            subjectInput = field("Subject", subjectInput?.text?.toString().orEmpty())
            bodyInput = field("Message", bodyInput?.text?.toString().orEmpty(), multiline = true)
            comp.addView(toInput); comp.addView(subjectInput); comp.addView(bodyInput)
            val review = button("Review")
            review.setOnClickListener {
                val to = toInput?.text?.toString()?.trim().orEmpty()
                val subject = subjectInput?.text?.toString()?.trim().orEmpty()
                val body = bodyInput?.text?.toString()?.trim().orEmpty()
                val bad = GmailRules.validateDraft(to, subject, body)
                if (bad != null) {
                    message = bad
                } else {
                    pendingSend = Triple(to, subject, body)
                    message = ""
                }
                closeKeyboard()
                renderNow()
            }
            val saveDraft = button("Save draft", false)
            saveDraft.setOnClickListener {
                val to = toInput?.text?.toString()?.trim().orEmpty()
                val subject = subjectInput?.text?.toString()?.trim().orEmpty()
                val body = bodyInput?.text?.toString()?.trim().orEmpty()
                val bad = GmailRules.validateDraft(to, subject, body)
                if (bad != null) {
                    message = bad
                    renderNow()
                } else {
                    closeKeyboard()
                    working = true
                    message = "Saving draft in Gmail…"
                    renderNow()
                    lifecycleScope.launch {
                        try {
                            client.createDraft(to, subject, body)
                            message = "Saved the draft in Gmail. It was not sent."
                            toInput = null; subjectInput = null; bodyInput = null
                        } catch (e: Exception) {
                            message = e.message ?: "Could not save the draft."
                        }
                        working = false
                        renderNow()
                    }
                }
            }
            comp.addView(buttonRow(review, saveDraft))
            pendingSend?.let { (to, subject, body) ->
                comp.addView(label("Exact draft to send", 13f, palette.textSecondary, true).apply { layoutParams = gapTop(14) })
                val previewCard = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    background = Ui.gradient(d, palette.stepFill, palette.stepFill, palette.stepStroke, 1f, 12f)
                    setPadding(dp(12), dp(10), dp(12), dp(10))
                    layoutParams = gapTop(6)
                }
                previewCard.addView(label("To: $to\nSubject: ${subject.ifBlank { "(no subject)" }}\n\n${body.take(2000)}", 14f, palette.textOnCard))
                comp.addView(previewCard)
                val send = button("Send now")
                send.isEnabled = !working
                send.setOnClickListener {
                    working = true
                    message = "Sending mail…"
                    renderNow()
                    lifecycleScope.launch {
                        try {
                            val id = client.send(to, subject, body)
                            message = "Sent the email to $to." + (if (id.isNotBlank()) " Gmail message id: $id." else "")
                            pendingSend = null
                            toInput = null; subjectInput = null; bodyInput = null
                            composeOpen = false
                        } catch (e: Exception) {
                            message = e.message ?: "Could not send the email."
                        }
                        working = false
                        renderNow()
                    }
                }
                val cancel = button("Cancel", false)
                cancel.setOnClickListener { pendingSend = null; message = "Not sent. The draft was cancelled."; renderNow() }
                comp.addView(buttonRow(send, cancel))
            }
        }
        addCard(comp)
        renderSetupIfNeeded(st.configured)
    }

    private fun renderSetup(text: String) {
        val c = card()
        c.addView(label("Google sign-in setup", 16f, palette.textPrimary, true))
        c.addView(label(text, 14f, palette.textSecondary).apply { layoutParams = gapTop(6) })
        clientIdInput = field("OAuth client ID (ends with .apps.googleusercontent.com)", clientIdInput?.text?.toString().orEmpty())
        clientSecretInput = field("OAuth client secret", clientSecretInput?.text?.toString().orEmpty())
        c.addView(clientIdInput); c.addView(clientSecretInput)
        val save = button("Save Google client")
        save.setOnClickListener {
            val id = clientIdInput?.text?.toString()?.trim().orEmpty()
            val secret = clientSecretInput?.text?.toString()?.trim().orEmpty()
            if (id.isEmpty() || secret.isEmpty()) {
                message = "Paste both the client ID and the client secret."
            } else {
                try {
                    GoogleAuth.saveCredentials(this, id, secret)
                    message = "Saved the Google client in encrypted storage. Tap Connect Gmail next."
                    clientIdInput?.setText(""); clientSecretInput?.setText("")
                } catch (e: Exception) {
                    message = e.message ?: "Could not save the client."
                }
            }
            closeKeyboard()
            renderNow()
        }
        c.addView(save, gapTop(10))
        addCard(c)
        val help = card()
        help.addView(label("Where to get the client", 14f, palette.textPrimary, true))
        help.addView(label(
            "1. Open console.cloud.google.com and pick or create a project.\n" +
                "2. APIs & Services > Library: enable \"Gmail API\" (and \"Google Calendar API\" for Calendar).\n" +
                "3. OAuth consent screen: choose External, add your own Google account as a test user.\n" +
                "4. Credentials > Create credentials > OAuth client ID > Desktop app.\n" +
                "5. Copy the client ID and client secret into the fields above.\n\n" +
                "Rook uses the installed-app loopback sign-in with PKCE. Gmail is only requested when you tap Connect Gmail, and Calendar only when you tap Connect Google Calendar in Tools > Calendar.",
                13.5f, palette.textSecondary
        ).apply { layoutParams = gapTop(6) })
        addCard(help)
    }

    private fun renderSetupIfNeeded(configured: Boolean) {
        if (configured) return
        val c = card()
        c.addView(label("Change Google client", 14f, palette.textPrimary, true))
        clientIdInput = field("New client ID (optional)", "")
        clientSecretInput = field("New client secret (optional)", "")
        c.addView(clientIdInput); c.addView(clientSecretInput)
        val save = button("Save new client", false)
        save.setOnClickListener {
            val id = clientIdInput?.text?.toString()?.trim().orEmpty()
            val secret = clientSecretInput?.text?.toString()?.trim().orEmpty()
            if (id.isNotEmpty() && secret.isNotEmpty()) {
                try { GoogleAuth.saveCredentials(this, id, secret); message = "Saved the new Google client." } catch (e: Exception) { message = e.message ?: "Could not save." }
            }
            closeKeyboard()
            renderNow()
        }
        c.addView(save, gapTop(10))
        addCard(c)
    }
}

// =====================================================================================
// Calendar
// =====================================================================================
class CalendarActivity : RookScreen("Calendar") {
    private var phoneEvents: List<CalEvent>? = null
    private var phoneError = ""
    private var googleEvents: List<CalEvent> = emptyList()
    private var googleLoaded = false
    private var working = false
    private var titleInput: EditText? = null
    private var startInput: EditText? = null
    private var endInput: EditText? = null
    private var locInput: EditText? = null
    private var descInput: EditText? = null
    private var editPhoneId: Long? = null
    private var editGoogleId: String? = null
    private var targetGoogle = false

    override fun onCreateScreen() {
        renderNow()
    }

    override fun onResume() {
        super.onResume()
        if (created) {
            loadPhone()
            renderNow()
        }
    }

    private fun loadPhone() {
        if (!PhoneCalendar.hasRead(this)) {
            phoneEvents = emptyList()
            return
        }
        lifecycleScope.launch {
            try {
                val now = System.currentTimeMillis()
                phoneEvents = withContext(Dispatchers.IO) { PhoneCalendar.list(this@CalendarActivity, now, now + 14L * 86_400_000L) }
                phoneError = ""
            } catch (e: Exception) {
                phoneEvents = emptyList()
                phoneError = e.message ?: "Could not read the phone calendar."
            }
            if (!isFinishing) renderNow()
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 701) {
            val ok = grantResults.isNotEmpty() && grantResults.all { it == PackageManager.PERMISSION_GRANTED }
            message = if (ok) "Calendar access allowed. These events are on this phone, no sign-in needed." else "Calendar permission was refused, so Rook cannot read or write the phone calendar."
            loadPhone()
            renderNow()
        }
    }

    override fun renderNow() {
        column.removeAllViews()
        statusCard(message)

        // Phone calendar
        val hasPerms = PhoneCalendar.hasRead(this) && PhoneCalendar.hasWrite(this)
        val pc = card()
        pc.addView(label("On this phone (no sign-in)", 16f, palette.textPrimary, true))
        pc.addView(label("Rook reads and writes the phone's own calendar through Android's Calendar Provider.", 13f, palette.textSecondary).apply { layoutParams = gapTop(4) })
        if (!hasPerms) {
            pc.addView(label("Calendar access is off. Tap below and allow it. Rook needs it only to show and edit events on this phone.", 14f, palette.textOnCard).apply { layoutParams = gapTop(8) })
            val allow = button("Allow calendar access")
            allow.setOnClickListener {
                ActivityCompat.requestPermissions(this, arrayOf(PhoneCalendar.PERM_READ, PhoneCalendar.PERM_WRITE), 701)
            }
            pc.addView(allow, gapTop(10))
        } else {
            if (phoneError.isNotBlank()) pc.addView(label(phoneError, 14f, palette.errorText).apply { layoutParams = gapTop(8) })
            val evs = phoneEvents
            if (evs == null) pc.addView(label("Loading phone calendar…", 14f, palette.textSecondary).apply { layoutParams = gapTop(8) })
            else if (evs.isEmpty()) pc.addView(label("No events in the next 14 days.", 14f, palette.textSecondary).apply { layoutParams = gapTop(8) })
            else {
                for (e in evs.take(12)) {
                    val row = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        background = Ui.gradient(d, palette.stepFill, palette.stepFill, palette.stepStroke, 1f, 12f)
                        setPadding(dp(12), dp(10), dp(12), dp(10))
                        layoutParams = gapTop(8)
                    }
                    row.addView(label(e.title.ifBlank { "(no title)" }, 14.5f, palette.textOnCard, true))
                    row.addView(label(CalendarRules.formatDisplay(e.startMs) + " – " + CalendarRules.formatDisplay(e.endMs) + (if (e.location.isNotBlank()) "\nAt ${e.location}" else ""), 12.5f, palette.textSecondary))
                    val edit = button("Edit", false)
                    val del = dangerButton("Delete")
                    edit.setOnClickListener { startEdit(e, false); renderNow() }
                    del.setOnClickListener {
                        if (working) return@setOnClickListener
                        working = true
                        lifecycleScope.launch {
                            try {
                                val done = withContext(Dispatchers.IO) { PhoneCalendar.delete(this@CalendarActivity, e.id) }
                                message = if (done) "Deleted \"${e.title}\" from the phone calendar." else "That event was already gone."
                            } catch (ex: Exception) {
                                message = ex.message ?: "Could not delete the event."
                            }
                            working = false
                            loadPhone()
                            renderNow()
                        }
                    }
                    row.addView(buttonRow(edit, del))
                    pc.addView(row)
                }
            }
        }
        addCard(pc)

        // Google Calendar
        val gs = GoogleAuth.status(this)
        val gc = card()
        gc.addView(label("Google Calendar (optional sign-in)", 16f, palette.textPrimary, true))
        if (!gs.hasCalendar) {
            gc.addView(label(
                "Google Calendar is not connected yet. Rook asks only for Google Calendar events access here, not Gmail. The phone calendar above works without any sign-in.",
                14f, palette.textSecondary
            ).apply { layoutParams = gapTop(6) })
            if (!gs.configured) {
                gc.addView(label("Add your Google OAuth client first in Tools > Mail > Google sign-in setup. It is the same client for both.", 13.5f, palette.textSecondary).apply { layoutParams = gapTop(8) })
            } else {
                val connect = button(if (gs.connected) "Connect Google Calendar" else "Connect Google")
                connect.setOnClickListener {
                    closeKeyboard()
                    message = "Finish Google sign-in in the browser. This screen updates when you come back."
                    renderNow()
                    lifecycleScope.launch {
                        val r = GoogleAuth.authorize(this@CalendarActivity, if (gs.connected) GoogleScopes.CALENDAR else GoogleScopes.WORKSPACE)
                        message = when (r) {
                            is AuthResult.Ok -> "Connected to Google" + (if (r.email.isNotBlank()) " as ${r.email}" else "") + ". Scopes: " + r.scopes.joinToString(", ") { GoogleScopes.label(it) } + "."
                            is AuthResult.Error -> r.message
                        }
                        renderNow()
                    }
                }
                gc.addView(connect, gapTop(10))
            }
        } else {
            val load = button(if (working) "Loading…" else "Load Google events (next 14 days)")
            load.isEnabled = !working
            load.setOnClickListener {
                working = true
                renderNow()
                lifecycleScope.launch {
                    try {
                        val now = System.currentTimeMillis()
                        googleEvents = GoogleCalendarClient.forContext(this@CalendarActivity).list(now, now + 14L * 86_400_000L, 25)
                        googleLoaded = true
                        message = if (googleEvents.isEmpty()) "No Google Calendar events in the next 14 days." else ""
                    } catch (e: Exception) {
                        googleLoaded = true
                        message = e.message ?: "Could not read Google Calendar."
                    }
                    working = false
                    renderNow()
                }
            }
            gc.addView(load, gapTop(10))
            if (googleLoaded) {
                if (googleEvents.isEmpty()) gc.addView(label("No Google Calendar events in the next 14 days.", 14f, palette.textSecondary).apply { layoutParams = gapTop(8) })
                for (e in googleEvents.take(12)) {
                    val row = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        background = Ui.gradient(d, palette.stepFill, palette.stepFill, palette.stepStroke, 1f, 12f)
                        setPadding(dp(12), dp(10), dp(12), dp(10))
                        layoutParams = gapTop(8)
                    }
                    row.addView(label(e.title.ifBlank { "(no title)" }, 14.5f, palette.textOnCard, true))
                    row.addView(label(CalendarRules.formatDisplay(e.startMs) + " – " + CalendarRules.formatDisplay(e.endMs) + (if (e.location.isNotBlank()) "\nAt ${e.location}" else ""), 12.5f, palette.textSecondary))
                    val edit = button("Edit", false)
                    val del = dangerButton("Delete")
                    edit.setOnClickListener { startEdit(e, true); renderNow() }
                    del.setOnClickListener {
                        if (working) return@setOnClickListener
                        working = true
                        lifecycleScope.launch {
                            try {
                                GoogleCalendarClient.forContext(this@CalendarActivity).delete(e.googleId.ifBlank { e.id.toString() })
                                message = "Deleted \"${e.title}\" from Google Calendar."
                            } catch (ex: Exception) {
                                message = ex.message ?: "Could not delete the Google event."
                            }
                            working = false
                            renderNow()
                        }
                    }
                    row.addView(buttonRow(edit, del))
                    gc.addView(row)
                }
            }
            val disconnect = button("Disconnect Google", false)
            disconnect.setOnClickListener {
                GoogleAuth.disconnect(this)
                googleEvents = emptyList(); googleLoaded = false
                message = "Disconnected Google. The phone calendar still works."
                renderNow()
            }
            gc.addView(disconnect, gapTop(10))
        }
        addCard(gc)

        // Event form
        val form = card()
        val editing = editPhoneId != null || editGoogleId != null
        form.addView(label(if (editing) "Edit event" else "New event", 16f, palette.textPrimary, true))
        val pe = pendingEdit
        titleInput = field("Title", titleInput?.text?.toString() ?: pe?.title.orEmpty())
        startInput = field("Start (YYYY-MM-DD HH:mm)", startInput?.text?.toString() ?: pe?.let { CalendarRules.formatInput(it.startMs) }.orEmpty())
        endInput = field("End (YYYY-MM-DD HH:mm)", endInput?.text?.toString() ?: pe?.let { CalendarRules.formatInput(it.endMs) }.orEmpty())
        locInput = field("Location (optional)", locInput?.text?.toString() ?: pe?.location.orEmpty())
        descInput = field("Description (optional)", descInput?.text?.toString() ?: pe?.description.orEmpty(), multiline = true)
        form.addView(titleInput); form.addView(startInput); form.addView(endInput); form.addView(locInput); form.addView(descInput)
        form.addView(label(
            if (editing) "Saving updates " + (if (editPhoneId != null) "the phone event #${editPhoneId}" else "the Google event") + "."
            else "The new event goes into the phone calendar, or Google Calendar when you tap that button. Google needs it connected above.",
            12.5f, palette.textSecondary
        ).apply { layoutParams = gapTop(8) })
        val savePhone = button(if (editPhoneId != null) "Save phone event" else "Add to phone calendar")
        savePhone.setOnClickListener {
            val (t, s, e, loc, desc, err) = readForm()
            when {
                err != null -> { message = err; renderNow() }
                editGoogleId != null -> { message = "This edit is for the Google event. Tap Add to Google Calendar to save it there."; renderNow() }
                !(PhoneCalendar.hasRead(this) && PhoneCalendar.hasWrite(this)) -> { message = "Allow calendar access first."; renderNow() }
                else -> {
                    closeKeyboard()
                    working = true
                    message = "Saving to the phone calendar…"
                    renderNow()
                    lifecycleScope.launch {
                        try {
                            val id = editPhoneId
                            val r = withContext(Dispatchers.IO) {
                                if (id != null) {
                                    PhoneCalendar.update(this@CalendarActivity, id, t, s!!, e!!, loc, desc)
                                    "Updated \"$t\" in the phone calendar."
                                } else {
                                    val newId = PhoneCalendar.create(this@CalendarActivity, t, s!!, e!!, loc, desc)
                                    "Created \"$t\" in the phone calendar (id $newId): ${CalendarRules.formatDisplay(s)} to ${CalendarRules.formatDisplay(e)}."
                                }
                            }
                            message = r
                            clearForm()
                        } catch (ex: Exception) {
                            message = ex.message ?: "Could not save the event."
                        }
                        working = false
                        loadPhone()
                        renderNow()
                    }
                }
            }
        }
        form.addView(savePhone, gapTop(12))
        val saveGoogle = button(if (editGoogleId != null) "Save Google event" else "Add to Google Calendar", false)
        saveGoogle.isEnabled = !working
        saveGoogle.setOnClickListener {
            val (t, s, e, loc, desc, err) = readForm()
            when {
                err != null -> { message = err; renderNow() }
                editPhoneId != null -> { message = "This edit is for the phone event. Tap Save phone event to save it there."; renderNow() }
                !gs.hasCalendar -> { message = "Connect Google Calendar above first."; renderNow() }
                else -> {
                    closeKeyboard()
                    working = true
                    message = "Saving to Google Calendar…"
                    renderNow()
                    lifecycleScope.launch {
                        try {
                            val g = GoogleCalendarClient.forContext(this@CalendarActivity)
                            val id = editGoogleId
                            if (id != null) {
                                g.update(id, t, s!!, e!!, loc, desc)
                                message = "Updated \"$t\" in Google Calendar."
                            } else {
                                val newId = g.create(t, s!!, e!!, loc, desc)
                                message = "Created \"$t\" in Google Calendar (id $newId)."
                            }
                            clearForm()
                        } catch (ex: Exception) {
                            message = ex.message ?: "Could not save the Google event."
                        }
                        working = false
                        renderNow()
                    }
                }
            }
        }
        form.addView(saveGoogle, gapTop(8))
        if (editing) {
            val cancel = button("Cancel edit", false)
            cancel.setOnClickListener { clearForm(); message = ""; renderNow() }
            form.addView(cancel, gapTop(8))
        }
        if (pendingEdit == null && titleInput?.text.isNullOrEmpty() && startInput?.text.isNullOrEmpty() && endInput?.text.isNullOrEmpty()) {
            val cal = java.util.Calendar.getInstance()
            cal.add(java.util.Calendar.HOUR_OF_DAY, 1)
            cal.set(java.util.Calendar.MINUTE, 0); cal.set(java.util.Calendar.SECOND, 0); cal.set(java.util.Calendar.MILLISECOND, 0)
            val s = cal.timeInMillis
            startInput?.setText(CalendarRules.formatInput(s))
            endInput?.setText(CalendarRules.formatInput(s + 3_600_000L))
        }
        addCard(form)
    }

    private data class FormData(val title: String, val start: Long?, val end: Long?, val loc: String, val desc: String, val err: String?)

    private fun readForm(): FormData {
        val t = titleInput?.text?.toString()?.trim().orEmpty()
        val sRaw = startInput?.text?.toString()?.trim().orEmpty()
        val eRaw = endInput?.text?.toString()?.trim().orEmpty()
        val s = CalendarRules.parseDateTime(sRaw)
        val e = CalendarRules.parseDateTime(eRaw)
        val err = CalendarRules.validate(t, s, e, sRaw, eRaw)
        return FormData(t, s, e, locInput?.text?.toString()?.trim().orEmpty(), descInput?.text?.toString()?.trim().orEmpty(), err)
    }

    private fun startEdit(e: CalEvent, google: Boolean) {
        titleInput = null; startInput = null; endInput = null; locInput = null; descInput = null
        editPhoneId = if (google) null else e.id
        editGoogleId = if (google) e.googleId.ifBlank { e.id.toString() } else null
        pendingEdit = e
    }

    private var pendingEdit: CalEvent? = null

    private fun clearForm() {
        editPhoneId = null; editGoogleId = null; pendingEdit = null
        titleInput = null; startInput = null; endInput = null; locInput = null; descInput = null
    }

}

// =====================================================================================
// Contacts & SMS
// =====================================================================================
class ContactsActivity : RookScreen("Contacts & SMS") {
    private var searchInput: EditText? = null
    private var toInput: EditText? = null
    private var msgInput: EditText? = null
    private var shareInput: EditText? = null
    private var contacts: List<Contact> = emptyList()
    private var searched = false
    private var recent: List<SmsItem>? = null
    private var pendingSend: Triple<String, String, String>? = null
    private var working = false

    override fun onCreateScreen() {
        renderNow()
    }

    override fun onResume() {
        super.onResume()
        if (created && !working) renderNow()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        val ok = grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED
        message = when (requestCode) {
            801 -> if (ok) "Contacts access allowed. Search for a contact below." else "Contacts permission was refused. Rook cannot search contacts without it."
            802 -> if (ok) "SMS permission allowed. Rook still shows the exact message and waits for your tap before sending." else "SMS permission was refused. You can still open your messaging app with the message ready."
            803 -> if (ok) "SMS read access allowed." else "SMS read permission was refused."
            else -> message
        }
        if (requestCode == 803 && ok) loadRecent()
        renderNow()
    }

    private fun loadRecent() {
        lifecycleScope.launch {
            try {
                recent = withContext(Dispatchers.IO) { ContactsRepository.recentSms(this@ContactsActivity, 10) }
            } catch (e: Exception) {
                recent = emptyList()
                message = e.message ?: "Could not read recent SMS."
            }
            if (!isFinishing) renderNow()
        }
    }

    override fun renderNow() {
        column.removeAllViews()
        statusCard(message)
        val hasContacts = ContactsRepository.hasPermission(this, ContactsRepository.PERM_CONTACTS)
        val hasSend = ContactsRepository.hasPermission(this, ContactsRepository.PERM_SEND_SMS)
        val hasRead = ContactsRepository.hasPermission(this, ContactsRepository.PERM_READ_SMS)

        val perm = card()
        perm.addView(label("Permissions (asked only when you use them)", 15f, palette.textPrimary, true))
        perm.addView(label("Rook asks for each permission only when you tap its button. It uses contacts to find a number, SMS to send only after you confirm the exact text, and SMS read only to show your latest messages here.", 13f, palette.textSecondary).apply { layoutParams = gapTop(4) })
        val pRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; layoutParams = gapTop(10) }
        val bContacts = button(if (hasContacts) "Contacts: on" else "Allow contacts", !hasContacts)
        bContacts.isEnabled = !hasContacts
        bContacts.setOnClickListener { ActivityCompat.requestPermissions(this, arrayOf(ContactsRepository.PERM_CONTACTS), 801) }
        val bSms = button(if (hasSend) "SMS: on" else "Allow SMS", !hasSend)
        bSms.isEnabled = !hasSend
        bSms.setOnClickListener { ActivityCompat.requestPermissions(this, arrayOf(ContactsRepository.PERM_SEND_SMS), 802) }
        val bRead = button(if (hasRead) "SMS read: on" else "Allow SMS read", !hasRead)
        bRead.isEnabled = !hasRead
        bRead.setOnClickListener { ActivityCompat.requestPermissions(this, arrayOf(ContactsRepository.PERM_READ_SMS), 803) }
        pRow.addView(bContacts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        pRow.addView(bSms, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(6) })
        pRow.addView(bRead, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(6) })
        perm.addView(pRow)
        addCard(perm)

        // Search contacts
        if (hasContacts) {
            val sc = card()
            sc.addView(label("Find a contact", 15f, palette.textPrimary, true))
            searchInput = field("Name or number", searchInput?.text?.toString().orEmpty())
            sc.addView(searchInput)
            val find = button(if (working) "Searching…" else "Search contacts")
            find.isEnabled = !working
            find.setOnClickListener {
                val q = searchInput?.text?.toString()?.trim().orEmpty()
                closeKeyboard()
                working = true
                renderNow()
                lifecycleScope.launch {
                    try {
                        contacts = withContext(Dispatchers.IO) { ContactsRepository.search(this@ContactsActivity, q, 15) }
                        searched = true
                        message = if (contacts.isEmpty()) "No contacts matched \"$q\"." else "${contacts.size} contact(s). Tap Use to put a number in the To field."
                    } catch (e: Exception) {
                        contacts = emptyList(); searched = true
                        message = e.message ?: "Could not search contacts."
                    }
                    working = false
                    renderNow()
                }
            }
            sc.addView(find)
            if (searched && contacts.isEmpty()) sc.addView(label("No contacts matched.", 14f, palette.textSecondary).apply { layoutParams = gapTop(8) })
            for (c in contacts) {
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = Ui.gradient(d, palette.stepFill, palette.stepFill, palette.stepStroke, 1f, 12f)
                    setPadding(dp(12), dp(8), dp(10), dp(8))
                    layoutParams = gapTop(8)
                }
                val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                col.addView(label(c.name, 14.5f, palette.textOnCard, true))
                col.addView(label(c.number, 12.5f, palette.textSecondary))
                row.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                val use = button("Use", false)
                use.setOnClickListener {
                    toInput?.setText(c.number)
                    pendingSend = null
                    message = "Recipient set to ${c.name} (${c.number}). Write the message below."
                    renderNow()
                }
                row.addView(use, LinearLayout.LayoutParams(dp(72), ViewGroup.LayoutParams.WRAP_CONTENT))
                sc.addView(row)
            }
            addCard(sc)
        }

        // Compose SMS
        val sms = card()
        sms.addView(label("Text message", 15f, palette.textPrimary, true))
        toInput = field("To (phone number, or use Find a contact)", toInput?.text?.toString().orEmpty())
        msgInput = field("Message", msgInput?.text?.toString().orEmpty(), multiline = true)
        sms.addView(toInput); sms.addView(msgInput)
        val review = button("Review message")
        review.setOnClickListener {
            val to = toInput?.text?.toString()?.trim().orEmpty()
            val msg = msgInput?.text?.toString()?.trim().orEmpty()
            val bad = ContactsRules.validateMessage(to, msg)
            if (bad != null) {
                message = bad
            } else {
                val name = contacts.firstOrNull { it.number == to }?.name.orEmpty()
                pendingSend = Triple(name, to, msg)
                message = ""
            }
            closeKeyboard()
            renderNow()
        }
        val openApp = button("Open in SMS app", false)
        openApp.setOnClickListener {
            val to = toInput?.text?.toString()?.trim().orEmpty()
            val msg = msgInput?.text?.toString()?.trim().orEmpty()
            val bad = ContactsRules.validateMessage(to, msg)
            if (bad != null) {
                message = bad
            } else {
                closeKeyboard()
                message = AppOpener.openSmsDraft(this, to, msg) + " Rook cannot press send in another app."
            }
            renderNow()
        }
        sms.addView(buttonRow(review, openApp))
        pendingSend?.let { (name, to, msg) ->
            sms.addView(label("Exact message to send", 13f, palette.textSecondary, true).apply { layoutParams = gapTop(14) })
            val box = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = Ui.gradient(d, palette.stepFill, palette.stepFill, palette.stepStroke, 1f, 12f)
                setPadding(dp(12), dp(10), dp(12), dp(10))
                layoutParams = gapTop(6)
            }
            box.addView(label(ContactsRules.confirmationText(name, to, msg), 14f, palette.textOnCard))
            sms.addView(box)
            val send = button("Send SMS")
            send.isEnabled = !working
            send.setOnClickListener {
                closeKeyboard()
                working = true
                renderNow()
                lifecycleScope.launch {
                    try {
                        message = withContext(Dispatchers.IO) { ContactsRepository.sendSms(this@ContactsActivity, to, msg) }
                        pendingSend = null
                    } catch (e: Exception) {
                        message = e.message ?: "Could not send the SMS."
                    }
                    working = false
                    renderNow()
                }
            }
            val cancel = button("Cancel", false)
            cancel.setOnClickListener { pendingSend = null; message = "Not sent. The message was cancelled."; renderNow() }
            sms.addView(buttonRow(send, cancel))
        }
        if (!hasSend) sms.addView(label("SMS permission is not allowed yet. Tap Allow SMS above to send from Rook; otherwise use Open in SMS app and press send there.", 12.5f, palette.textSecondary).apply { layoutParams = gapTop(8) })
        addCard(sms)

        // Other messaging apps
        val other = card()
        other.addView(label("Other messaging apps", 15f, palette.textPrimary, true))
        other.addView(label("Apps like WhatsApp, Signal or Telegram have no public API Rook can reach. Rook opens the Android share sheet with your message ready, and you pick the app and press send there.", 13f, palette.textSecondary).apply { layoutParams = gapTop(4) })
        shareInput = field("Message to share", shareInput?.text?.toString().orEmpty(), multiline = true)
        other.addView(shareInput)
        val share = button("Share with another app", false)
        share.setOnClickListener {
            val text = shareInput?.text?.toString()?.trim().orEmpty()
            if (text.isEmpty()) message = "Write a message to share first."
            else {
                closeKeyboard()
                message = AppOpener.shareText(this, text)
            }
            renderNow()
        }
        other.addView(share, gapTop(10))
        addCard(other)

        // Recent SMS
        val rec = card()
        rec.addView(label("Recent SMS", 15f, palette.textPrimary, true))
        if (!hasRead) {
            rec.addView(label("Allow SMS read above to show your latest messages. Rook never uploads them; they are only shown here.", 13f, palette.textSecondary).apply { layoutParams = gapTop(4) })
        } else {
            val list = recent ?: emptyList()
            if (list.isEmpty()) rec.addView(label(if (recent == null) "Loading…" else "No messages found.", 13.5f, palette.textSecondary).apply { layoutParams = gapTop(6) })
            for (m in list) {
                rec.addView(label("${m.address} · ${ContactRulesTime.format(m.dateMs)}\n${m.body.take(180)}", 13f, palette.textOnCard).apply { layoutParams = gapTop(8) })
            }
        }
        addCard(rec)
    }
}

object ContactRulesTime {
    fun format(ms: Long): String = java.text.SimpleDateFormat("MMM d, HH:mm", java.util.Locale.US).format(java.util.Date(ms))
}

// =====================================================================================
// Tasks (background automation)
// =====================================================================================
class TasksActivity : RookScreen("Tasks") {
    private var titleInput: EditText? = null
    private var sourceInput: EditText? = null
    private var instructionInput: EditText? = null
    private var everyInput: EditText? = null
    private var kind = AutomationKind.PAGE
    private var expanded: Long = -1L
    private var working = false
    private var db: MemoryDb? = null

    override fun onCreateScreen() {
        renderNow()
    }

    override fun onResume() {
        super.onResume()
        if (created) renderNow()
    }

    override fun renderNow() {
        column.removeAllViews()
        statusCard(message)
        if (mode == Mode.ABLITERATED) {
            val c = card()
            c.addView(label("Tasks are off in Abliterated mode", 16f, palette.textPrimary, true))
            c.addView(label("Abliterated mode never creates or writes background tasks. Switch to Normal mode to use Tasks. Your existing tasks are kept.", 14f, palette.textSecondary).apply { layoutParams = gapTop(6) })
            addCard(c)
            return
        }
        val store = db ?: MemoryDb(this).also { db = it }
        JobApp.context = applicationContext

        val form = card()
        form.addView(label("New task", 16f, palette.textPrimary, true))
        form.addView(label("Rook runs three chained steps each time: 1) gather the source, 2) compare with the last snapshot and ask the model for a short result, 3) notify you. Minimum repeat is 15 minutes. Runs need a network connection and the built-in model key.", 13f, palette.textSecondary).apply { layoutParams = gapTop(4) })
        val kindRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; layoutParams = gapTop(10) }
        val bPage = button("Web page", kind == AutomationKind.PAGE)
        val bMail = button("Gmail search", kind == AutomationKind.GMAIL)
        bPage.setOnClickListener { kind = AutomationKind.PAGE; renderNow() }
        bMail.setOnClickListener { kind = AutomationKind.GMAIL; renderNow() }
        kindRow.addView(bPage, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        kindRow.addView(bMail, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(8) })
        form.addView(kindRow)
        titleInput = field("Title, for example Watch example.com", titleInput?.text?.toString().orEmpty())
        sourceInput = field(
            if (kind == AutomationKind.GMAIL) "Gmail search, for example from:alerts@example.com newer_than:1d" else "Web page address (https://…)",
            sourceInput?.text?.toString().orEmpty()
        )
        instructionInput = field("What to report or watch for", instructionInput?.text?.toString().orEmpty(), multiline = true)
        everyInput = field("Repeat every N minutes (15 or more)", everyInput?.text?.toString().orEmpty().ifEmpty { "60" }, numeric = true)
        form.addView(titleInput); form.addView(sourceInput); form.addView(instructionInput); form.addView(everyInput)
        val create = button(if (working) "Working…" else "Create task")
        create.isEnabled = !working
        create.setOnClickListener {
            val title = titleInput?.text?.toString()?.trim().orEmpty()
            val source = sourceInput?.text?.toString()?.trim().orEmpty()
            val instruction = instructionInput?.text?.toString()?.trim().orEmpty()
            val every = everyInput?.text?.toString()?.trim()?.toLongOrNull() ?: 0L
            val err = AutomationRules.validate(title, kind, source, instruction, every)
            if (err != null) {
                message = err
                renderNow()
            } else if (kind == AutomationKind.GMAIL && !GoogleAuth.status(this).hasGmail) {
                message = "Gmail is not connected yet. Open Tools > Mail and connect Google first, or pick Web page as the source."
                renderNow()
            } else {
                closeKeyboard()
                val r = AutomationScheduler.create(this, title, kind, source, instruction, every)
                message = r.message
                if (r.ok) {
                    titleInput = null; sourceInput = null; instructionInput = null; everyInput = null
                }
                renderNow()
            }
        }
        form.addView(create, gapTop(12))
        addCard(form)

        val tasks = store.automations()
        if (tasks.isEmpty()) {
            val c = card()
            c.addView(label("No tasks yet", 15f, palette.textPrimary, true))
            c.addView(label("Make one above, or ask Rook in chat: \"every hour check https://example.com and tell me if the title changed\".", 13.5f, palette.textSecondary).apply { layoutParams = gapTop(6) })
            addCard(c)
            return
        }
        column.addView(label("Your tasks", 15f, palette.textPrimary, true).apply { layoutParams = gapTop(16) })
        for (t in tasks) {
            val c = card()
            val titleRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            titleRow.addView(label(t.title, 15.5f, palette.textPrimary, true), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            titleRow.addView(label(if (t.state == AutomationState.ACTIVE) "Active" else "Paused", 12.5f, if (t.state == AutomationState.ACTIVE) palette.successText else palette.textSecondary, true))
            c.addView(titleRow)
            c.addView(label("#${t.id} · ${AutomationKind.label(t.kind)} · ${AutomationRules.scheduleLabel(t)}\nSource: ${t.source.take(120)}\nNext run: ${AutomationRules.timeLabel(t.nextRunAt)}", 12.5f, palette.textSecondary).apply { layoutParams = gapTop(4) })
            val lastLine = "Last run: ${AutomationRules.timeLabel(t.lastRunAt)}" + if (t.lastStatus.isNotBlank()) " [${AutomationRunStatus.label(t.lastStatus)}]" else ""
            c.addView(label(lastLine, 13f, palette.textOnCard).apply { layoutParams = gapTop(8) })
            if (t.lastResult.isNotBlank()) c.addView(label(t.lastResult.take(1200), 13.5f, palette.textOnCard).apply { layoutParams = gapTop(4) })

            val run = button(if (working) "…" else "Run now")
            run.isEnabled = !working
            val pause = button(if (t.state == AutomationState.ACTIVE) "Pause" else "Resume", false)
            run.setOnClickListener {
                if (working) return@setOnClickListener
                val r = AutomationScheduler.runNow(this, t.id)
                message = r
                renderNow()
            }
            pause.setOnClickListener {
                message = if (t.state == AutomationState.ACTIVE) AutomationScheduler.pause(this, t.id) else AutomationScheduler.resume(this, t.id)
                renderNow()
            }
            c.addView(buttonRow(run, pause))
            val hist = button(if (expanded == t.id) "Hide history" else "History", false)
            val del = dangerButton("Delete")
            hist.setOnClickListener { expanded = if (expanded == t.id) -1L else t.id; renderNow() }
            del.setOnClickListener {
                message = AutomationScheduler.delete(this, t.id)
                if (expanded == t.id) expanded = -1L
                renderNow()
            }
            c.addView(buttonRow(hist, del))
            if (expanded == t.id) {
                val runs = store.automationRuns(t.id, 8)
                c.addView(label("Run history", 13f, palette.textSecondary, true).apply { layoutParams = gapTop(12) })
                if (runs.isEmpty()) c.addView(label("Nothing has run yet. Tap Run now to start the first run.", 13f, palette.textSecondary).apply { layoutParams = gapTop(4) })
                for (r in runs) {
                    val whenAt = AutomationRules.timeLabel(if (r.finishedAt > 0) r.finishedAt else r.startedAt)
                    val steps = if (r.steps.isNotBlank()) "\nSteps: ${r.steps}" else ""
                    val result = if (r.result.isNotBlank()) "\n${r.result.take(600)}" else ""
                    c.addView(label("$whenAt · ${AutomationRunStatus.label(r.status)}$steps$result", 13f, palette.textOnCard).apply { layoutParams = gapTop(8) })
                }
            }
            addCard(c)
        }
    }
}

// =====================================================================================
// Shortcuts
// =====================================================================================
class ShortcutsActivity : RookScreen("Shortcuts") {
    private var spotifyInput: EditText? = null
    private var mapsInput: EditText? = null
    private var noteInput: EditText? = null

    override fun onCreateScreen() {
        renderNow()
    }

    override fun renderNow() {
        column.removeAllViews()
        statusCard(message)
        column.addView(label("Spotify, Google Maps and most notes apps have no public API Rook can call here. Rook uses deep links and Android intents: it opens the app with your search or message ready. If an app is not installed, Rook says so plainly.", 13.5f, palette.textSecondary))

        // Spotify
        val sp = card()
        val spotifyInstalled = AppOpener.isInstalled(this, IntentRules.spotifyPackage())
        sp.addView(label("Spotify", 16f, palette.textPrimary, true))
        sp.addView(label(if (spotifyInstalled) "Installed. Deep link: spotify:search:…" else "Spotify is not installed on this phone, so the deep link cannot open. Install Spotify to use it.", 13f, palette.textSecondary).apply { layoutParams = gapTop(4) })
        spotifyInput = field("Song, artist or playlist to search", spotifyInput?.text?.toString().orEmpty())
        sp.addView(spotifyInput)
        val spSearch = button("Open Spotify search")
        spSearch.setOnClickListener {
            val q = spotifyInput?.text?.toString()?.trim().orEmpty()
            closeKeyboard()
            message = if (!spotifyInstalled) "Spotify is not installed, so Rook could not open it." else "Spotify: " + AppOpener.openUri(this, IntentRules.spotifyUri("search", q), null)
            renderNow()
        }
        val spOpen = button("Open Spotify", false)
        spOpen.setOnClickListener {
            closeKeyboard()
            message = if (!spotifyInstalled) "Spotify is not installed, so Rook could not open it." else "Spotify: " + AppOpener.openUri(this, IntentRules.spotifyUri("open"), null)
            renderNow()
        }
        sp.addView(buttonRow(spSearch, spOpen))
        addCard(sp)

        // Maps
        val mp = card()
        val mapsInstalled = AppOpener.isInstalled(this, IntentRules.mapsPackage())
        mp.addView(label("Google Maps", 16f, palette.textPrimary, true))
        mp.addView(label(if (mapsInstalled) "Installed. Deep link: geo: for search, google.navigation: for directions." else "Google Maps is not installed. Rook falls back to the geo: link in the browser when it can.", 13f, palette.textSecondary).apply { layoutParams = gapTop(4) })
        mapsInput = field("Place or address", mapsInput?.text?.toString().orEmpty())
        mp.addView(mapsInput)
        val mSearch = button("Find on Maps")
        mSearch.setOnClickListener {
            val q = mapsInput?.text?.toString()?.trim().orEmpty()
            if (q.isEmpty()) message = "Type a place or address first." else {
                closeKeyboard()
                message = "Maps: " + AppOpener.openUri(this, IntentRules.mapsUri("search", q), null)
            }
            renderNow()
        }
        val mNav = button("Directions", false)
        mNav.setOnClickListener {
            val q = mapsInput?.text?.toString()?.trim().orEmpty()
            if (q.isEmpty()) message = "Type a place or address first." else {
                closeKeyboard()
                message = "Maps: " + AppOpener.openUri(this, IntentRules.mapsUri("navigate", q), null)
            }
            renderNow()
        }
        mp.addView(buttonRow(mSearch, mNav))
        addCard(mp)

        // Notes
        val nt = card()
        val notesLabel = AppOpener.notesAppLabel(this)
        nt.addView(label("Notes app", 16f, palette.textPrimary, true))
        nt.addView(label(
            if (notesLabel != null) "Rook sends a CREATE_NOTE intent. Default notes app: $notesLabel. You must tap save in that app."
            else "No notes app answered the CREATE_NOTE intent on this phone. You can use Rook's own notes, or share the text with another app.",
            13f, palette.textSecondary
        ).apply { layoutParams = gapTop(4) })
        noteInput = field("Note text", noteInput?.text?.toString().orEmpty(), multiline = true)
        nt.addView(noteInput)
        val noteBtn = button("New note in notes app")
        noteBtn.setOnClickListener {
            val text = noteInput?.text?.toString()?.trim().orEmpty()
            if (text.isEmpty()) message = "Write the note text first." else {
                closeKeyboard()
                message = AppOpener.newNote(this, text)
            }
            renderNow()
        }
        nt.addView(noteBtn, gapTop(10))
        addCard(nt)

        // Phone-wide quick actions
        val qa = card()
        qa.addView(label("Quick actions from the home screen", 16f, palette.textPrimary, true))
        qa.addView(label("Rook adds two launcher shortcuts. Long-press the Rook icon on your home screen, pick Shortcuts, then tap Tasks or Tools. Static launcher shortcuts work on most phones; if your launcher does not show them, open Tools > Tasks inside Rook.", 13f, palette.textSecondary).apply { layoutParams = gapTop(4) })
        val openTasks = button("Open Tasks now")
        openTasks.setOnClickListener { startActivity(Intent(this, TasksActivity::class.java).putExtra("mode", mode.name)) }
        val openTools = button("Open Tools hub", false)
        openTools.setOnClickListener { startActivity(Intent(this, ToolsActivity::class.java).putExtra("mode", mode.name)) }
        qa.addView(buttonRow(openTasks, openTools))
        addCard(qa)
    }
}
