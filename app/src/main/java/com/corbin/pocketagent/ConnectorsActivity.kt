package com.corbin.pocketagent

import android.content.Intent
import android.net.Uri
import android.text.method.LinkMovementMethod
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Connectors screen: GitHub one-tap device flow, Google status, Notion/Slack status, custom MCP server, payment limit. */
class ConnectorsActivity : RookScreen("Connectors") {
    private lateinit var connector: GitHubConnector
    private var pollJob: Job? = null
    private var mcpResult: String = ""
    private var mcpBusy: Boolean = false
    private var githubNote: String = ""

    override fun onCreateScreen() {
        val store = PrefsGitHubStore(this)
        GitHubSession.store = store
        McpStore.prefs = McpPrefs(this)
        connector = GitHubConnector(GitHubDeviceFlow(), store, waitStore = PrefsGitHubWait(this))
        renderNow()
        if (intent.getBooleanExtra("connect", false) && connector.state !is GitHubState.Waiting) {
            beginFlow()
        }
    }

    private var watchJob: Job? = null

    override fun onResume() {
        super.onResume()
        if (created) {
            connector.reload()
            renderNow()
            scheduleResumePoll()
        }
    }

    /** Resume polling at once when the app comes back to the front. */
    private fun scheduleResumePoll() {
        val s = connector.state
        if (s is GitHubState.Waiting) {
            GitHubPollWorker.schedule(this, 0L)
            watchWaiting()
        }
    }

    private fun watchWaiting() {
        watchJob?.cancel()
        watchJob = lifecycleScope.launch {
            while (true) {
                delay(1000L)
                val before = connector.state
                val now = connector.reload()
                if (now !is GitHubState.Waiting || now.code.userCode != (before as? GitHubState.Waiting)?.code?.userCode) {
                    if (now is GitHubState.Connected && now.login.isBlank()) {
                        val token = connector.token()
                        if (token != null) {
                            val (login, scopes) = withContext(Dispatchers.IO) { try { GitHubClient(token).me() } catch (e: Exception) { "" to emptyList() } }
                            if (login.isNotBlank()) connector.applyIdentity(login, scopes)
                        }
                    }
                    renderNow()
                    break
                }
            }
        }
    }

    override fun onDestroy() {
        pollJob?.cancel()
        watchJob?.cancel()
        super.onDestroy()
    }

    override fun renderNow() {
        column.removeAllViews()
        renderGitHub()
        renderGoogle()
        renderNotBuilt()
        renderMcp()
        renderPayment()
    }

    private fun renderGitHub() {
        val c = card()
        c.addView(label("GitHub", 17f, palette.textPrimary, true))
        when (val s = connector.state) {
            is GitHubState.Connected -> {
                val who = s.login.ifBlank { "your GitHub account" }
                c.addView(label("Connected as $who.", 14f, palette.textOnCard).apply { setPadding(0, dp(6), 0, 0) })
                if (s.missingScopes.isNotEmpty()) {
                    val names = s.missingScopes.joinToString(" and ")
                    c.addView(label("This token is missing the $names permission. Keep using Rook, or tap Reconnect to grant it.", 13f, palette.errorText).apply { setPadding(0, dp(4), 0, 8) })
                    val rec = button("Reconnect GitHub", true)
                    rec.setOnClickListener { githubNote = ""; beginFlow() }
                    c.addView(rec, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                }
                c.addView(label("Rook can list your repos, read files, issues and pull requests. Comments, new issues and closing issues need your approval card.", 13f, palette.textSecondary).apply { setPadding(0, dp(4), 0, 8) })
                val dis = button("Disconnect", false)
                dis.setOnClickListener {
                    pollJob?.cancel()
                    connector.disconnect()
                    githubNote = "GitHub disconnected."
                    renderNow()
                }
                c.addView(dis, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            }
            is GitHubState.Waiting -> {
                val code = s.code
                c.addView(label("Open github.com/login/device in your browser and enter this code:", 14f, palette.textSecondary).apply { setPadding(0, dp(6), 0, 0) })
                val codeView = label(code.userCode, 30f, palette.accentTop, true).apply {
                    gravity = Gravity.CENTER
                    setTextIsSelectable(true)
                    setPadding(0, dp(10), 0, dp(10))
                }
                c.addView(codeView)
                c.addView(label("Waiting for GitHub to confirm. The code expires in " + (code.expiresIn / 60) + " minutes.", 13f, palette.textSecondary))
                val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                val open = button("Open GitHub", true)
                open.setOnClickListener { openBrowser(code.verificationUri) }
                val copy = button("Copy code", false)
                copy.setOnClickListener {
                    val cm = getSystemService(android.content.ClipboardManager::class.java)
                    cm?.setPrimaryClip(android.content.ClipData.newPlainText("GitHub code", code.userCode))
                    githubNote = "Code copied."
                    renderNow()
                }
                row.addView(open, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                row.addView(copy, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(8) })
                c.addView(row, gapTop(10))
                val row2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                val fresh = button("Get a new code", false)
                fresh.setOnClickListener {
                    GitHubPollWorker.schedule(this, 100_000_000L)
                    beginFlow()
                }
                val cancel = button("Cancel", false)
                cancel.setOnClickListener {
                    connector.disconnect()
                    pollJob?.cancel(); watchJob?.cancel()
                    GitHubPollWorker.cancel(this)
                    githubNote = "Waiting for GitHub cancelled."
                    renderNow()
                }
                row2.addView(cancel, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                row2.addView(fresh, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(8) })
                c.addView(row2, gapTop(8))
            }
            is GitHubState.Failed -> {
                c.addView(label(s.reason, 14f, palette.errorText).apply { setPadding(0, dp(6), 0, 0) })
                c.addView(label("Tap Connect GitHub to get a new code. Rook never asks you to make or paste a token.", 13f, palette.textSecondary).apply { setPadding(0, dp(4), 0, 8) })
                connectButton(c)
            }
            GitHubState.Disconnected -> {
                c.addView(label("Tap Connect GitHub. Rook shows a code, opens github.com/login/device in your browser, and saves the token in the app's private storage. No token to paste, no client secret.", 14f, palette.textSecondary).apply { setPadding(0, dp(6), 0, 0) })
                connectButton(c)
            }
        }
        if (githubNote.isNotBlank()) {
            c.addView(label(githubNote, 13f, palette.textSecondary).apply { setPadding(0, dp(8), 0, 0) })
        }
        addCard(c)
    }

    private fun connectButton(c: LinearLayout) {
        val b = button("Tap to connect GitHub", true)
        b.setOnClickListener {
            githubNote = ""
            beginFlow()
        }
        c.addView(b, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) })
    }

