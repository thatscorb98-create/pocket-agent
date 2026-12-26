package com.corbin.pocketagent

import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.text.InputType
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.io.File
import java.util.Calendar
import java.util.Locale

// =====================================================================================
// v1.3.0 models: bots, skills, groups, search, library
// =====================================================================================

data class Bot(
    val id: Long,
    val name: String,
    val job: String,
    val color: String,
    val archived: Boolean = false,
    val createdAt: Long = 0L
)

data class Skill(
    val id: Long,
    val botId: Long,
    val name: String,
    val whenToUse: String,
    val steps: String,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L
)

data class GroupThread(
    val id: Long,
    val name: String,
    val botIds: List<Long>,
    val createdAt: Long = 0L
)

data class GroupMessage(
    val id: Long,
    val threadId: Long,
    val botId: Long,
    val senderName: String,
    val color: String,
    val text: String,
    val isUser: Boolean,
    val at: Long
)

data class SearchRow(val id: Long, val botId: Long, val botName: String, val text: String, val at: Long)

data class FileRow(val name: String, val botId: Long, val botName: String, val at: Long, val kind: String, val text: String)

data class RoutineRow(val id: Long, val kind: String, val title: String, val detail: String, val at: Long)

data class RunRow(val id: Long, val taskId: Long, val title: String, val status: String, val result: String, val at: Long)

object BotColors {
    val keys = listOf("blue", "green", "amber", "violet", "teal", "red")
    fun label(key: String): String = key.replaceFirstChar { it.uppercase(Locale.US) }
    fun of(key: String): Int = when (key.lowercase(Locale.US)) {
        "green" -> 0xFF22C55E.toInt()
        "amber" -> 0xFFF59E0B.toInt()
        "violet" -> 0xFF8B5CF6.toInt()
        "teal" -> 0xFF14B8A6.toInt()
        "red" -> 0xFFE05D5D.toInt()
        else -> 0xFF3B82F6.toInt()
    }
    fun of(bot: Bot): Int = of(bot.color)
}

object BotRules {
    const val ROOK_ID = 1L
    const val MAX_NAME = 24
    const val MAX_JOB = 80

    fun validate(name: String, job: String, existing: List<Bot>, editingId: Long = -1L): String? {
        val n = name.trim()
        if (n.isEmpty()) return "A bot needs a name."
        if (n.length > MAX_NAME) return "Keep the name to $MAX_NAME letters or less."
        if (n.any { it == '@' || it == '\n' }) return "The name cannot contain @ or line breaks."
        if (job.trim().length > MAX_JOB) return "Keep the one-line job to $MAX_JOB letters or less."
        if (existing.any { it.id != editingId && it.name.equals(n, ignoreCase = true) }) return "A bot named $n already exists."
        return null
    }

    /** Rook (id 1) can never be archived or deleted. */
    fun canArchive(bot: Bot): Boolean = bot.id != ROOK_ID

    fun canDelete(bot: Bot): Boolean = bot.id != ROOK_ID

    fun active(bots: List<Bot>): List<Bot> = bots.filter { !it.archived }.sortedWith(compareBy<Bot> { if (it.id == ROOK_ID) 0 else 1 }.thenBy { it.name.lowercase(Locale.US) })

    fun resolveActive(bots: List<Bot>, wantedId: Long): Bot =
        bots.firstOrNull { it.id == wantedId && !it.archived } ?: bots.firstOrNull { it.id == ROOK_ID } ?: bots.first()
}

object SkillRules {
    const val MAX_NAME = 60
    const val MAX_STEPS = 4000
    const val MAX_WHEN = 300

    fun validate(name: String, whenToUse: String, steps: String, existing: List<Skill>, editingId: Long = -1L): String? {
        val n = name.trim()
        if (n.isEmpty()) return "A skill needs a name."
        if (n.length > MAX_NAME) return "Keep the skill name to $MAX_NAME letters or less."
        if (whenToUse.trim().length > MAX_WHEN) return "Keep the when-to-use line short."
        if (steps.trim().isEmpty()) return "A skill needs steps."
        if (steps.trim().length > MAX_STEPS) return "The steps are too long."
        if (existing.any { it.id != editingId && it.name.equals(n, ignoreCase = true) }) return "This bot already has a skill named $n."
        return null
    }

