package com.corbin.pocketagent

/**
 * Offline release notes for the one-time What's new card (piece 26).
 * Kept in the app so the card works with no network. Same words as CHANGELOG.md.
 */
object ReleaseNotes {
    private val BUNDLED: Map<String, List<String>> = mapOf(
        "1.27.0" to listOf(
            "Workflows screen: make and edit your own workflows from plain steps. Pick a trigger (daily at a time, every N hours, on open, or manual), add, remove, reorder and turn steps on or off. The Local Reach Workshop flow is the default and edits the same way.",
            "Mesh view: a real canvas draws each workflow as rounded nodes and curved links with arrows. Nodes show waiting, running, done, failed or skipped, with one line of what happened last time.",
            "Tap any node for a detail card: what it is, its instruction, last result, how long it took, and a link to the matching step row in chat.",
            "Closed-app auto-start: Android now uses a system alarm and a foreground service with a notification, so the daily Local Reach Workshop run starts even when Rook is closed. It stops after 20 minutes at most, skips if there is no network, and never runs in Abliterated mode. The schedule comes back after a reboot.",
            "Healthier outreach: when a lead has no public email, the run uses the real contact route it has (contact form URL or listed phone) and shows it on the draft and approval card. It never makes up an email and never calls or sends by itself.",
            "Local Reach Workshop repo: no local-reach-leads repo exists; Rook keeps using the public local-reach-workshop repo."
        ),
        "1.26.0" to listOf(
            "Local Reach Workshop workspace with its own memory, separate from chat memory: what it sells, prices, Cleveland area, real leads, demos, drafts, what worked, what failed, and run history.",
            "Plain money view shows total earned, pending, and the real count of leads, demos and drafts. It shows $0.00 and zeros until real money or real leads happen.",
            "Real tools: Tavily web search, Stripe payment link/list/read/refund, and AgentMail inbox, drafts and sends. Any send, payment link or refund waits for your yes on an approval card with the exact amount, recipient, subject and full text.",
            "Daily auto-start at a time you can change, plus Run now. It starts only in Normal mode with a network when no other turn is running, and never in Abliterated mode.",
            "First money loop: real Cleveland leads, one premium demo page opened in the browser card, and an outreach draft waiting for approval. Nothing is sent by itself.",
            "Workflow is stored as nodes and links, ready for the visual canvas in piece 28. Model fallback from 1.25.0 still carries a run through when a provider fails."
        ),
        "1.25.0" to listOf(
            "If a model is busy or does not answer, Rook now retries it once and then switches to another model (Gemini, then NVIDIA, then Kitani) and finishes your task.",
            "Tool steps now read like plain English, for example Opening page: insa.com menu. You can tap Details on a step to see the technical detail.",
            "When the model gives a short reason for a step, it shows above the step in the model's own words.",
            "Rook checks for updates when you come back to the app (at most every 10 minutes, or after 30 seconds away). Tap Skip to hide a version.",
            "This What's new card appears once after an update."
        ),
        "1.24.0" to listOf(
            "Timers and reminders on the phone and on Windows: one-shot or repeating.",
            "Team helpers get a time limit and one retry with a smaller brief.",
            "Grok Bot parity audit in docs/GROK-PARITY.md."
        )
    )

    /** Notes for a version, bundled offline; parsed CHANGELOG notes win when they exist. */
    fun notes(version: String, changelogMarkdown: String = ""): List<String> {
        val fromChangelog = UpdateRules.notesFromChangelog(changelogMarkdown, version)
        if (fromChangelog.isNotEmpty()) return fromChangelog
        return BUNDLED[version.trim()] ?: listOf("Bug fixes and small improvements.")
    }

    fun body(version: String, changelogMarkdown: String = ""): String =
        notes(version, changelogMarkdown).joinToString("\n") { "• $it" }
}