    private fun beginFlow() {
        githubNote = ""
        githubNote = "Asking GitHub for a code..."
        renderNow()
        lifecycleScope.launch {
            val s = withContext(Dispatchers.IO) { connector.start() }
            githubNote = ""
            if (s is GitHubState.Waiting) {
                renderNow()
                openBrowser(s.code.verificationUri)
                GitHubPollWorker.schedule(this@ConnectorsActivity, s.code.interval * 1000L)
                watchWaiting()
            } else {
                renderNow()
            }
        }
    }

    private fun startPolling(code: DeviceCode) {
        pollJob?.cancel()
        pollJob = lifecycleScope.launch {
            while (connector.state is GitHubState.Waiting) {
                delay(code.interval * 1000L)
                val s = withContext(Dispatchers.IO) { connector.pollOnce() }
                if (s !is GitHubState.Waiting) {
                    if (s is GitHubState.Connected) {
                        val token = connector.token()
                        if (token != null) {
                            val login = withContext(Dispatchers.IO) { try { GitHubClient(token).whoAmI() } catch (e: Exception) { "" } }
                            if (login.isNotBlank()) connector.setLogin(login)
                        }
                    }
                    renderNow()
                    break
                }
            }
        }
    }

    private fun renderGoogle() {
        val c = card()
        c.addView(label("Google", 17f, palette.textPrimary, true))
        val st = GoogleAuth.status(this)
        if (!st.configured) {
            c.addView(label("Google is not connected. Rook needs one Google OAuth client (Desktop app type) in Settings > Google sign-in. Mail, Calendar and Drive use one sign-in.", 14f, palette.textSecondary).apply { setPadding(0, dp(6), 0, 0) })
        } else if (!st.connected) {
            c.addView(label("Google is not connected. One consent asks for mail read/send/draft, Calendar events and Drive together.", 14f, palette.textSecondary).apply { setPadding(0, dp(6), 0, 0) })
            val b = button("Connect Google", true)
            b.setOnClickListener {
                githubNote = ""
                lifecycleScope.launch {
                    val r = GoogleAuth.authorize(this@ConnectorsActivity, GoogleScopes.WORKSPACE)
                    githubNote = when (r) {
                        is AuthResult.Ok -> "Connected to Google" + (if (r.email.isNotBlank()) " as ${r.email}" else "") + ". Mail, Calendar and Drive now use this one account."
                        is AuthResult.Error -> r.message
                    }
                    renderNow()
                }
            }
            c.addView(b, gapTop(10))
        } else {
            val who = st.email.ifBlank { "your Google account" }
            c.addView(label("Signed in as $who. Mail, Calendar and Drive all use this one account.", 14f, palette.textOnCard).apply { setPadding(0, dp(6), 0, 0) })
            val missing = ArrayList<String>()
            if (!st.hasGmail) missing.add("mail")
            if (!st.hasCalendar) missing.add("Calendar")
            if (!st.hasDrive) missing.add("Drive")
            if (missing.isNotEmpty()) c.addView(label("Missing permission for ${missing.joinToString(", ")}. Tap Reconnect to ask for the missing access.", 13f, palette.errorText).apply { setPadding(0, dp(4), 0, 0) })
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            val reconnect = button(if (missing.isEmpty()) "Reconnect" else "Reconnect for ${missing.joinToString(", ")}", true)
            reconnect.setOnClickListener {
                val add = ArrayList<String>()
                if (!st.hasGmail) add.addAll(GoogleScopes.GMAIL)
                if (!st.hasCalendar) add.addAll(GoogleScopes.CALENDAR)
                if (!st.hasDrive) add.addAll(GoogleScopes.DRIVE_SCOPES)
                lifecycleScope.launch {
                    val r = GoogleAuth.authorize(this@ConnectorsActivity, add.ifEmpty { GoogleScopes.WORKSPACE })
                    githubNote = when (r) {
                        is AuthResult.Ok -> "Connected to Google" + (if (r.email.isNotBlank()) " as ${r.email}" else "") + "."
                        is AuthResult.Error -> r.message
                    }
                    renderNow()
                }
            }
            val disc = button("Disconnect", false)
            disc.setOnClickListener { GoogleAuth.disconnect(this); githubNote = "Disconnected Google. Mail, Calendar and Drive are off."; renderNow() }
            row.addView(reconnect, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(disc, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(8) })
            c.addView(row, gapTop(10))
            if (missing.isNotEmpty()) c.addView(label("Current permissions: " + st.scopes.split(" ").filter { it.isNotBlank() }.joinToString(", ") { GoogleScopes.label(it) }, 12.5f, palette.textSecondary).apply { setPadding(0, dp(4), 0, 0) })
        }
        addCard(c)
    }

