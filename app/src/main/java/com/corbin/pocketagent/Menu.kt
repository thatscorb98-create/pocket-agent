package com.corbin.pocketagent

import java.util.Locale

/** One bot shown as a contact row in the side menu. */
data class MenuContact(
    val id: Long,
    val name: String,
    val initial: String,
    val color: Int,
    val active: Boolean
)

/** One plain-text past chat title in the side menu. */
data class MenuChat(
    val botId: Long,
    val botName: String,
    val title: String,
    val at: Long
)

/** One saved user message, used to build past chat titles without Android types. */
data class ChatTitleRow(
    val botId: Long,
    val botName: String,
    val text: String,
    val at: Long
)

/**
 * Pure rules for the side menu: bot contacts, colours and past chat titles.
 * Abliterated mode returns no contacts and no chats because it saves nothing.
 */
object MenuRules {
    const val EMPTY_BOTS_LINE = "No bots yet. Make one to start a chat."
    const val EMPTY_CHATS_LINE = "No past chats yet."
    const val ABL_EMPTY_LINE = "Abliterated mode saves no bots and no past chats."
    const val MAX_CHAT_TITLE = 60
    const val MAX_PAST_CHATS = 8

    /** First letter of the bot name, uppercase. "?" when the name is blank. */
    fun initial(name: String): String {
        val t = name.trim()
        return if (t.isEmpty()) "?" else t.substring(0, 1).uppercase(Locale.US)
    }

    /** Active (not archived) bots as contact rows, keeping each bot's own colour. Never in Abliterated. */
    fun contacts(bots: List<Bot>, activeId: Long, abliterated: Boolean): List<MenuContact> {
        if (abliterated) return emptyList()
        return BotRules.active(bots).map {
            MenuContact(it.id, it.name, initial(it.name), BotColors.of(it.color), it.id == activeId)
        }
    }

    /** First non-empty line of a message, spaces collapsed, cut to a short plain title. */
    fun chatTitle(text: String): String {
        val line = text.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() } ?: ""
        val clean = line.replace(Regex("\\s+"), " ").trim()
        if (clean.length <= MAX_CHAT_TITLE) return clean
        return clean.take(MAX_CHAT_TITLE - 1).trimEnd() + "\u2026"
    }

    /** Newest-first past chat titles. Duplicate titles from the same bot are shown once. */
    fun chats(rows: List<ChatTitleRow>, abliterated: Boolean, limit: Int = MAX_PAST_CHATS): List<MenuChat> {
        if (abliterated) return emptyList()
        val out = mutableListOf<MenuChat>()
        val seen = mutableSetOf<Pair<Long, String>>()
        for (r in rows) {
            val title = chatTitle(r.text)
            if (title.isEmpty()) continue
            if (!seen.add(r.botId to title.lowercase(Locale.US))) continue
            out.add(MenuChat(r.botId, r.botName, title, r.at))
            if (out.size >= limit) break
        }
        return out
    }
}
