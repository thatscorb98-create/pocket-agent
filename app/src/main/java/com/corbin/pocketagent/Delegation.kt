package com.corbin.pocketagent

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.UUID

/** Rules for handing a piece of a job from one bot to another bot. Kept pure so they are unit tested. */
object DelegationRules {
    const val RECORD_PREFIX = "dlg-"
    const val ACTIVE_LIMIT = 3
    const val MAX_DEPTH = 2
    const val PIECE_TIMEOUT_MS = 60_000L
    const val JOIN_TIMEOUT_MS = 65_000L
    const val MAX_TASK_CHARS = 2000
    const val MAX_TEXT_CHARS = 6000
    const val MAX_RESULT_CHARS = 4000
    const val MAX_FILES = 8

    fun isRecord(id: String): Boolean = id.startsWith(RECORD_PREFIX)

    /** Small plain-text files handed to a bot can be included in the task message on the phone (no read_file tool). */
    fun isTextFile(name: String): Boolean =
        name.substringAfterLast('.', "").lowercase(Locale.US) in setOf("txt", "md", "csv", "tsv", "json", "log", "yml", "yaml", "xml", "html")

    fun recordId(pieceId: String): String = RECORD_PREFIX + pieceId

    fun pieceIdFromRecord(id: String): String = if (isRecord(id)) id.removePrefix(RECORD_PREFIX) else id

    fun oneLine(text: String, max: Int = 80): String {
        val clean = text.replace(Regex("\\s+"), " ").trim()
        return if (clean.length <= max) clean else clean.take(max - 1).trimEnd() + "…"
    }

