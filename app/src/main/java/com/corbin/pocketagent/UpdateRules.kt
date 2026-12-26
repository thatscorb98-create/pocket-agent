package com.corbin.pocketagent

import android.content.Context

/** Pure rules for update checks and the one-time What's new card (piece 26). */
object UpdateRules {
    const val CHECK_EVERY_MS = 10 * 60 * 1000L
    const val AWAY_MS = 30 * 1000L

    /** Check when never checked, or 10 min passed, or the app was away 30 s or more. Never during work. */
    fun shouldCheck(now: Long, lastCheckAt: Long, leftAt: Long, busy: Boolean, updateBusy: Boolean): Boolean {
        if (busy || updateBusy) return false
        if (lastCheckAt <= 0L) return true
        if (now - lastCheckAt >= CHECK_EVERY_MS) return true
        return leftAt > 0L && now - leftAt >= AWAY_MS
    }

    /** Remembers Skip for one version until a newer version appears. */
    fun isSkipped(version: String, skippedVersion: String): Boolean {
        val a = Updater.parts(version) ?: return false
        val b = Updater.parts(skippedVersion) ?: return false
        for (i in 0..2) {
            if (a[i] != b[i]) return a[i] < b[i]
        }
        return true
    }

    /**
     * What's new appears once per version after an update, only in Normal mode.
     * A blank seen version means a fresh install or an upgrade from a build that did not save it,
     * so the card shows once on that first start too and then never again for the same version.
     */
    fun shouldShowWhatsNew(lastSeenVersion: String, currentVersion: String, abliterated: Boolean): Boolean {
        if (abliterated) return false
        if (currentVersion.isBlank()) return false
        return lastSeenVersion.trim() != currentVersion.trim()
    }

    /** Reads the notes for one version from a CHANGELOG.md body. Empty when not found. */
    fun notesFromChangelog(markdown: String, version: String): List<String> {
        val versionRe = Regex("(?i)(^|[^0-9])v?" + Regex.escape(version.trim()) + "([^0-9]|$)")
        val lines = markdown.lines()
        var start = -1
        for (i in lines.indices) {
            val line = lines[i].trim()
            if (line.startsWith("## ") && versionRe.containsMatchIn(line)) { start = i; break }
        }
        if (start < 0) return emptyList()
        val notes = mutableListOf<String>()
        for (i in start + 1 until lines.size) {
            val raw = lines[i].trim()
            if (raw.startsWith("## ")) break
            if (!raw.startsWith("- ")) continue
            val text = cleanNote(raw.removePrefix("- ").trim())
            if (text.isEmpty()) continue
            notes.add(text)
            if (notes.size >= 6) break
        }
        return notes
    }

    fun cleanNote(raw: String): String {
        return raw
            .replace(Regex("\\*\\*"), "")
            .replace(Regex("`"), "")
            .replace(Regex("\\[([^\\]]+)\\]\\([^)]+\\)"), "$1")
            .replace(Regex("\\s+"), " ")
            .trim()
    }
}

/** Small saved values for updates. Local only; Abliterated never writes here. */
object UpdatePrefs {
    private const val FILE = "pocket_updates"
    private const val K_SKIPPED = "skipped_version"
    private const val K_SEEN = "seen_version"
    private const val K_LAST_CHECK = "last_check_at"

    fun skipped(context: Context): String =
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(K_SKIPPED, "") ?: ""

    fun setSkipped(context: Context, version: String) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString(K_SKIPPED, version.trim()).apply()
    }

    fun seen(context: Context): String =
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(K_SEEN, "") ?: ""

    fun setSeen(context: Context, version: String) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString(K_SEEN, version.trim()).apply()
    }

    fun lastCheck(context: Context): Long =
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getLong(K_LAST_CHECK, 0L)

    fun setLastCheck(context: Context, at: Long) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putLong(K_LAST_CHECK, at).apply()
    }
}