    /** Old prefill helper: name from the first reply line, steps from the reply. */
    fun prefill(reply: String): Triple<String, String, String> {
        val clean = reply.trim()
        val firstLine = clean.lineSequence().firstOrNull()?.trim().orEmpty()
        val name = firstLine.replace(Regex("[\\p{Cntrl}]"), "").take(MAX_NAME).trim().ifBlank { "New skill" }
        return Triple(name, "", clean.take(MAX_STEPS))
    }

    /**
     * Prefill for the short Save as skill sheet: the name comes from what the job was,
     * and the steps come from the turn (real tool steps when there were any, otherwise the reply).
     */
    fun prefill(job: String, turnSteps: List<String>, reply: String): Pair<String, String> {
        val cleanJob = job.trim().replace(Regex("\\s+"), " ")
        val firstReply = reply.trim().lineSequence().firstOrNull()?.trim().orEmpty()
            .replace(Regex("^\\s*(\\d+[.)]|[-*•])\\s+"), "")
        val name = cleanJob.ifBlank { firstReply }
            .replace(Regex("[\\p{Cntrl}]"), "").take(MAX_NAME).trim()
            .ifBlank { "New skill" }
        val steps = if (turnSteps.isNotEmpty()) {
            turnSteps.mapIndexed { i, s -> "${i + 1}. ${s.trim()}" }.joinToString("\n").take(MAX_STEPS).trim()
        } else {
            reply.trim().take(MAX_STEPS)
        }
        return name to steps
    }

    fun match(skills: List<Skill>, name: String): Skill? {
        val n = name.trim()
        if (n.isEmpty()) return null
        return skills.firstOrNull { it.name.equals(n, ignoreCase = true) }
            ?: skills.firstOrNull { it.name.lowercase(Locale.US).contains(n.lowercase(Locale.US)) }
    }

    fun formatForTurn(skill: Skill): String =
        "Skill \"${skill.name}\" is now active for this turn.\n" +
            (if (skill.whenToUse.isNotBlank()) "When to use: ${skill.whenToUse}\n" else "") +
            "Steps:\n${skill.steps.trim()}\n" +
            "Follow these steps to do Corbin's request. Your final reply must say which skill you used."

    fun promptBlock(skills: List<Skill>): String {
        if (skills.isEmpty()) return ""
        val sb = StringBuilder("Saved skills for this bot (call use_skill with the skill name when one fits):\n")
        for (s in skills.take(20)) {
            sb.append("- ").append(s.name)
            if (s.whenToUse.isNotBlank()) sb.append(": ").append(s.whenToUse.replace(Regex("\\s+"), " ").take(100))
            sb.append("\n")
        }
        return sb.toString().trim()
    }

    fun feedbackLine(used: List<String>): String =
        if (used.isEmpty()) "" else "\n\nSkill used: " + used.distinct().joinToString(", ")
}

/** Tool-facing skill storage. The app uses SQLite; tests use a fake. */
interface SkillOps {
    fun list(botId: Long): List<Skill>
    fun save(botId: Long, name: String, whenToUse: String, steps: String): String
}

object RealSkillOps : SkillOps {
    private fun db(): MemoryDb? = JobApp.context?.let { MemoryDb(it) }
    override fun list(botId: Long): List<Skill> = db()?.skills(botId) ?: emptyList()
    override fun save(botId: Long, name: String, whenToUse: String, steps: String): String {
        val db = db() ?: return "Error: storage is not ready."
        val existing = db.skills(botId)
        val err = SkillRules.validate(name, whenToUse, steps, existing)
        if (err != null) return "Error: $err"
        val now = System.currentTimeMillis()
        db.addSkill(botId, name.trim(), whenToUse.trim(), steps.trim(), now)
        SyncHooks.saved()
        return "Saved skill \"${name.trim()}\" for this bot."
    }
}

object GroupRules {
    const val MIN_BOTS = 2
    const val MAX_BOTS = 6
    const val ABL_MAX_BOTS = 2
    const val MAX_HANDOFFS = 3

