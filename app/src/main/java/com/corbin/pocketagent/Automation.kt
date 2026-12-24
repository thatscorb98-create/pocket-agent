package com.corbin.pocketagent

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit

/** One repeating multi-step task: gather a source, compare/summarize with the model, notify. */
data class AutomationTask(
    val id: Long,
    val title: String,
    val kind: String,
    val source: String,
    val instruction: String,
    val intervalMinutes: Long,
    val state: String,
    val createdAt: Long,
    val lastRunAt: Long,
    val lastStatus: String,
    val lastResult: String,
    val nextRunAt: Long
)

/** One run of a task, kept in the run history. */
data class AutomationRun(
    val id: Long,
    val taskId: Long,
    val startedAt: Long,
    val finishedAt: Long,
    val status: String,
    val snapshot: String,
    val result: String,
    val steps: String
)

object AutomationKind {
    const val PAGE = "page"
    const val GMAIL = "gmail"
    fun label(kind: String): String = when (kind) {
        GMAIL -> "Gmail search"
        else -> "Web page"
    }
}

object AutomationState {
    const val ACTIVE = "active"
    const val PAUSED = "paused"
}

object AutomationRunStatus {
    const val QUEUED = "queued"
    const val GATHERING = "gathering"
    const val GATHERED = "gathered"
    const val DONE = "done"
    const val FAILED = "failed"
    fun label(status: String): String = when (status) {
        QUEUED, GATHERING -> "Running"
        GATHERED -> "Comparing"
        DONE -> "Done"
        FAILED -> "Failed"
        else -> status.ifBlank { "Never ran" }
    }
}

/** Storage for automation tasks and run history. The app uses SQLite; unit tests use the in-memory store. */
interface AutomationStore {
    fun addAutomation(title: String, kind: String, source: String, instruction: String, intervalMinutes: Long, nextRunAt: Long, at: Long): Long
    fun automations(): List<AutomationTask> // newest first
    fun automation(id: Long): AutomationTask?
    fun updateAutomationState(id: Long, state: String)
    fun updateAutomationNextRun(id: Long, nextRunAt: Long)
    fun updateAutomationAfterRun(id: Long, runAt: Long, status: String, result: String, nextRunAt: Long)
    fun deleteAutomation(id: Long)
    fun addAutomationRun(taskId: Long, startedAt: Long): Long
    fun updateAutomationRun(id: Long, status: String, snapshot: String?, result: String?, steps: String?, finishedAt: Long)
    fun automationRun(id: Long): AutomationRun?
    fun automationRuns(taskId: Long, limit: Int = 20): List<AutomationRun> // newest first
    fun previousAutomationSnapshot(taskId: Long, excludeRunId: Long): String
}

class InMemoryAutomationStore : AutomationStore {
    private val taskList = mutableListOf<AutomationTask>()
    private val runList = mutableListOf<AutomationRun>()
    private var tSeq = 0L
    private var rSeq = 0L

    override fun addAutomation(title: String, kind: String, source: String, instruction: String, intervalMinutes: Long, nextRunAt: Long, at: Long): Long {
        val id = ++tSeq
        taskList.add(AutomationTask(id, title, kind, source, instruction, intervalMinutes, AutomationState.ACTIVE, at, 0L, "", "", nextRunAt))
        return id
    }

    override fun automations(): List<AutomationTask> = taskList.sortedWith(compareByDescending<AutomationTask> { it.createdAt }.thenByDescending { it.id })

    override fun automation(id: Long): AutomationTask? = taskList.firstOrNull { it.id == id }

    private fun replace(t: AutomationTask) {
        val i = taskList.indexOfFirst { it.id == t.id }
        if (i >= 0) taskList[i] = t
    }

    override fun updateAutomationState(id: Long, state: String) {
        automation(id)?.let { replace(it.copy(state = state)) }
    }

    override fun updateAutomationNextRun(id: Long, nextRunAt: Long) {
        automation(id)?.let { replace(it.copy(nextRunAt = nextRunAt)) }
    }

    override fun updateAutomationAfterRun(id: Long, runAt: Long, status: String, result: String, nextRunAt: Long) {
        automation(id)?.let { replace(it.copy(lastRunAt = runAt, lastStatus = status, lastResult = result, nextRunAt = nextRunAt)) }
    }

    override fun deleteAutomation(id: Long) {
        taskList.removeAll { it.id == id }
        runList.removeAll { it.taskId == id }
    }

