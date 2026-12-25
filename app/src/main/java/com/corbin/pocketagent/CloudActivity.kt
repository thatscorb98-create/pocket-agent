package com.corbin.pocketagent

import android.content.Intent
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Cloud screen: free GitHub Actions computer setup, ready state, last 5 runs, free limit line. */
class CloudActivity : RookScreen("Cloud") {
    private var loading = true
    private var busy = false
    private var note = ""
    private var connected = false
    private var scopesMissing = false
    private var ready = false
    private var statusLine = ""

    override fun onCreateScreen() {
        CloudStore.prefs = CloudPrefs(this)
        renderNow()
    }

    override fun onResume() {
        super.onResume()
        if (created) refresh()
    }

    private fun refresh() {
        if (mode == Mode.ABLITERATED) {
            loading = false
            renderNow()
            return
        }
        loading = true
        note = ""
        renderNow()
        lifecycleScope.launch {
            val res = withContext(Dispatchers.IO) { checkState() }
            connected = res.connected
            scopesMissing = res.scopesMissing
            ready = res.ready
            statusLine = res.line
            loading = false
            renderNow()
        }
    }

    private data class State(val connected: Boolean, val scopesMissing: Boolean, val ready: Boolean, val line: String)

    private fun checkState(): State {
        val token = GitHubSession.token()
        if (token.isNullOrBlank()) return State(false, false, false, CloudRules.NOT_CONNECTED_LINE)
        val api = CloudApi(token)
        return when (val s = api.userScopes()) {
            is ScopesResult.Err -> State(true, false, false, s.message)
            is ScopesResult.Ok -> {
                if (!CloudRules.hasCloudScopes(s.user.scopes)) State(true, true, false, CloudRules.SCOPE_LINE)
                else {
                    val check = api.hasWorkflowFiles(s.user.login)
                    State(true, false, check.ok, check.message)
                }
            }
        }
    }

    override fun renderNow() {
        column.removeAllViews()
        column.addView(label("Cloud computer", 17f, palette.textPrimary, true))
        if (mode == Mode.ABLITERATED) {
            val c = card()
            c.addView(label(CloudRules.ABLITERATED_LINE, 14f, palette.textOnCard))
            addCard(c)
            return
        }
        val c = card()
        if (loading) {
            c.addView(label("Checking the cloud computer...", 14f, palette.textSecondary))
        } else if (!connected) {
            c.addView(label(statusLine.ifBlank { CloudRules.NOT_CONNECTED_LINE }, 14f, palette.textOnCard))
            val b = button("Open Connectors", true)
            b.setOnClickListener { startActivity(Intent(this@CloudActivity, ConnectorsActivity::class.java).putExtra("mode", mode.name)) }
            c.addView(b, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) })
        } else if (scopesMissing) {
            c.addView(label(CloudRules.SCOPE_LINE, 14f, palette.errorText))
            val b = button("Reconnect", true)
            b.setOnClickListener {
                startActivity(
                    Intent(this@CloudActivity, ConnectorsActivity::class.java)
                        .putExtra("mode", mode.name)
                        .putExtra("connect", true)
                )
            }
            c.addView(b, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) })
        } else if (ready) {
            c.addView(label(statusLine.ifBlank { CloudRules.READY_PREFIX }, 14f, palette.textOnCard))
            c.addView(label("Repo: ${ownerName()}/${CloudRules.REPO_NAME} (private). The workflow file is ${CloudRules.WORKFLOW_PATH} and the runner is ${CloudRules.RUNNER_PATH}.", 13f, palette.textSecondary).apply { setPadding(0, dp(6), 0, 0) })
        } else {
            c.addView(label(statusLine.ifBlank { CloudRules.NOT_READY_LINE }, 14f, palette.textOnCard))
            c.addView(label("Set up creates the private repo ${ownerName()}/${CloudRules.REPO_NAME} if it is missing and pushes the workflow file and the runner script.", 13f, palette.textSecondary).apply { setPadding(0, dp(6), 0, 8) })
            val b = button(if (busy) "Setting up..." else "Set up cloud computer", true)
            b.isEnabled = !busy
            b.setOnClickListener { setup() }
            c.addView(b, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            if (note.isNotBlank()) c.addView(label(note, 13f, palette.textSecondary).apply { setPadding(0, dp(8), 0, 0) })
        }
        if (connected && ready && note.isNotBlank()) {
            c.addView(label(note, 13f, palette.textSecondary).apply { setPadding(0, dp(8), 0, 0) })
        }
        addCard(c)
        if (!loading && connected && !scopesMissing && (ready || note.isNotBlank())) {
            val info = card()
            info.addView(label("Free limit", 15f, palette.textPrimary, true))
            info.addView(label(CloudRules.LIMIT_LINE, 13.5f, palette.textSecondary).apply { setPadding(0, dp(4), 0, 0) })
            addCard(info)
        }
        if (!loading && connected && !scopesMissing) renderRuns()
    }

    private fun renderRuns() {
        val c = card()
        c.addView(label("Last 5 runs", 15f, palette.textPrimary, true))
        val runs = CloudStore.runs(false)
        if (runs.isEmpty()) {
            c.addView(label("No cloud runs yet.", 13.5f, palette.textSecondary).apply { setPadding(0, dp(6), 0, 0) })
        } else {
            val fmt = SimpleDateFormat("MMM d, HH:mm", Locale.US)
            for (r in runs) {
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = android.view.Gravity.CENTER_VERTICAL
                    setPadding(0, dp(8), 0, 0)
                }
                val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                texts.addView(label("${fmt.format(Date(r.time))} · ${r.state} · ${r.task.take(48)}", 13f, palette.textOnCard))
                if (r.file.isNotBlank()) texts.addView(label(r.file, 12f, palette.textSecondary))
                row.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                if (r.file.isNotBlank()) {
                    val open = button("Open", false)
                    open.setOnClickListener { openRunFile(r.file) }
                    row.addView(open, LinearLayout.LayoutParams(dp(84), ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(8) })
                }
                c.addView(row)
            }
        }
        addCard(c)
    }

    private fun setup() {
        if (busy) return
        busy = true
        note = "Setting up the private repo and workflow files..."
        renderNow()
        lifecycleScope.launch {
            val res = withContext(Dispatchers.IO) {
                try {
                    val token = GitHubSession.token()
                    if (token.isNullOrBlank()) CloudOp(false, CloudRules.NOT_CONNECTED_LINE)
                    else {
                        val api = CloudApi(token)
                        when (val s = api.userScopes()) {
                            is ScopesResult.Err -> CloudOp(false, s.message)
                            is ScopesResult.Ok -> {
                                if (!CloudRules.hasCloudScopes(s.user.scopes)) CloudOp(false, CloudRules.SCOPE_LINE)
                                else api.setup(s.user.login)
                            }
                        }
                    }
                } catch (e: Exception) {
                    CloudOp(false, e.message ?: "Setup failed.")
                }
            }
            busy = false
            note = res.message
            val st = withContext(Dispatchers.IO) { checkState() }
            connected = st.connected
            scopesMissing = st.scopesMissing
            ready = st.ready
            statusLine = st.line
            loading = false
            renderNow()
        }
    }

    private fun openRunFile(name: String) {
        try {
            startActivity(Intent(this, FileViewerActivity::class.java).putExtra("name", name).putExtra("mode", mode.name))
        } catch (e: Exception) {
            note = "Could not open $name."
            renderNow()
        }
    }

    private fun ownerName(): String {
        val login = GitHubSession.store?.login().orEmpty()
        return login.ifBlank { "your account" }
    }
}