    fun maxBots(incognito: Boolean): Int = if (incognito) ABL_MAX_BOTS else MAX_BOTS

    fun validateThread(name: String, botIds: List<Long>, incognito: Boolean): String? {
        val n = name.trim()
        if (n.isEmpty()) return "A group chat needs a name."
        if (n.length > 40) return "Keep the group name to 40 letters or less."
        val unique = botIds.distinct()
        if (unique.size < MIN_BOTS) return "Pick at least $MIN_BOTS bots for a group chat."
        val cap = maxBots(incognito)
        if (unique.size > cap) {
            return if (incognito) "Abliterated mode allows at most $cap bots in a group chat." else "A group chat allows at most $cap bots."
        }
        return null
    }

    /** Bots named with @Name in the composer text, in the order they appear. */
    fun mentions(text: String, bots: List<Bot>): List<Bot> {
        val out = mutableListOf<Bot>()
        val lower = text.lowercase(Locale.US)
        val found = mutableListOf<Pair<Int, Bot>>()
        for (b in bots) {
            var from = 0
            val needle = "@" + b.name.lowercase(Locale.US)
            while (true) {
                val i = lower.indexOf(needle, from)
                if (i < 0) break
                val after = lower.getOrNull(i + needle.length)
                if (after == null || !after.isLetterOrDigit()) found.add(i to b)
                from = i + needle.length
            }
        }
        found.sortBy { it.first }
        for ((_, b) in found) if (out.none { it.id == b.id }) out.add(b)
        return out
    }

    /** Mentioned bots answer; if there is no mention, every bot in the thread answers once. */
    fun targets(text: String, bots: List<Bot>): List<Bot> {
        val m = mentions(text, bots)
        return if (m.isNotEmpty()) m else bots
    }

    fun canHandoff(done: Int): Boolean = done < MAX_HANDOFFS

    fun handoffMessage(from: Bot, text: String): String =
        "Message from ${from.name}: ${text.trim()}"

    fun limitReachedLine(limit: Int): String =
        "Hand-off limit reached ($limit per message). The thread waits for Corbin."
}

/** Group-chat team: send_message hands work to another bot in the thread, capped per user message. */
class GroupTeamOps(
    private val bots: List<Bot>,
    private val me: String,
    private val maxHandoffs: Int = GroupRules.MAX_HANDOFFS
) : TeamOps {
    val handoffs = mutableListOf<Pair<String, String>>()
    var limitHit: Boolean = false
        private set

    override suspend fun spawn(from: String, depth: Int, name: String, brief: String): String =
        "Error: helper agents are not available in a group chat. Use send_message to hand work to another bot."

    override suspend fun send(from: String, to: String, text: String): String {
        val clean = text.trim()
        if (clean.isEmpty()) return "Error: send_message needs text."
        val target = bots.firstOrNull { it.name.equals(to.trim(), ignoreCase = true) }
            ?: return "Error: no bot named '$to' in this group. Bots: ${bots.joinToString(", ") { it.name }}."
        if (target.name.equals(me, ignoreCase = true)) return "Error: you cannot send a message to yourself."
        if (!GroupRules.canHandoff(handoffs.size)) {
            limitHit = true
            return "Error: hand-off limit reached ($maxHandoffs per message). Answer Corbin yourself now."
        }
        handoffs.add(target.name to clean)
        return "Handed to ${target.name}."
    }

    override suspend fun readInbox(agent: String, waitMs: Long): String = "Inbox is empty."
}