    override fun addAutomationRun(taskId: Long, startedAt: Long): Long {
        val id = ++rSeq
        runList.add(AutomationRun(id, taskId, startedAt, 0L, AutomationRunStatus.QUEUED, "", "", ""))
        return id
    }

    override fun updateAutomationRun(id: Long, status: String, snapshot: String?, result: String?, steps: String?, finishedAt: Long) {
        val i = runList.indexOfFirst { it.id == id }
        if (i < 0) return
        val r = runList[i]
        runList[i] = r.copy(
            status = status,
            snapshot = snapshot ?: r.snapshot,
            result = result ?: r.result,
            steps = steps ?: r.steps,
            finishedAt = if (finishedAt > 0) finishedAt else r.finishedAt
        )
    }

    override fun automationRun(id: Long): AutomationRun? = runList.firstOrNull { it.id == id }

    override fun automationRuns(taskId: Long, limit: Int): List<AutomationRun> =
        runList.filter { it.taskId == taskId }.sortedWith(compareByDescending<AutomationRun> { it.startedAt }.thenByDescending { it.id }).take(limit)

    override fun previousAutomationSnapshot(taskId: Long, excludeRunId: Long): String =
        runList.filter { it.taskId == taskId && it.id != excludeRunId && it.snapshot.isNotBlank() }
            .sortedWith(compareByDescending<AutomationRun> { it.startedAt }.thenByDescending { it.id })
            .firstOrNull()?.snapshot.orEmpty()
}

/** Pure rules for automation tasks. Unit-testable without Android. */
object AutomationRules {
    const val MIN_INTERVAL_MIN = 15L
    const val MAX_TASKS = 10
    val STEPS = listOf("1 Gather the source", "2 Compare and summarize", "3 Notify you")

    fun validate(title: String, kind: String, source: String, instruction: String, intervalMinutes: Long): String? {
        if (title.trim().isEmpty()) return "Add a short title for the task."
        if (kind != AutomationKind.PAGE && kind != AutomationKind.GMAIL) return "Pick Web page or Gmail search as the source."
        val src = source.trim()
        if (src.isEmpty()) return if (kind == AutomationKind.GMAIL) "Add a Gmail search, for example from:alerts@example.com." else "Add the web page address to check."
        if (kind == AutomationKind.PAGE) {
            val lower = src.lowercase(Locale.US)
            if (!lower.startsWith("http://") && !lower.startsWith("https://")) return "The web page address must start with http:// or https://."
        }
        if (instruction.trim().isEmpty()) return "Say what Rook should report or watch for."
        if (instruction.trim().length > 400) return "Keep the instruction under 400 characters."
        if (intervalMinutes < MIN_INTERVAL_MIN) return "Tasks need at least 15 minutes between runs."
        if (intervalMinutes > 7 * 24 * 60) return "That repeat time is too long. Keep it under 7 days."
        return null
    }

    fun nextRun(now: Long, intervalMinutes: Long): Long = now + intervalMinutes * 60_000L

    /** Normalizes snapshot text so small whitespace or case changes do not count as a change. */
    fun normalizeSnapshot(text: String): String =
        text.lowercase(Locale.US).replace(Regex("\\s+"), " ").trim()

    fun isSame(previous: String, current: String): Boolean =
        normalizeSnapshot(previous) == normalizeSnapshot(current)

    fun changeLabel(previous: String, current: String): String = when {
        previous.isBlank() -> "first run"
        isSame(previous, current) -> "unchanged"
        else -> "changed"
    }

    fun comparePrompt(task: AutomationTask, previous: String, current: String): String {
        val first = previous.isBlank()
        val sb = StringBuilder()
        sb.append("You are Rook running a background task for Corbin.\n")
        sb.append("Task: ").append(task.title.trim()).append('\n')
        sb.append("What Corbin wants to know: ").append(task.instruction.trim()).append("\n")
        sb.append("Source (").append(AutomationKind.label(task.kind)).append("): ").append(task.source.trim()).append("\n\n")
        if (first) {
            sb.append("This is the first run, so there is nothing to compare with yet.\n")
        } else {
            sb.append("Previous snapshot:\n").append(previous.take(6000)).append("\n\n")
            sb.append("Current snapshot:\n").append(current.take(6000)).append("\n\n")
            sb.append("Compare the two snapshots. Say plainly at the start whether anything changed (\"Changed:\" or \"No change.\").\n")
        }
        if (first) sb.append("Current snapshot:\n").append(current.take(6000)).append("\n\n")
        sb.append("Write a short plain-text result for Corbin: at most 2 sentences plus any exact values you found (for example a price, a headline or a sender). " +
            "Never invent values that are not in the snapshot. If the snapshot has nothing useful, say that plainly.")
        return sb.toString()
    }

