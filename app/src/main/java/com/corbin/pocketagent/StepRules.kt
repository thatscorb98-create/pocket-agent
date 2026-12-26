package com.corbin.pocketagent

import java.net.URI

/**
 * Pure rules that turn tool calls into plain human step rows (piece 26).
 * The tool name and raw JSON are never shown in the step label or result line.
 */
object StepRules {
    private fun clean(s: String): String = s.replace(Regex("\\s+"), " ").trim()

    private fun short(s: String, n: Int = 64): String {
        val c = clean(s)
        return if (c.length <= n) c else c.take(n - 1).trimEnd() + "…"
    }

    /** Turns a URL into something like "insa.com menu" or "example.com". */
    fun pageLabel(url: String): String {
        val raw = url.trim().ifBlank { return "page" }
        return try {
            val u = URI(raw)
            val host = (u.host ?: raw).removePrefix("www.")
            val parts = (u.path ?: "").split("/").map { it.trim() }.filter { it.isNotEmpty() }
            val last = parts.lastOrNull()?.substringBeforeLast(".")?.replace('-', '_')?.replace('_', ' ')?.replace('+', ' ')?.trim()
            if (last.isNullOrBlank()) host else "$host ${short(last, 32)}"
        } catch (e: Exception) {
            short(raw.removePrefix("https://").removePrefix("http://"), 48)
        }
    }

    /** If the URL is a web search, returns the plain search words; else null. */
    fun searchQuery(url: String): String? {
        return try {
            val u = URI(url.trim())
            val host = (u.host ?: "").lowercase()
            val q = when {
                host.contains("google.") && (u.path ?: "").contains("/search") -> queryParam(u.query, "q")
                host.contains("bing.com") && (u.path ?: "").contains("/search") -> queryParam(u.query, "q")
                host.contains("duckduckgo.com") -> queryParam(u.query, "q")
                host.contains("youtube.com") && (u.path ?: "").contains("/results") -> queryParam(u.query, "search_query")
                else -> null
            }
            q?.let { clean(it) }?.takeIf { it.isNotEmpty() }
        } catch (e: Exception) {
            null
        }
    }

    private fun queryParam(query: String?, name: String): String? {
        if (query.isNullOrBlank()) return null
        for (pair in query.split("&")) {
            val i = pair.indexOf('=')
            if (i > 0 && pair.substring(0, i) == name) {
                return try { java.net.URLDecoder.decode(pair.substring(i + 1), "UTF-8") } catch (e: Exception) { pair.substring(i + 1) }
            }
        }
        return null
    }

    /** Plain human step title. Never shows a tool name or raw JSON. */
    fun label(call: ToolCall): String {
        val a = call.args
        fun s(vararg names: String): String {
            for (n in names) {
                val v = a.optString(n, "").trim()
                if (v.isNotEmpty()) return v
            }
            return ""
        }
        return when (call.name) {
            "open_url" -> {
                val url = s("url")
                val q = searchQuery(url)
                if (q != null) "Searching the web for: ${short(q)}"
                else "Opening page: ${pageLabel(url)}"
            }
            "read_page" -> "Reading the page"
            "click" -> "Tapping: ${short(s("target", "text"), 44)}"
            "type_into" -> "Typing into: ${short(s("field", "name"), 40)}"
            "scroll" -> "Scrolling the page"
            "wait_for" -> if (s("text").isNotEmpty()) "Waiting for: ${short(s("text"), 40)}" else "Waiting for the page"
            "go_back" -> "Going back a page"
            "describe_screen" -> "Looking at the page"
            "upload_file" -> "Uploading a file: ${short(s("path", "name"), 40)}"
            "spawn_agent" -> "Asking the team"
            "send_message" -> "Sending a note to the team"
            "read_inbox" -> "Waiting for the team"
            "delegate_to_bot" -> "Asking ${short(s("bot", "name", "agent", "to").ifBlank { "another bot" }, 32)}"
            "join_delegations" -> "Waiting for the other bots"
            "remember" -> "Saving a note"
            "recall" -> "Checking saved notes"
            "make_file" -> "Making a file: ${short(s("name", "file").ifBlank { "file" }, 44)}"
            "make_image" -> {
                val prompt = short(s("prompt", "text", "description"), 44)
                if (s("source", "image").isNotEmpty()) "Editing the picture: $prompt" else "Making the picture: $prompt"
            }
            "write_file" -> "Writing a note: ${short(s("name").ifBlank { "file" }, 44)}"
            "list_files" -> "Listing the files"
            "share_file" -> "Sharing ${short(s("name").ifBlank { "a file" }, 40)}"
            "attach_files" -> "Opening the file picker"
            "notify" -> "Sending a notification"
            "ask" -> "Asking Corbin"
            "set_timer", "add_timer" -> "Setting a timer: ${short(s("what"), 40)}"
            "list_timers" -> "Checking timers"
            "cancel_timer", "delete_timer" -> "Cancelling a timer"
            "schedule_job" -> "Scheduling a job: ${short(s("what"), 40)}"
            "read_screen" -> "Reading the phone screen"
            "tap_text" -> "Tapping: ${short(s("text"), 44)}"
            "tap_xy" -> "Tapping the phone screen"
            "swipe" -> "Swiping the phone screen"
            "back" -> "Going back on the phone"
            "home" -> "Going to the phone home screen"
            "recents" -> "Opening recent apps"
            "open_app" -> "Opening the app: ${short(s("name"), 36)}"
            "gmail_search" -> "Searching mail for: ${short(s("query"), 40)}"
            "gmail_read" -> "Reading an email"
            "gmail_send", "gmail_draft" -> "Writing an email"
            "calendar_list" -> "Checking the calendar"
            "calendar_create", "calendar_update", "calendar_delete" -> "Updating the calendar"
            "gcal_list" -> "Checking Google Calendar"
            "gcal_create", "gcal_update", "gcal_delete" -> "Updating Google Calendar"
            "drive_list", "drive_search", "drive_read", "drive_download", "drive_upload", "drive_create_folder", "drive_share_link" -> "Checking Google Drive"
            "search_contacts" -> "Searching contacts"
            "send_sms" -> "Writing a text message"
            "open_sms_draft", "share_message" -> "Opening a share option"
            "create_task" -> "Saving a background task"
            "list_tasks", "task_history" -> "Checking background tasks"
            "pause_task", "resume_task", "run_task_now", "delete_task" -> "Changing a background task"
            "cloud_run" -> "Running the cloud computer"
            "github_list_repos", "github_read_file", "github_list_issues", "github_read_issue", "github_read_pull",
            "github_create_issue", "github_comment", "github_close_issue" -> "Checking GitHub"
            "mcp_call", "mcp_list_tools" -> "Calling a connected tool"
            "use_skill" -> "Using the skill: ${short(s("name", "skill"), 36)}"
            "save_skill" -> "Saving a skill"
            "list_skills" -> "Checking skills"
            "read_sheet" -> "Reading the spreadsheet"
            "summarize_sheet" -> "Summarising the spreadsheet"
            "read_image" -> "Looking at the picture"
            "extract_text" -> "Reading text from the picture"
            "request_payment" -> "Asking for payment approval"
            else -> "Working on the task"
        }
    }