    fun filesFrom(a: JSONObject): List<String> {
        val out = mutableListOf<String>()
        val arr = a.optJSONArray("files")
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val v = arr.opt(i)?.toString()?.trim().orEmpty()
                if (v.isNotEmpty()) out.add(v)
            }
        } else {
            val s = a.optString("files", "").trim()
            if (s.isNotEmpty()) out.addAll(s.split(",").map { it.trim() }.filter { it.isNotEmpty() })
        }
        return out.take(MAX_FILES)
    }

    /** Finds an active bot by id or name. Never returns the caller itself. */
    fun resolveBot(bots: List<Bot>, wanted: String, callerBotId: Long? = null): Bot? {
        val raw = wanted.trim().removePrefix("@")
        if (raw.isEmpty()) return null
        val lower = raw.lowercase(Locale.US)
        val found = bots.firstOrNull { it.id.toString() == raw }
            ?: bots.firstOrNull { it.name.trim().lowercase(Locale.US) == lower }
        if (found == null || found.archived) return null
        if (callerBotId != null && found.id == callerBotId) return null
        return found
    }

    /** Only the task, supplied text and file names cross to the target's own chat. Never the caller's chat. */
    fun contextMessage(callerName: String, task: String, text: String, files: List<String>): String {
        val lines = mutableListOf("Task from ${callerName.ifBlank { "another bot" }}:", task.trim())
        val body = text.trim()
        if (body.isNotEmpty()) {
            lines.add("")
            lines.add("Text you were given:")
            lines.add(if (body.length > MAX_TEXT_CHARS) body.take(MAX_TEXT_CHARS) + "\n…" else body)
        }
        val names = files.map { it.trim() }.filter { it.isNotEmpty() }.take(MAX_FILES)
        if (names.isNotEmpty()) {
            lines.add("")
            lines.add("Files in Rook's folder you were given: " + names.joinToString(", ") + " (small text files are included in the text you were given; other files are in the folder).")
        }
        lines.add("")
        lines.add("Complete this piece with your own tools and reply with the result as plain text. You see only your own memory, not the caller's chat.")
        return lines.joinToString("\n")
    }

    data class Check(val ok: Boolean, val error: String = "", val target: Bot? = null, val task: String = "", val text: String = "", val files: List<String> = emptyList())

    fun validate(
        bots: List<Bot>,
        callerBotId: Long,
        targetWanted: String,
        task: String,
        text: String = "",
        files: List<String> = emptyList(),
        depth: Int = 0,
        lineage: List<Long> = emptyList(),
        activeCount: Int = 0,
        isNormal: Boolean = true,
        isIncognito: Boolean = false
    ): Check {
        if (!isNormal || isIncognito) return Check(false, "Error: delegation is off in Abliterated mode. Nothing was handed out.")
        if (activeCount >= ACTIVE_LIMIT) {
            return Check(false, "Error: hand-off cap reached ($ACTIVE_LIMIT pieces at once). Join existing pieces with join_delegations before handing out more.")
        }
        if (depth >= MAX_DEPTH) {
            return Check(false, "Error: depth limit reached (max $MAX_DEPTH). This bot was handed a piece and cannot hand it onward again.")
        }
        val cleanTask = task.replace(Regex("\\s+"), " ").trim()
        if (cleanTask.isEmpty()) return Check(false, "Error: a hand-off needs a plain task.")
        if (cleanTask.length > MAX_TASK_CHARS) return Check(false, "Error: the task is too long (max $MAX_TASK_CHARS characters).")
        val rawTarget = targetWanted.trim()
        if (rawTarget.isEmpty()) return Check(false, "Error: a hand-off needs a bot name or id.")
        val lower = rawTarget.removePrefix("@").lowercase(Locale.US)
        val candidate = bots.firstOrNull { it.id.toString() == rawTarget }
            ?: bots.firstOrNull { it.name.trim().lowercase(Locale.US) == lower }
        if (candidate == null || candidate.archived) {
            return Check(false, "Error: no active bot named \"${oneLine(rawTarget, 40)}\". Ask Corbin to check Bots, or pick another bot.")
        }
        if (candidate.id == callerBotId) return Check(false, "Error: ${candidate.name} cannot hand a piece to itself. Pick another bot.")
        if (lineage.contains(candidate.id)) {
            return Check(false, "Error: loop refused. ${candidate.name} already has this piece in its chain. Pick another bot.")
        }
        return Check(true, target = candidate, task = cleanTask, text = text, files = files.map { it.trim() }.filter { it.isNotEmpty() }.take(MAX_FILES))
    }

    fun makeRecord(piece: DelegationPiece): SyncRecord {
        val files = JSONArray()
        for (f in piece.files) files.put(f)
        val lineage = JSONArray()
        for (id in piece.lineage) lineage.put(id)
        val data = JSONObject().apply {
            put("type", "delegation")
            put("pieceId", piece.pieceId)
            put("callerBotId", piece.callerBotId)
            put("callerName", piece.callerName)
            put("targetBotId", piece.targetBotId)
            put("targetName", piece.targetName)
            put("task", piece.task)
            put("text", piece.text)
            put("files", files)
            put("status", piece.status)
            put("result", piece.result)
            put("error", piece.error)
            put("depth", piece.depth)
            put("parentId", piece.parentId)
            put("lineage", lineage)
            put("createdAt", piece.createdAt)
            put("updatedAt", piece.updatedAt)
            put("finishedAt", piece.finishedAt)
        }
        return SyncRecord(recordId(piece.pieceId), maxOf(1L, piece.updatedAt), false, data)
    }

    /** Reads a dlg- sync record back into the fields the UI and joins need. Null for any other record. */
    fun parseRecord(record: SyncRecord): DelegationView? {
        if (!isRecord(record.id)) return null
        val d = record.data
        val type = d.optString("type", "delegation")
        if (type != "delegation") return null
        val pieceId = d.optString("pieceId", pieceIdFromRecord(record.id)).ifBlank { pieceIdFromRecord(record.id) }
        val files = mutableListOf<String>()
        d.optJSONArray("files")?.let { arr -> for (i in 0 until arr.length()) files.add(arr.optString(i)) }
        val lineage = mutableListOf<Long>()
        d.optJSONArray("lineage")?.let { arr -> for (i in 0 until arr.length()) lineage.add(arr.optLong(i)) }
        return DelegationView(
            recordId = record.id,
            pieceId = pieceId,
            callerBotId = d.optLong("callerBotId", 0L),
            callerName = d.optString("callerName", ""),
            targetBotId = d.optLong("targetBotId", 0L),
            targetName = d.optString("targetName", "bot").ifBlank { "bot" },
            task = d.optString("task", ""),
            text = d.optString("text", ""),
            files = files,
            status = d.optString("status", "running").ifBlank { "running" },
            result = d.optString("result", ""),
            error = d.optString("error", ""),
            depth = d.optInt("depth", 0),
            parentId = d.optString("parentId", ""),
            lineage = lineage,
            createdAt = d.optLong("createdAt", record.updatedAt),
            updatedAt = d.optLong("updatedAt", record.updatedAt),
            finishedAt = d.optLong("finishedAt", 0L),
            timeoutMs = PIECE_TIMEOUT_MS
        )
    }

    /** Small chat line: which bot took which piece and its state. */
    fun handoffLine(v: DelegationView): String = handoffLine(v.targetName, v.task, v.status)

    fun handoffLine(targetName: String, task: String, status: String): String {
        val suffix = when (status) {
            "running" -> ""
            "done" -> " · done"
            "timeout" -> " · timed out"
            "cancelled" -> " · stopped"
            else -> " · failed"
        }
        return "→ ${targetName.ifBlank { "bot" }} took: ${oneLine(task, 70)}$suffix"
    }

    /** Joined result text the caller can keep working on. */
    fun joinText(pieces: List<DelegationView>): String {
        if (pieces.isEmpty()) return "No hand-offs to join."
        val done = pieces.filter { it.status != "running" }
        val running = pieces.filter { it.status == "running" }
        val lines = mutableListOf<String>()
        if (done.isNotEmpty()) {
            lines.add("Joined ${done.size} hand-off result${if (done.size == 1) "" else "s"}:")
            done.forEachIndexed { i, p ->
                lines.add("[${i + 1}] ${p.targetName.ifBlank { "bot" }} — ${p.status} — piece: ${oneLine(p.task, 70)}")
                when (p.status) {
                    "done" -> lines.add(p.result.trim().ifEmpty { "(no result text)" })
                    "timeout" -> lines.add(p.result.trim().ifEmpty { "Timed out after ${maxOf(1, p.timeoutMs / 1000)} s." })
                    else -> lines.add(p.result.trim().ifEmpty { p.error.ifBlank { "The hand-off did not finish." } })
                }
                lines.add("")
            }
            while (lines.isNotEmpty() && lines.last().isEmpty()) lines.removeAt(lines.lastIndex)
        }
        if (running.isNotEmpty()) {
            if (lines.isNotEmpty()) lines.add("")
            for (p in running) lines.add("Hand-off to ${p.targetName.ifBlank { "bot" }} (piece ${p.pieceId}) is still running. Call join_delegations again to collect it.")
        }
        return lines.joinToString("\n")
    }
}