    fun scheduleLabel(task: AutomationTask): String =
        "Every ${task.intervalMinutes} min" + if (task.state == AutomationState.PAUSED) " (paused)" else ""

    fun timeLabel(at: Long): String {
        if (at <= 0L) return "Never"
        return SimpleDateFormat("MMM d, HH:mm", Locale.US).format(Date(at))
    }
}

data class AutomationCreateResult(val ok: Boolean, val id: Long, val message: String)

/** Task rules shared by the UI and the agent tools. WorkManager calls are injected so this is unit-testable. */
class AutomationController(
    private val store: AutomationStore,
    private val enqueue: (taskId: Long, delayMs: Long) -> Unit = { _, _ -> },
    private val cancelTask: (taskId: Long) -> Unit = {},
    private val clock: () -> Long = { System.currentTimeMillis() }
) {
    fun create(title: String, kind: String, source: String, instruction: String, intervalMinutes: Long): AutomationCreateResult {
        val err = AutomationRules.validate(title, kind, source, instruction, intervalMinutes)
        if (err != null) return AutomationCreateResult(false, -1L, err)
        if (store.automations().size >= AutomationRules.MAX_TASKS) {
            return AutomationCreateResult(false, -1L, "You already have ${AutomationRules.MAX_TASKS} tasks. Delete one before you add another.")
        }
        val now = clock()
        val next = AutomationRules.nextRun(now, intervalMinutes)
        val id = store.addAutomation(title.trim(), kind, source.trim(), instruction.trim(), intervalMinutes, next, now)
        enqueue(id, next - now)
        val label = AutomationRules.timeLabel(next)
        return AutomationCreateResult(
            true, id,
            "Created task #$id \"${title.trim()}\". Runs every $intervalMinutes minutes; next run $label. Steps: ${AutomationRules.STEPS.joinToString(" -> ")}."
        )
    }

    fun pause(id: Long): String {
        val t = store.automation(id) ?: return "Task #$id was not found."
        if (t.state == AutomationState.PAUSED) return "Task #$id is already paused."
        cancelTask(id)
        store.updateAutomationState(id, AutomationState.PAUSED)
        return "Paused task #$id. Its history and last result are kept."
    }

    fun resume(id: Long): String {
        val t = store.automation(id) ?: return "Task #$id was not found."
        if (t.state == AutomationState.ACTIVE) return "Task #$id is already running on its schedule."
        val now = clock()
        val next = AutomationRules.nextRun(now, t.intervalMinutes)
        store.updateAutomationState(id, AutomationState.ACTIVE)
        store.updateAutomationNextRun(id, next)
        enqueue(id, next - now)
        return "Resumed task #$id. Next run ${AutomationRules.timeLabel(next)}."
    }

    fun runNow(id: Long): String {
        val t = store.automation(id) ?: return "Task #$id was not found."
        if (t.intervalMinutes < AutomationRules.MIN_INTERVAL_MIN) return "Tasks need at least 15 minutes between runs."
        enqueue(id, 0L)
        return "Started task #$id \"${t.title}\" now. The result will appear here and as a notification."
    }

    fun delete(id: Long): String {
        val t = store.automation(id) ?: return "Task #$id was not found."
        cancelTask(id)
        store.deleteAutomation(id)
        return "Deleted task #$id \"${t.title}\" and its run history."
    }

    /** Called by the notify step: records the result and schedules the next run when the task is active. */
    fun onFinished(task: AutomationTask, runAt: Long, status: String, result: String): Long {
        val now = clock()
        val next = if (task.state == AutomationState.ACTIVE) AutomationRules.nextRun(now, task.intervalMinutes) else task.nextRunAt
        store.updateAutomationAfterRun(task.id, runAt, status, result, next)
        if (task.state == AutomationState.ACTIVE) enqueue(task.id, next - now)
        return next
    }

    fun historyText(task: AutomationTask, limit: Int = 5): String {
        val runs = store.automationRuns(task.id, limit)
        if (runs.isEmpty()) return "No runs yet for \"${task.title}\"."
        return runs.joinToString("\n") { r ->
            val whenAt = AutomationRules.timeLabel(if (r.finishedAt > 0) r.finishedAt else r.startedAt)
            val res = r.result.ifBlank { if (r.status == AutomationRunStatus.QUEUED || r.status == AutomationRunStatus.GATHERING) "(still running)" else "(no result)" }
            "- $whenAt [${AutomationRunStatus.label(r.status)}] ${res.replace(Regex("\\s+"), " ").take(300)}"
        }
    }
}

