package com.corbin.pocketagent

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class Fact(val id: Long, val text: String, val learnedAt: Long, val source: String)
data class TaskItem(val id: Long, val text: String, val status: String, val done: String, val updatedAt: Long)
data class Note(val id: Long, val text: String, val createdAt: Long)

object TaskStatus {
    const val OPEN = "open"
    const val WORKING = "working"
    const val DONE = "done"
    const val FAILED = "failed"
    fun isOpen(s: String) = s == OPEN || s == WORKING
}

/** Storage behind the memory. The app uses SQLite on the phone; tests use the in-memory version. */
interface MemoryBackend {
    fun addFact(text: String, source: String, at: Long): Long
    fun facts(): List<Fact> // newest first
    fun deleteFact(id: Long)
    fun addTask(text: String, at: Long): Long
    fun openTasks(): List<TaskItem> // newest first
    fun updateTask(id: Long, status: String, done: String, at: Long)
    fun addMessage(role: String, content: String, at: Long)
    fun recentMessages(limit: Int): List<ChatMessage> // oldest first
    fun addNote(text: String, at: Long)
    fun notes(): List<Note> // newest first

    // Per-bot shelf. Defaults keep the old single-shelf behaviour for in-memory tests.
    fun addFactFor(botId: Long, text: String, source: String, at: Long): Long = addFact(text, source, at)
    fun factsFor(botId: Long): List<Fact> = facts()
    fun addTaskFor(botId: Long, text: String, at: Long): Long = addTask(text, at)
    fun openTasksFor(botId: Long): List<TaskItem> = openTasks()
    fun addMessageFor(botId: Long, role: String, content: String, at: Long) = addMessage(role, content, at)
    fun recentMessagesFor(botId: Long, limit: Int): List<ChatMessage> = recentMessages(limit)
}

class InMemoryBackend : MemoryBackend {
    private data class StoredFact(val id: Long, val text: String, val source: String, val at: Long)
    private data class StoredTask(val id: Long, var text: String, var status: String, var done: String, var at: Long)
    private data class StoredMessage(val role: String, val content: String)
    private data class StoredNote(val id: Long, val text: String, val at: Long)

    private val factList = mutableListOf<StoredFact>()
    private val taskList = mutableListOf<StoredTask>()
    private val messageList = mutableListOf<StoredMessage>()
    private val noteList = mutableListOf<StoredNote>()
    private var factSeq = 0L
    private var taskSeq = 0L
    private var noteSeq = 0L

    override fun addFact(text: String, source: String, at: Long): Long {
        val id = ++factSeq
        factList.add(StoredFact(id, text, source, at))
        return id
    }

    override fun facts(): List<Fact> =
        factList.sortedWith(compareByDescending<StoredFact> { it.at }.thenByDescending { it.id })
            .map { Fact(it.id, it.text, it.at, it.source) }

    override fun deleteFact(id: Long) {
        factList.removeAll { it.id == id }
    }

    override fun addTask(text: String, at: Long): Long {
        val id = ++taskSeq
        taskList.add(StoredTask(id, text, TaskStatus.OPEN, "", at))
        return id
    }

    override fun openTasks(): List<TaskItem> =
        taskList.filter { TaskStatus.isOpen(it.status) }
            .sortedWith(compareByDescending<StoredTask> { it.at }.thenByDescending { it.id })
            .map { TaskItem(it.id, it.text, it.status, it.done, it.at) }

    override fun updateTask(id: Long, status: String, done: String, at: Long) {
        val t = taskList.firstOrNull { it.id == id } ?: return
        t.status = status
        t.done = done
        t.at = at
    }

    override fun addMessage(role: String, content: String, at: Long) {
        messageList.add(StoredMessage(role, content))
    }

    override fun recentMessages(limit: Int): List<ChatMessage> =
        messageList.takeLast(limit).map { ChatMessage(it.role, it.content) }

    override fun addNote(text: String, at: Long) {
        noteList.add(StoredNote(++noteSeq, text, at))
    }

    override fun notes(): List<Note> =
        noteList.sortedWith(compareByDescending<StoredNote> { it.at }.thenByDescending { it.id })
            .map { Note(it.id, it.text, it.at) }
}

/**
 * Durable memory rules. Every write is skipped in Abliterated (incognito) mode.
 * The prompt block is small: at most 15 facts and the open tasks, under ~600 tokens.
 */