    private fun countItems(text: String): Int {
        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val bullets = lines.count { it.startsWith("- ") || it.startsWith("* ") || Regex("^\\d+[.)] ").containsMatchIn(it) }
        if (bullets >= 2) return bullets
        val listMatch = Regex("(?i)(?:found|shows?|lists?)\\s+(\\d+)\\s+(?:items?|results?|links?|messages?|files?|events?)").find(text)
        if (listMatch != null) return listMatch.groupValues[1].toIntOrNull() ?: 0
        return 0
    }

    /** One short result line after a step. Always readable, even when the step fails. */
    fun resultLine(tool: String, ok: Boolean, text: String): String {
        val t = text.trim()
        if (!ok) {
            val low = t.lowercase()
            val web = tool in setOf("open_url", "read_page", "click", "type_into", "scroll", "wait_for", "go_back", "describe_screen", "upload_file")
            return when {
                web -> "That page failed to load. Trying another."
                low.contains("no file") || low.contains("not found") -> "That file was not found."
                low.contains("approval") || low.contains("denied") || low.contains("cancel") -> "That step was cancelled."
                low.contains("off in abliterated") -> "That is off in Abliterated mode."
                else -> "That step failed. Trying another."
            }
        }
        return when (tool) {
            "open_url" -> {
                val title = Regex("(?im)^TITLE:\\s*(.+)$").find(t)?.groupValues?.get(1)?.trim().orEmpty()
                val n = countItems(t)
                when {
                    n >= 2 -> "Found $n items"
                    title.isNotEmpty() -> "Page loaded: ${short(title, 44)}"
                    else -> "Page loaded"
                }
            }
            "read_page" -> {
                val n = countItems(t)
                if (n >= 2) "Found $n items on the page" else "Read the page"
            }
            "spawn_agent" -> "Helper started"
            "read_inbox" -> "Team results are in"
            "delegate_to_bot" -> "Got the other bot's answer"
            "join_delegations" -> "Joined the pieces"
            "remember" -> "Saved"
            "recall" -> if (t.isBlank() || t.lowercase().contains("no saved")) "No saved notes yet" else "Checked saved notes"
            "make_file" -> Regex("(?i)([\\w .-]+\\.(?:pdf|docx|csv|txt|md|xlsx|pptx))").find(t)?.groupValues?.get(1)?.let { "Made ${short(it, 36)}" } ?: "File made"
            "make_image" -> "Picture saved"
            "write_file" -> "Note saved"
            "list_files" -> "Listed the files"
            "share_file" -> "Share sheet opened"
            "notify" -> "Notification sent"
            "ask" -> "Corbin answered"
            "set_timer", "add_timer" -> "Timer set"
            "list_timers" -> "Checked the timers"
            "cancel_timer", "delete_timer" -> "Timer cancelled"
            "schedule_job" -> "Job scheduled"
            "gmail_search", "drive_list", "drive_search", "list_files" -> {
                val n = countItems(t)
                if (n >= 1) "Found $n items" else "Done"
            }
            "search_contacts" -> "Contacts checked"
            "use_skill" -> "Skill loaded"
            "read_sheet", "summarize_sheet" -> "Spreadsheet read"
            "read_image", "extract_text" -> "Picture read"
            "cloud_run" -> "Cloud task finished"
            "request_payment" -> "Approval card shown"
            else -> {
                val n = countItems(t)
                if (n >= 2) "Found $n items" else "Done"
            }
        }
    }
}