/** One handed-out piece, read from a dlg- record or built by the session. */
data class DelegationView(
    val recordId: String,
    val pieceId: String,
    val callerBotId: Long,
    val callerName: String,
    val targetBotId: Long,
    val targetName: String,
    val task: String,
    val text: String,
    val files: List<String>,
    val status: String,
    val result: String,
    val error: String,
    val depth: Int,
    val parentId: String,
    val lineage: List<Long>,
    val createdAt: Long,
    val updatedAt: Long,
    val finishedAt: Long,
    val timeoutMs: Long = DelegationRules.PIECE_TIMEOUT_MS
)

/** Runtime piece used by DelegationSession. */
data class DelegationPiece(
    val pieceId: String,
    val callerBotId: Long,
    val callerName: String,
    val targetBotId: Long,
    val targetName: String,
    val task: String,
    val text: String,
    val files: List<String>,
    var status: String,
    var result: String,
    var error: String,
    val depth: Int,
    val parentId: String,
    val lineage: List<Long>,
    val createdAt: Long,
    var updatedAt: Long,
    var finishedAt: Long,
    val timeoutMs: Long,
    val done: CompletableDeferred<Unit> = CompletableDeferred()
) {
    @Volatile var cancelled: Boolean = false
    @Volatile var job: Job? = null

    fun view(): DelegationView = DelegationView(
        recordId = DelegationRules.recordId(pieceId),
        pieceId = pieceId,
        callerBotId = callerBotId,
        callerName = callerName,
        targetBotId = targetBotId,
        targetName = targetName,
        task = task,
        text = text,
        files = files,
        status = status,
        result = result,
        error = error,
        depth = depth,
        parentId = parentId,
        lineage = lineage,
        createdAt = createdAt,
        updatedAt = updatedAt,
        finishedAt = finishedAt,
        timeoutMs = timeoutMs
    )
}