object BotPrompt {
    /** System prompt for one bot in a single chat. Built on Rook's tools prompt plus the bot's own job and skills. */
    fun single(bot: Bot, memoryBlock: String, skills: List<Skill>): String {
        val sb = StringBuilder(AgentPrompt.SYSTEM)
        if (memoryBlock.isNotBlank()) sb.append("\n\n").append(memoryBlock.trim())
        if (bot.id != BotRules.ROOK_ID) {
            sb.append("\n\nYou are \"").append(bot.name).append("\", a bot inside Rook on Corbin's phone.")
            if (bot.job.isNotBlank()) sb.append(" Your one-line job: ").append(bot.job.trim())
            sb.append("\nRules for this bot:")
            sb.append("\n- You only see your own memory shelf and this bot's own chat. You never see another bot's memory.")
            sb.append("\n- You have the same tools as Rook. Act as ").append(bot.name).append(" in your replies.")
        }
        sb.append("\n\nBot delegation (Normal mode): you can hand a piece of a long job to another bot in its own chat.")
        sb.append("\n- delegate_to_bot: {\"bot\": \"Name or id\", \"task\": \"plain task\", \"text\": \"any text it needs\", \"files\": [\"notes.txt\"], \"wait\": false}.")
        sb.append("\n- Use wait false for a split, then join_delegations {\"ids\": [\"piece id\"]}. Without wait it waits and returns that bot's result as text.")
        sb.append("\n- At most ${DelegationRules.ACTIVE_LIMIT} handed-out pieces at once; depth is ${DelegationRules.MAX_DEPTH}; never hand back to a bot already in the chain; each piece times out in 60 seconds. Abliterated never delegates.")
        val sk = SkillRules.promptBlock(skills)
        if (sk.isNotBlank()) sb.append("\n\n").append(sk)
        return sb.toString()
    }

    /** System prompt for a bot handed a piece by another bot. It sees only its own memory and this task. */
    fun delegated(bot: Bot, memoryBlock: String, skills: List<Skill>, callerName: String, depth: Int, others: List<Bot> = emptyList()): String {
        val sb = StringBuilder(AgentPrompt.SYSTEM)
        if (memoryBlock.isNotBlank()) sb.append("\n\n").append(memoryBlock.trim())
        sb.append("\n\nYou are \"").append(bot.name).append("\", a bot inside Rook on Corbin's phone.")
        if (bot.job.isNotBlank()) sb.append(" Your one-line job: ").append(bot.job.trim())
        sb.append("\nYou were handed this piece by ").append(callerName.ifBlank { "another bot" })
            .append(". Only the task, the text and the file names crossed to you. You do not see the caller's chat. Your own memory is yours alone.")
        sb.append("\nYou are at hand-off depth ").append(depth).append(" of ").append(DelegationRules.MAX_DEPTH).append(". ")
        if (depth < DelegationRules.MAX_DEPTH) {
            sb.append("You may hand a piece to another active bot with delegate_to_bot, never back to a bot already in this chain.")
        } else {
            sb.append("You cannot hand this piece onward; the depth limit is reached.")
        }
        if (others.isNotEmpty()) sb.append(" Other active bots: ").append(others.joinToString(", ") { it.name }).append(".")
        sb.append("\nComplete this piece with your own tools and reply with the result as plain text. Do not ask Corbin for permission to start.")
        val sk = SkillRules.promptBlock(skills)
        if (sk.isNotBlank()) sb.append("\n\n").append(sk)
        return sb.toString()
    }

    /** System prompt for a bot in a group chat. Only the message handed to it arrives in its history. */
    fun group(bot: Bot, memoryBlock: String, skills: List<Skill>, others: List<Bot>, handoffsLeft: Int): String {
        val sb = StringBuilder(AgentPrompt.SYSTEM)
        if (memoryBlock.isNotBlank()) sb.append("\n\n").append(memoryBlock.trim())
        sb.append("\n\nGroup chat rules (these come first):")
        sb.append("\n- You are \"").append(bot.name).append("\" in a group chat with Corbin and these bots: ")
            .append(others.joinToString(", ") { it.name }).append(".")
        if (bot.job.isNotBlank()) sb.append(" Your one-line job: ").append(bot.job.trim()).append(".")
        sb.append("\n- You only see your own memory shelf. You do not see another bot's memory unless a message from that bot is handed to you.")
        sb.append("\n- To hand work to another bot, call send_message with that bot's exact name: {\"tool\": \"send_message\", \"args\": {\"agent\": \"Name\", \"text\": \"...\"}}.")
        sb.append("\n- At most ").append(GroupRules.MAX_HANDOFFS).append(" hand-offs are allowed per message from Corbin. ")
            .append(if (handoffsLeft > 0) "$handoffsLeft left now." else "None are left; answer Corbin yourself.")
        sb.append("\n- Do not spawn helper agents in a group chat.")
        sb.append("\n- Answer as ").append(bot.name).append(" in plain text. Keep it short.")
        val sk = SkillRules.promptBlock(skills)
        if (sk.isNotBlank()) sb.append("\n\n").append(sk)
        return sb.toString()
    }
}