/** WorkManager wiring for automation tasks. Each run is a chain: Gather -> Compare -> Notify. */
object AutomationScheduler {
    const val TAG_PREFIX = "automation_task_"
    private const val TAG = "RookTask"

    private fun controller(context: Context): AutomationController {
        JobApp.context = context.applicationContext
        return AutomationController(
            store = MemoryDb(context.applicationContext),
            enqueue = { taskId, delayMs -> enqueueChain(context, taskId, delayMs) },
            cancelTask = { taskId ->
                runCatching { WorkManager.getInstance(context.applicationContext).cancelAllWorkByTag(TAG_PREFIX + taskId) }
            }
        )
    }

    fun create(context: Context, title: String, kind: String, source: String, instruction: String, intervalMinutes: Long): AutomationCreateResult =
        controller(context).create(title, kind, source, instruction, intervalMinutes)

    fun pause(context: Context, taskId: Long): String = controller(context).pause(taskId)
    fun resume(context: Context, taskId: Long): String = controller(context).resume(taskId)
    fun runNow(context: Context, taskId: Long): String = controller(context).runNow(taskId)
    fun delete(context: Context, taskId: Long): String = controller(context).delete(taskId)

    /** Creates a run row and enqueues the chained work. Returns the run id, or -1 when it could not start. */
    fun enqueueChain(context: Context, taskId: Long, delayMs: Long): Long {
        val ctx = context.applicationContext
        JobApp.context = ctx
        return try {
            val db = MemoryDb(ctx)
            val runId = db.addAutomationRun(taskId, System.currentTimeMillis())
            val input = workDataOf("task_id" to taskId, "run_id" to runId)
            val tag = TAG_PREFIX + taskId
            val gather = OneTimeWorkRequestBuilder<GatherWorker>()
                .setInputData(input)
                .setInitialDelay(delayMs.coerceAtLeast(0L), TimeUnit.MILLISECONDS)
                .addTag(tag)
                .build()
            val compare = OneTimeWorkRequestBuilder<CompareWorker>()
                .setInputData(input)
                .addTag(tag)
                .build()
            val notify = OneTimeWorkRequestBuilder<NotifyWorker>()
                .setInputData(input)
                .addTag(tag)
                .build()
            val wm = WorkManager.getInstance(ctx)
            wm.beginUniqueWork("automation_${taskId}_run_$runId", ExistingWorkPolicy.KEEP, gather)
                .then(compare)
                .then(notify)
                .enqueue()
            Log.i(TAG, "TASK ENQUEUED task=$taskId run=$runId delayMs=$delayMs")
            runId
        } catch (e: Exception) {
            Log.i(TAG, "TASK ENQUEUE failed task=$taskId: ${e.message}")
            -1L
        }
    }
}

/** Step 1: read the source (web page text or Gmail search) and save it as the run snapshot. */
class GatherWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        JobApp.context = applicationContext
        val taskId = inputData.getLong("task_id", -1L)
        val runId = inputData.getLong("run_id", -1L)
        val db = MemoryDb(applicationContext)
        val task = db.automation(taskId) ?: return Result.success()
        val run = db.automationRun(runId) ?: return Result.success()
        if (run.status != AutomationRunStatus.QUEUED) return Result.success()
        db.updateAutomationRun(runId, AutomationRunStatus.GATHERING, null, null, "gather: running", 0L)
        Log.i(TAG, "TASK GATHER start task=$taskId run=$runId kind=${task.kind}")
        try {
            val snapshot = withContext(Dispatchers.IO) { gatherSource(applicationContext, task) }
            db.updateAutomationRun(runId, AutomationRunStatus.GATHERED, snapshot.take(20000), null, "gather: ok (${snapshot.length} chars)", 0L)
            Log.i(TAG, "TASK GATHER ok run=$runId chars=${snapshot.length}")
        } catch (e: Exception) {
            val msg = "Could not read the source: ${e.message ?: "unknown error"}"
            db.updateAutomationRun(runId, AutomationRunStatus.FAILED, null, msg, "gather: failed", System.currentTimeMillis())
            Log.i(TAG, "TASK GATHER failed run=$runId: $msg")
        }
        return Result.success()
    }

    companion object {
        private const val TAG = "RookTask"

        suspend fun gatherSource(context: Context, task: AutomationTask): String {
            return when (task.kind) {
                AutomationKind.GMAIL -> {
                    val messages = GmailClient.forContext(context).search(task.source, 8)
                    if (messages.isEmpty()) {
                        "Gmail search \"${task.source}\" returned no messages."
                    } else {
                        messages.joinToString("\n\n") { m ->
                            "From: ${m.from}\nDate: ${m.date}\nSubject: ${m.subject}\n${m.snippet}"
                        }
                    }
                }
                else -> {
                    val url = task.source.trim()
                    val info = BackgroundWeb.fetchPage(url)
                    if (info.error != null) throw Exception(info.error)
                    "URL: ${info.url}\nTitle: ${info.title}\n\n${info.text}"
                }
            }
        }
    }
}