    private fun renderNotBuilt() {
        val c = card()
        c.addView(label("Notion and Slack", 17f, palette.textPrimary, true))
        c.addView(label(ApprovalRules.NOT_BUILT_LINE + " Each one needs his own app sign-up or a token from him, which breaks the no-setup rule. They are listed in the README as not built.", 14f, palette.textSecondary).apply { setPadding(0, dp(6), 0, 0) })
        addCard(c)
    }

    private fun renderMcp() {
        val c = card()
        c.addView(label("Custom MCP server", 17f, palette.textPrimary, true))
        c.addView(label("Add one remote MCP server. Paste its URL and any headers it needs (one Name: Value per line). Rook lists its tools. Tool calls that write go through the approval card.", 14f, palette.textSecondary).apply { setPadding(0, dp(6), 0, 0) })
        val cfg = McpStore.config()
        val url = field("Server URL (https://...)", cfg.url)
        val headers = field("Headers (Name: Value per line)", cfg.headers, multiline = true)
        c.addView(url)
        c.addView(headers)
        val save = button("Save server", true)
        val list = button("List tools", false)
        save.setOnClickListener {
            val u = url.text.toString().trim()
            if (u.isEmpty()) {
                mcpResult = "Enter the server URL first."
                renderNow()
                return@setOnClickListener
            }
            McpStore.prefs?.save(u, headers.text.toString())
            mcpResult = "Saved MCP server."
            renderNow()
        }
        list.setOnClickListener {
            val u = url.text.toString().trim()
            if (u.isEmpty()) {
                mcpResult = "Enter the server URL first."
                renderNow()
                return@setOnClickListener
            }
            McpStore.prefs?.save(u, headers.text.toString())
            mcpBusy = true
            mcpResult = "Asking the server for its tools..."
            renderNow()
            lifecycleScope.launch {
                val res = withContext(Dispatchers.IO) {
                    try {
                        McpClient(u, McpRules.parseHeaders(headers.text.toString())).listTools()
                    } catch (e: Exception) {
                        McpClient.Result(false, e.message ?: "Could not reach the server.")
                    }
                }
                mcpBusy = false
                mcpResult = res.text
                renderNow()
            }
        }
        c.addView(buttonRow(save, list))
        if (McpStore.config().url.isNotBlank()) {
            c.addView(label("Saved server: " + McpStore.config().url, 12.5f, palette.textSecondary).apply { setPadding(0, dp(8), 0, 0) })
        }
        if (mcpResult.isNotBlank()) {
            c.addView(label(mcpResult, 13.5f, if (mcpResult.startsWith("No ") || mcpResult.startsWith("Saved")) palette.textOnCard else palette.textOnCard).apply {
                setPadding(0, dp(8), 0, 0)
                setTextIsSelectable(true)
            })
        }
        addCard(c)
    }

    private fun renderPayment() {
        val c = card()
        c.addView(label("Payments", 17f, palette.textPrimary, true))
        c.addView(label(ApprovalRules.PAYMENT_LINE, 14f, palette.textSecondary).apply { setPadding(0, dp(6), 0, 0) })
        c.addView(label("Rook has no card field and stores no card number.", 13f, palette.textSecondary).apply { setPadding(0, dp(4), 0, 0) })
        addCard(c)
    }

    private fun openBrowser(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (e: Exception) {
            githubNote = "No browser app was found. Open " + DeviceFlowUri() + " on any device and enter the code."
            renderNow()
        }
    }

    private fun DeviceFlowUri(): String = GitHubDeviceFlow.DEVICE_PAGE
}