// =====================================================================================
// Search (offline over stored data)
// =====================================================================================

data class SearchHit(val kind: SearchKind, val title: String, val snippet: String, val botName: String, val at: Long, val ref: String)
data class SearchGroup(val kind: SearchKind, val hits: List<SearchHit>)

enum class SearchKind(val label: String) {
    BOT("Bots"), CHAT("Chats"), FILE("Files"), SKILL("Skills"), ROUTINE("Routines"), RUN("Run history")
}

data class SearchData(
    val bots: List<Bot> = emptyList(),
    val chats: List<SearchRow> = emptyList(),
    val files: List<FileRow> = emptyList(),
    val skills: List<Skill> = emptyList(),
    val routines: List<RoutineRow> = emptyList(),
    val runs: List<RunRow> = emptyList()
)

object SearchEngine {
    private const val LIMIT_PER_KIND = 25

    fun tokens(query: String): List<String> =
        query.lowercase(Locale.US).split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }

    fun matches(text: String, tokens: List<String>): Boolean {
        if (tokens.isEmpty()) return false
        val lower = text.lowercase(Locale.US)
        return tokens.all { lower.contains(it) }
    }

    fun snippet(text: String, max: Int = 110): String {
        val one = text.replace(Regex("\\s+"), " ").trim()
        return if (one.length <= max) one else one.take(max - 1).trimEnd() + "…"
    }

    fun search(query: String, data: SearchData): List<SearchGroup> {
        val t = tokens(query)
        if (t.isEmpty()) return emptyList()
        val botName = data.bots.associate { it.id to it.name }
        val groups = mutableListOf<SearchGroup>()

        val botHits = data.bots.filter { matches(it.name + " " + it.job + " " + it.color, t) }
            .sortedWith(compareBy<Bot> { if (it.id == BotRules.ROOK_ID) 0 else 1 }.thenBy { it.name })
            .take(LIMIT_PER_KIND)
            .map { SearchHit(SearchKind.BOT, it.name, snippet(it.job.ifBlank { "Bot" }), it.name, it.createdAt, it.id.toString()) }
        if (botHits.isNotEmpty()) groups.add(SearchGroup(SearchKind.BOT, botHits))

        val chatHits = data.chats.filter { matches(it.text, t) }
            .sortedByDescending { it.at }
            .take(LIMIT_PER_KIND)
            .map { SearchHit(SearchKind.CHAT, snippet(it.text, 60), snippet(it.text), it.botName, it.at, it.botId.toString()) }
        if (chatHits.isNotEmpty()) groups.add(SearchGroup(SearchKind.CHAT, chatHits))

        val fileHits = data.files.filter { matches(it.name + " " + it.text, t) }
            .sortedByDescending { it.at }
            .take(LIMIT_PER_KIND)
            .map { SearchHit(SearchKind.FILE, it.name, LibraryRules.preview(it.kind, it.name, it.text), it.botName, it.at, it.name) }
        if (fileHits.isNotEmpty()) groups.add(SearchGroup(SearchKind.FILE, fileHits))

        val skillHits = data.skills.filter { matches(it.name + " " + it.whenToUse + " " + it.steps, t) }
            .sortedByDescending { it.updatedAt }
            .take(LIMIT_PER_KIND)
            .map { SearchHit(SearchKind.SKILL, it.name, snippet(it.whenToUse.ifBlank { it.steps }), botName[it.botId] ?: "Rook", it.updatedAt, it.botId.toString()) }
        if (skillHits.isNotEmpty()) groups.add(SearchGroup(SearchKind.SKILL, skillHits))

        val routineHits = data.routines.filter { matches(it.title + " " + it.detail, t) }
            .sortedByDescending { it.at }
            .take(LIMIT_PER_KIND)
            .map { SearchHit(SearchKind.ROUTINE, it.title, "${it.kind}: ${snippet(it.detail)}", "Rook", it.at, it.id.toString()) }
        if (routineHits.isNotEmpty()) groups.add(SearchGroup(SearchKind.ROUTINE, routineHits))

        val runHits = data.runs.filter { matches(it.title + " " + it.status + " " + it.result, t) }
            .sortedByDescending { it.at }
            .take(LIMIT_PER_KIND)
            .map { SearchHit(SearchKind.RUN, "${it.title} (${it.status})", snippet(it.result.ifBlank { "No result text." }), "Rook", it.at, it.taskId.toString()) }
        if (runHits.isNotEmpty()) groups.add(SearchGroup(SearchKind.RUN, runHits))

        return groups
    }

    fun emptyMessage(query: String): String =
        if (query.isBlank()) "Type words to search chats, bots, files, skills, routines and run history. It works offline."
        else "No stored results for \"${query.trim()}\"."
}