/** Step 2: compare the new snapshot with the previous one and ask the model for a short result. */
class CompareWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        JobApp.context = applicationContext
        val taskId = inputData.getLong("task_id", -1L)
        val runId = inputData.getLong("run_id", -1L)
        val db = MemoryDb(applicationContext)
        val run = db.automationRun(runId) ?: return Result.success()
        if (run.status != AutomationRunStatus.GATHERED) return Result.success()
        val task = db.automation(taskId) ?: return Result.success()
        val previous = db.previousAutomationSnapshot(taskId, runId)
        val label = AutomationRules.changeLabel(previous, run.snapshot)
        Log.i(TAG, "TASK COMPARE start task=$taskId run=$runId change=$label")
        try {
            val prompt = AutomationRules.comparePrompt(task, previous, run.snapshot)
            val result = askModel(prompt)
            db.updateAutomationRun(runId, AutomationRunStatus.DONE, null, result, "${run.steps}; compare: $label", System.currentTimeMillis())
            Log.i(TAG, "TASK COMPARE ok run=$runId change=$label result=${result.take(160).replace("\n", " | ")}")
        } catch (e: Exception) {
            val msg = "Compare failed: ${e.message ?: "unknown error"}"
            db.updateAutomationRun(runId, AutomationRunStatus.FAILED, null, msg, "${run.steps}; compare: failed", System.currentTimeMillis())
            Log.i(TAG, "TASK COMPARE failed run=$runId: $msg")
        }
        return Result.success()
    }

    private suspend fun askModel(prompt: String): String {
        val endpoints = BuiltInKeys.normalEndpoints()
        if (endpoints.isEmpty()) throw Exception("this build has no built-in model key")
        val client = ModelClient()
        var last: Exception? = null
        for (ep in endpoints) {
            try {
                return client.chat(
                    ep,
                    "You are Rook, Corbin's careful background assistant. Use only the snapshot text you are given. Never invent values.",
                    listOf(ChatMessage("user", prompt))
                )
            } catch (e: Exception) {
                last = e
            }
        }
        throw last ?: Exception("no model answered")
    }

    companion object {
        private const val TAG = "RookTask"
    }
}

/** Step 3: post a real notification, record the result and queue the next run. */
class NotifyWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        JobApp.context = applicationContext
        val taskId = inputData.getLong("task_id", -1L)
        val runId = inputData.getLong("run_id", -1L)
        val db = MemoryDb(applicationContext)
        val run = db.automationRun(runId) ?: return Result.success()
        val task = db.automation(taskId) ?: return Result.success()
        val result = run.result.ifBlank { "The task finished but gave no result." }
        val brief = JobText.brief(result)
        val notified = Notifier.postTaskResult(applicationContext, taskId, runId, task.title, brief)
        val steps = (run.steps + if (notified) "; notified" else "; notification skipped").trimStart(';', ' ')
        db.updateAutomationRun(runId, run.status, null, null, steps, if (run.finishedAt > 0) run.finishedAt else System.currentTimeMillis())
        Log.i(TAG, "TASK NOTIFY run=$runId notified=$notified result=${result.take(160).replace("\n", " | ")}")
        val controller = AutomationController(
            store = db,
            enqueue = { id, delayMs -> AutomationScheduler.enqueueChain(applicationContext, id, delayMs) },
            cancelTask = { id -> runCatching { WorkManager.getInstance(applicationContext).cancelAllWorkByTag(AutomationScheduler.TAG_PREFIX + id) } }
        )
        controller.onFinished(task, run.startedAt, run.status, result)
        return Result.success()
    }

    companion object {
        private const val TAG = "RookTask"
    }
}