/** Tool-facing operations scoped to one bot at one depth with its chain of callers. */
interface DelegationOps {
    suspend fun delegate(target: String, task: String, text: String, files: List<String>, wait: Boolean, parentId: String): String
    suspend fun join(ids: List<String>, waitMs: Long): String
}

class ScopedDelegationOps(
    private val session: DelegationSession,
    private val callerBotId: Long,
    private val callerName: String,
    private val depth: Int,
    private val lineage: List<Long>,
    private val parentId: String
) : DelegationOps {
    override suspend fun delegate(target: String, task: String, text: String, files: List<String>, wait: Boolean, parentId: String): String =
        session.delegate(callerBotId, callerName, target, task, text, files, wait, depth, lineage, parentId.ifBlank { this.parentId })

    override suspend fun join(ids: List<String>, waitMs: Long): String = session.join(ids, waitMs)
}

/**
 * One turn's delegation table. At most 3 active pieces, depth 2, loop refusal by lineage,
 * 60 s timeout per piece, and join that returns usable text. Abliterated never creates or runs one.
 */
class DelegationSession(
    private val scope: CoroutineScope,
    private val botsProvider: () -> List<Bot>,
    private val runPiece: suspend (DelegationPiece, Int, List<Long>) -> String,
    private val publish: (SyncRecord) -> Unit = {},
    private val onChange: (SyncRecord) -> Unit = {},
    private val isNormal: () -> Boolean = { true },
    private val isIncognito: () -> Boolean = { false },
    private val timeoutMs: Long = DelegationRules.PIECE_TIMEOUT_MS,
    private val joinTimeoutMs: Long = DelegationRules.JOIN_TIMEOUT_MS,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val newId: () -> String = { "${System.currentTimeMillis()}-${UUID.randomUUID().toString().replace("-", "").take(6)}" }
) {
    private val lock = Any()
    private val active = LinkedHashMap<String, DelegationPiece>()
    @Volatile private var closed = false

    fun activeCount(): Int = synchronized(lock) { active.size }

    fun activePieces(): List<DelegationView> = synchronized(lock) { active.values.map { it.view() } }

    private fun allowed(): Boolean = !isIncognito() && isNormal()

    suspend fun delegate(
        callerBotId: Long,
        callerName: String,
        target: String,
        task: String,
        text: String = "",
        files: List<String> = emptyList(),
        wait: Boolean = true,
        depth: Int = 0,
        lineage: List<Long> = emptyList(),
        parentId: String = ""
    ): String {
        if (closed) return "Error: this turn is finished; nothing was handed out."
        val now = clock()
        val count = synchronized(lock) { active.size }
        val check = DelegationRules.validate(
            bots = botsProvider(),
            callerBotId = callerBotId,
            targetWanted = target,
            task = task,
            text = text,
            files = files,
            depth = depth,
            lineage = lineage,
            activeCount = count,
            isNormal = isNormal(),
            isIncognito = isIncognito()
        )
        if (!check.ok) return check.error
        val bot = check.target!!
        val pieceId = newId()
        val chain = (lineage + callerBotId + bot.id).distinct()
        val piece = DelegationPiece(
            pieceId = pieceId,
            callerBotId = callerBotId,
            callerName = callerName.ifBlank { "another bot" },
            targetBotId = bot.id,
            targetName = bot.name,
            task = check.task,
            text = check.text,
            files = check.files,
            status = "running",
            result = "",
            error = "",
            depth = depth + 1,
            parentId = parentId,
            lineage = chain,
            createdAt = now,
            updatedAt = now,
            finishedAt = 0L,
            timeoutMs = timeoutMs
        )
        synchronized(lock) { active[pieceId] = piece }
        publishPiece(piece)

        val job = scope.launch {
            var status = "done"
            var result = ""
            var error = ""
            try {
                val out = withTimeoutOrNull(timeoutMs) { runPiece(piece, piece.depth, piece.lineage) }
                if (piece.cancelled) {
                    status = "cancelled"
                    result = "The hand-off was stopped before it finished."
                    error = "cancelled"
                } else if (out == null) {
                    status = "timeout"
                    result = "Timed out after ${maxOf(1L, timeoutMs / 1000)} s."
                    error = "timeout"
                } else {
                    val textOut = out.trim()
                    if (textOut.isEmpty() || textOut.startsWith("I stopped after") || textOut.startsWith("Error:")) {
                        status = "failed"
                        result = textOut.ifEmpty { "The target bot returned no result." }
                        error = textOut.ifEmpty { "empty result" }
                    } else {
                        status = "done"
                        result = if (textOut.length > DelegationRules.MAX_RESULT_CHARS) textOut.take(DelegationRules.MAX_RESULT_CHARS) + "\n…" else textOut
                    }
                }
            } catch (e: TimeoutCancellationException) {
                status = "timeout"
                result = "Timed out after ${maxOf(1L, timeoutMs / 1000)} s."
                error = "timeout"
            } catch (e: CancellationException) {
                status = if (piece.cancelled || closed) "cancelled" else "failed"
                result = if (status == "cancelled") "The hand-off was stopped before it finished." else "The handed-out piece was cancelled."
                error = status
                if (!closed && !piece.cancelled) throw e
            } catch (e: Exception) {
                status = "failed"
                error = e.message ?: "unknown error"
                result = "The handed-out piece failed: $error"
            } finally {
                synchronized(lock) {
                    piece.status = status
                    piece.result = result
                    piece.error = error
                    piece.finishedAt = clock()
                    piece.updatedAt = piece.finishedAt
                    piece.job = null
                }
                publishPiece(piece)
                piece.done.complete(Unit)
            }
        }
        piece.job = job

        if (!wait) {
            return "Started hand-off to ${piece.targetName} (piece $pieceId) on: ${DelegationRules.oneLine(piece.task, 80)}\nUse join_delegations to collect its result."
        }
        return join(listOf(pieceId), joinTimeoutMs)
    }

    private fun publishPiece(piece: DelegationPiece) {
        if (!allowed()) return
        val rec = DelegationRules.makeRecord(piece)
        try { publish(rec) } catch (e: Exception) { }
        try { onChange(rec) } catch (e: Exception) { }
    }

    suspend fun join(ids: List<String>, waitMs: Long = joinTimeoutMs): String {
        if (!allowed()) return "Error: delegation is off in Abliterated mode. Nothing was joined."
        val selected: List<DelegationPiece> = synchronized(lock) {
            if (ids.isNotEmpty()) {
                ids.mapNotNull { id -> active[DelegationRules.pieceIdFromRecord(id)] }.distinctBy { it.pieceId }
            } else {
                active.values.toList()
            }
        }
        if (selected.isEmpty()) return if (ids.isNotEmpty()) "No matching hand-offs are waiting to be joined." else "No hand-offs to join."
        val ms = waitMs.coerceIn(0L, 120_000L)
        if (selected.any { it.status == "running" }) {
            withTimeoutOrNull(ms) {
                for (p in selected) if (p.status == "running") p.done.await()
            }
        }
        val views = selected.map { it.view() }
        synchronized(lock) {
            for (v in views) if (v.status != "running") active.remove(v.pieceId)
        }
        return DelegationRules.joinText(views)
    }

    fun shutdown() {
        closed = true
        val list = synchronized(lock) {
            val copy = active.values.toList()
            active.clear()
            copy
        }
        for (p in list) {
            p.cancelled = true
            try { p.job?.cancel() } catch (e: Exception) { }
        }
    }
}