// =====================================================================================
// Library
// =====================================================================================

data class LibraryItem(
    val key: String,
    val title: String,
    val kind: String,
    val botId: Long,
    val botName: String,
    val at: Long,
    val file: File?,
    val url: String?,
    val preview: String
)

/** One row in the per-bot Library. Stored in the existing SQLite database and synced as kind "library". */
data class LibraryEntry(
    val id: Long,
    val botId: Long,
    val kind: String,
    val title: String,
    val ref: String,
    val preview: String,
    val at: Long,
    val pinned: Boolean,
    val updatedAt: Long
)

object LibraryRules {
    const val ALL = "all"
    const val IMAGE = "image"
    const val FILE = "file"
    const val PAGE = "page"
    const val DOC = "doc"
    const val SHEET = "sheet"
    const val SLIDE = "slide"
    const val LINK = "link"
    const val RESULT = "result"
    const val OTHER = "other"

    val chips = listOf(ALL to "All", IMAGE to "Images", DOC to "Docs", SHEET to "Sheets", SLIDE to "Slides", LINK to "Links", OTHER to "Other")

    /** Per-bot Library type filters, in screen order. */
    val typeChips = listOf(ALL to "All", FILE to "Files", PAGE to "Pages", IMAGE to "Images", LINK to "Links", RESULT to "Results")

    val groupOrder = listOf("Today", "Yesterday", "This week", "Earlier")

    /** Library type for a file name: pictures go to Images, every other file goes to Files. */
    fun libraryKindOf(name: String): String = if (kindOf(name) == IMAGE) IMAGE else FILE

    fun kindLabel(kind: String): String = when (kind) {
        IMAGE -> "Image"
        FILE -> "File"
        PAGE -> "Page"
        LINK -> "Link"
        RESULT -> "Result"
        else -> "File"
    }

