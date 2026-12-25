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
        connector = GitHubConnector(GitHubDeviceFlow(), store)
        renderNow()
        if (intent.getBooleanExtra("connect", false) && connector.state !is GitHubState.Waiting) {
            beginFlow()
        }
    }

    override fun onResume() {
        super.onResume()
        if (created) renderNow()
    }

    override fun onDestroy() {
        pollJob?.cancel()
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
                val open = button("Open GitHub page", true)
                open.setOnClickListener { openBrowser(code.verificationUri) }
                val copy = button("New code", false)
                copy.setOnClickListener {
                    pollJob?.cancel()
                    beginFlow()
                }
                row.addView(open, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                row.addView(copy, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(8) })
                c.addView(row, gapTop(10))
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
                startPolling(s.code)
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
        c.addView(label("Google (Gmail, Calendar, Drive, Docs, Sheets)", 17f, palette.textPrimary, true))
        c.addView(label(ApprovalRules.GOOGLE_LINE, 14f, palette.textSecondary).apply { setPadding(0, dp(6), 0, 0) })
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