class MemoryService(
    private val backend: MemoryBackend,
    private val incognito: () -> Boolean = { false },
    val botId: Long = BotRules.ROOK_ID,
    private val clock: () -> Long = { System.currentTimeMillis() }
) {
    fun isIncognito(): Boolean = incognito()

    fun remember(text: String, source: String = "chat"): String {
        if (incognito()) return "Not saved: incognito mode writes nothing to memory."
        val clean = text.trim().replace(Regex("\\s+"), " ").take(MAX_FACT_CHARS)
        if (clean.isEmpty()) return "Nothing to remember: the text was empty."
        val existing = backend.factsFor(botId).firstOrNull { it.text.equals(clean, ignoreCase = true) }
        if (existing != null) return "Already remembered: $clean"
        backend.addFactFor(botId, clean, source, clock())
        SyncHooks.saved()
        return "Remembered: $clean"
    }

    fun recall(query: String): List<String> {
        if (incognito()) return emptyList()
        val q = tokens(query).distinct()
        val ranked = rankFacts(backend.factsFor(botId), query)
        val hits = if (q.isEmpty()) ranked else ranked.filter { f -> tokens(f.text).any { it in q } }
        return hits.take(RECALL_LIMIT).map { it.text }
    }

    fun recallText(query: String): String {
        if (incognito()) return "Memory is off in incognito mode. Nothing is read or written."
        val hits = recall(query)
        if (hits.isEmpty()) return "No matching facts in memory."
        return hits.joinToString("\n") { "- $it" }
    }

    fun facts(): List<Fact> = if (incognito()) emptyList() else backend.factsFor(botId)

    fun deleteFact(id: Long): Boolean {
        if (incognito()) return false
        backend.deleteFact(id)
        SyncHooks.saved()
        return true
    }

    /** Writes a new task as open before any model call. Null in incognito mode. */
    fun startTask(text: String): Long? {
        if (incognito()) return null
        val clean = text.trim()
        if (clean.isEmpty()) return null
        return backend.addTaskFor(botId, clean.take(MAX_TASK_CHARS), clock())
    }

    fun touchTask(id: Long?, status: String, step: String) {
        if (id == null || incognito()) return
        backend.updateTask(id, status, step.take(300), clock())
    }

    fun finishTask(id: Long?, status: String, summary: String) {
        if (id == null || incognito()) return
        backend.updateTask(id, status, summary.take(300), clock())
    }

    fun openTasks(): List<TaskItem> = if (incognito()) emptyList() else backend.openTasksFor(botId)

    fun saveMessage(role: String, content: String) {
        if (incognito()) return
        backend.addMessageFor(botId, role, content.take(MAX_MESSAGE_CHARS), clock())
    }

    fun recentMessages(limit: Int = 40): List<ChatMessage> =
        if (incognito()) emptyList() else backend.recentMessagesFor(botId, limit)

    /** One short line per session so a new session can catch up fast. */
    fun logSession() {
        if (incognito()) return
        val msgs = backend.recentMessagesFor(botId, 1000)
        if (msgs.isEmpty()) return
        val lastUser = msgs.lastOrNull { it.role == "user" }?.content?.replace(Regex("\\s+"), " ")?.take(80) ?: ""
        val open = backend.openTasksFor(botId).size
        val line = "Session: ${msgs.size} messages, $open open task(s), last ask: $lastUser"
        backend.addNote(line, clock())
    }

    /** System prompt addition for the start of every turn. Empty in incognito mode. */
    fun promptBlock(query: String): String {
        if (incognito()) return ""
        val facts = rankFacts(backend.factsFor(botId), query).take(PROMPT_FACTS)
        val tasks = backend.openTasksFor(botId).take(PROMPT_TASKS)
        if (facts.isEmpty() && tasks.isEmpty()) return ""
        val sb = StringBuilder()
        if (facts.isNotEmpty()) {
            sb.append("What you remember about Corbin (most relevant first):\n")
            for (f in facts) {
                sb.append("- ").append(f.text)
                sb.append(" (learned ").append(day(f.learnedAt)).append(", from ").append(f.source).append(")\n")
            }
        }
        if (tasks.isNotEmpty()) {
            sb.append("Open tasks from earlier (not finished yet):\n")
            for (t in tasks) {
                sb.append("- [").append(t.status).append("] ").append(t.text)
                if (t.done.isNotBlank()) sb.append(" (last step: ").append(t.done).append(")")
                sb.append("\n")
            }
        }
        var out = sb.toString().trim()
        if (out.length > MAX_PROMPT_CHARS) {
            out = out.take(MAX_PROMPT_CHARS).substringBeforeLast('\n', out.take(MAX_PROMPT_CHARS)).trim()
        }
        return out
    }

    companion object {
        const val PROMPT_FACTS = 15
        const val PROMPT_TASKS = 10
        const val RECALL_LIMIT = 5
        const val MAX_FACT_CHARS = 200
        const val MAX_TASK_CHARS = 300
        const val MAX_MESSAGE_CHARS = 4000
        const val MAX_PROMPT_CHARS = 2200 // about 550 tokens

        private val STOP = setOf(
            "the", "and", "for", "that", "this", "with", "what", "when", "where", "who", "why", "how",
            "are", "was", "were", "you", "your", "his", "her", "have", "has", "had", "did", "does",
            "can", "could", "would", "should", "about", "from", "they", "them", "then", "than", "into",
            "please", "tell", "give", "make", "just", "like", "want", "need", "know", "remember"
        )

        fun tokens(text: String): List<String> =
            text.lowercase(Locale.US).split(Regex("[^a-z0-9]+")).filter { it.length > 1 && it !in STOP }

        /** Keyword overlap ranking. Ties go to the newest fact (backend order). */
        fun rankFacts(facts: List<Fact>, query: String): List<Fact> {
            val q = tokens(query).distinct()
            if (q.isEmpty()) return facts
            return facts.sortedByDescending { f ->
                val ft = tokens(f.text).toSet()
                q.count { it in ft }
            }
        }

        private fun day(at: Long): String =
            SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(at))
    }
}