    fun titleFromText(text: String): String {
        val line = text.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() } ?: "Saved result"
        val clean = line.replace(Regex("^[#>*•\\-\\s]+"), "").trim()
        return (clean.ifBlank { "Saved result" }).let { if (it.length <= 60) it else it.take(59).trimEnd() + "…" }
    }

    fun previewLine(text: String): String {
        val one = text.replace(Regex("(?m)^\\s*#+\\s*"), "").replace(Regex("\\s+"), " ").trim()
        return if (one.length <= 120) one else one.take(119).trimEnd() + "…"
    }

    /** Host part of a URL, for the one fact on a Page or Link card. */
    fun host(url: String): String {
        val m = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*://([^/?#]+)").find(url.trim())
        val raw = m?.groupValues?.get(1) ?: return url.trim()
        return raw.substringAfterLast('@').substringBefore(':').lowercase(Locale.US)
    }

    fun sizeText(bytes: Long): String = when {
        bytes < 0 -> "0 B"
        bytes < 1024 -> "$bytes B"
        bytes < 1024 * 1024 -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
        else -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
    }

    fun fileLabel(name: String): String = when (kindOf(name)) {
        IMAGE -> "IMAGE"
        DOC -> name.substringAfterLast('.', "file").uppercase(Locale.US)
        SHEET -> name.substringAfterLast('.', "file").uppercase(Locale.US)
        SLIDE -> "PPTX"
        else -> name.substringAfterLast('.', "file").uppercase(Locale.US)
    }

    fun fileFact(name: String, bytes: Long): String = "${fileLabel(name)} · ${sizeText(bytes)}"

    fun pageFact(url: String): String = "Page · ${host(url)}"

    fun linkFact(url: String): String = "Link · ${host(url)}"

    /** True when the item belongs in the given bot's private library. */
    fun visibleTo(item: LibraryEntry, botId: Long): Boolean = botId <= 0L || item.botId == botId

    fun typeMatches(item: LibraryEntry, kind: String): Boolean = kind == ALL || item.kind == kind

    fun searchMatches(item: LibraryEntry, botName: String, query: String): Boolean {
        val q = query.trim()
        if (q.isEmpty()) return true
        return item.title.contains(q, ignoreCase = true) || botName.contains(q, ignoreCase = true)
    }

    /** Filter by type and search words (title or bot name), newest first. */
    fun filterEntries(items: List<LibraryEntry>, kind: String, query: String, botNames: Map<Long, String>): List<LibraryEntry> =
        items.filter { typeMatches(it, kind) && searchMatches(it, botNames[it.botId] ?: "Rook", query) }
            .sortedWith(compareByDescending<LibraryEntry> { it.at }.thenByDescending { it.id })

    fun counts(items: List<LibraryEntry>): Map<String, Int> {
        val out = HashMap<String, Int>()
        out[ALL] = items.size
        for (k in listOf(FILE, PAGE, IMAGE, LINK, RESULT)) out[k] = items.count { it.kind == k }
        return out
    }

    private fun startOfDay(ms: Long): Calendar = Calendar.getInstance().apply {
        timeInMillis = ms
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }

    /** Recency group for an item: Today, Yesterday, This week or Earlier (local time). */
    fun groupFor(at: Long, now: Long): String {
        val today = startOfDay(now)
        val yesterday = startOfDay(now).apply { add(Calendar.DAY_OF_YEAR, -1) }
        val weekStart = startOfDay(now).apply { add(Calendar.DAY_OF_YEAR, -6) }
        return when {
            at >= today.timeInMillis -> "Today"
            at >= yesterday.timeInMillis -> "Yesterday"
            at >= weekStart.timeInMillis -> "This week"
            else -> "Earlier"
        }
    }

    /** Newest first inside each group; empty groups are left out. */
    fun grouped(items: List<LibraryEntry>, now: Long): List<Pair<String, List<LibraryEntry>>> {
        val sorted = items.sortedWith(compareByDescending<LibraryEntry> { it.at }.thenByDescending { it.id })
        val out = mutableListOf<Pair<String, List<LibraryEntry>>>()
        for (g in groupOrder) {
            val rows = sorted.filter { groupFor(it.at, now) == g }
            if (rows.isNotEmpty()) out.add(g to rows)
        }
        return out
    }

    /** Pinned items are shown in their own row and not repeated in the recency groups. */
    fun pinned(items: List<LibraryEntry>): List<LibraryEntry> =
        items.filter { it.pinned }.sortedWith(compareByDescending<LibraryEntry> { it.at }.thenByDescending { it.id })

    fun unpinned(items: List<LibraryEntry>): List<LibraryEntry> = items.filter { !it.pinned }

    fun kindOf(name: String): String = when (name.substringAfterLast('.', "").lowercase(Locale.US)) {
        "png", "jpg", "jpeg", "webp", "gif", "bmp" -> IMAGE
        "pdf", "docx", "md", "txt", "rtf", "json", "yaml", "yml" -> DOC
        "xlsx", "csv", "tsv" -> SHEET
        "pptx" -> SLIDE
        else -> OTHER
    }

    fun label(kind: String): String = when (kind) {
        IMAGE -> "Image"
        DOC -> "Doc"
        SHEET -> "Sheet"
        SLIDE -> "Slide"
        LINK -> "Link"
        else -> "File"
    }

    fun extractLinks(text: String): List<String> =
        Regex("https?://[^\\s<>\"')]+").findAll(text).map { it.value.trimEnd('.', ',', ';', ':') }.toList()

    fun preview(kind: String, name: String, text: String): String {
        when (kind) {
            IMAGE -> {
                val dims = Regex("^(\\d+)\\s*x\\s*(\\d+)$").find(text.trim())
                return if (dims != null) "Image ${dims.groupValues[1]} x ${dims.groupValues[2]}" else "Picture: $name"
            }
            LINK -> return text.trim().take(120)
            else -> {
                val one = text.replace(Regex("\\s+"), " ").trim()
                return if (one.isEmpty()) label(kind).uppercase(Locale.US) + " file" else one.take(120)
            }
        }
    }

    /** Newest first; optional kind chip and bot filter. */
    fun filter(items: List<LibraryItem>, kind: String, botId: Long): List<LibraryItem> =
        items.filter { (kind == ALL || it.kind == kind) && (botId <= 0L || it.botId == botId) }
            .sortedWith(compareByDescending<LibraryItem> { it.at }.thenBy { it.title })

    fun fromFile(file: File, botId: Long, botName: String, at: Long, text: String): LibraryItem {
        val kind = kindOf(file.name)
        return LibraryItem("file:" + file.name, file.name, kind, botId, botName, at, file, null, preview(kind, file.name, text))
    }

    fun fromLink(url: String, text: String, botId: Long, botName: String, at: Long): LibraryItem =
        LibraryItem("link:$url@$at", url, LINK, botId, botName, at, null, url, preview(LINK, url, text))
}

/** Remembers which bot is selected in Normal mode, so Bots and Main agree without a DB write. */
object BotPrefs {
    private const val FILE = "rook_bots"
    private const val KEY = "active_bot_id"
    fun active(context: Context, fallback: Long = BotRules.ROOK_ID): Long =
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getLong(KEY, fallback)
    fun setActive(context: Context, id: Long) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putLong(KEY, id).apply()
    }
}

/** Short bottom sheet used by "Save as skill": name and steps prefilled, both editable, one Save button. */
object SkillDialog {
    fun show(activity: MainActivity, palette: Palette, draft: SkillDraft, botName: String, onSave: (String, String) -> String) {
        val d = activity.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(16), dp(18), dp(16))
            background = Ui.sheetBackground(palette, d)
        }
        fun label(t: String) = TextView(activity).apply {
            text = t; textSize = 13f; setTextColor(palette.textSecondary)
            setPadding(0, dp(9), 0, dp(3))
        }
        fun edit(hint: String, value: String, multiline: Boolean) = EditText(activity).apply {
            this.hint = hint
            setText(value)
            textSize = 14f
            setTextColor(palette.inputText)
            setHintTextColor(palette.inputHint)
            background = Ui.gradient(d, palette.inputFill, palette.inputFill, palette.inputStroke, 1f, 10f)
            setPadding(dp(10), dp(8), dp(10), dp(8))
            if (multiline) {
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
                minLines = 4; gravity = Gravity.TOP
            } else isSingleLine = true
        }
        box.addView(TextView(activity).apply {
            text = "Save as skill for $botName"
            textSize = 17f
            setTextColor(palette.textPrimary)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        })
        val nameIn = edit("Skill name", draft.name, false)
        box.addView(label("Name"))
        box.addView(nameIn)
        val stepsIn = edit("Steps in plain words", draft.steps, true)
        box.addView(label("Steps"))
        box.addView(stepsIn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(150)))
        val save = Button(activity).apply {
            text = "Save"
            textSize = 14f
            isAllCaps = false
        }
        Ui.primaryButton(save, palette, d, 12f)
        box.addView(save, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(14) })
        val dialog = android.app.Dialog(activity)
        dialog.setContentView(box)
        dialog.window?.apply {
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            setGravity(Gravity.BOTTOM)
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
        }
        save.setOnClickListener {
            val msg = onSave(nameIn.text.toString(), stepsIn.text.toString())
            if (msg.startsWith("Error")) {
                stepsIn.error = msg.removePrefix("Error: ")
            } else dialog.dismiss()
        }
        dialog.show()
    }
}
