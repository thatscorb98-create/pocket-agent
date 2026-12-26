package com.corbin.pocketagent

import android.content.Context
import android.util.Log
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.CoroutineWorker
import androidx.work.workDataOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.TimeUnit

/** One scheduled job row, stored in SQLite so it survives an app kill and a reboot. */
data class ScheduledJob(
    val id: Long,
    val uniqueName: String,
    val whenText: String,
    val what: String,
    val runAt: Long,
    val periodic: Boolean,
    val intervalMinutes: Long,
    val nextRunAt: Long,
    val active: Boolean,
    val createdAt: Long
)

/** One finished job result waiting to be put in the chat. */
data class JobResult(
    val id: Long,
    val jobId: Long,
    val jobText: String,
    val resultText: String,
    val createdAt: Long,
    val delivered: Boolean,
    val notified: Boolean
)

/** Storage for scheduled jobs and their results. The app uses SQLite; tests use a fake. */
interface JobStore {
    fun addJob(uniqueName: String, whenText: String, what: String, runAt: Long, periodic: Boolean, intervalMinutes: Long, nextRunAt: Long, at: Long): Long
    fun activeJobs(): List<ScheduledJob> // newest first
    fun job(id: Long): ScheduledJob?
    fun activeCount(): Int
    fun updateNextRun(id: Long, nextRunAt: Long)
    fun deactivateJob(id: Long)
    fun addResult(jobId: Long, jobText: String, resultText: String, at: Long): Long
    fun pendingResults(): List<JobResult>
    fun result(id: Long): JobResult?
    fun markResultDelivered(id: Long)
    fun markResultNotified(id: Long)
}

/** Rules for jobs. These are the hard caps. */
object JobRules {
    const val MAX_ACTIVE_JOBS = 5
    const val MIN_ONCE_DELAY_MS = 15 * 60 * 1000L
    const val MIN_PERIODIC_MINUTES = 15L
    const val MAX_STEPS = 5
    const val TIME_CAP_MS = 90_000L
    // Local debug test build only: lets the emulator proof use a short wait.
    // Release builds always require at least 15 minutes.
    const val TEST_MIN_ONCE_DELAY_MS = 15_000L

    fun minOnceDelayMs(fastTest: Boolean): Long = if (fastTest) TEST_MIN_ONCE_DELAY_MS else MIN_ONCE_DELAY_MS
}

sealed class WhenParse {
    data class Ok(val runAt: Long, val periodic: Boolean, val intervalMinutes: Long, val normalized: String) : WhenParse()
    data class Error(val message: String) : WhenParse()
}

/** Reads plain time phrases. Pure, so unit tests can check every case. */
object TimePhrase {
    private val HOUR_MIN = Regex("^(\\d{1,2}):(\\d{2})$")

    fun parse(whenText: String, now: Long, zone: TimeZone = TimeZone.getDefault(), fastTest: Boolean = false): WhenParse {
        val raw = whenText.trim().lowercase(Locale.US).replace(Regex("\\s+"), " ")
        val minDelay = JobRules.minOnceDelayMs(fastTest)
        if (raw.isEmpty()) return WhenParse.Error(NEED_TIME)

        Regex("^in (\\d+) ?(second|seconds|sec|secs|minute|minutes|min|mins|hour|hours|hr|hrs)$").matchEntire(raw)?.let { m ->
            val n = m.groupValues[1].toLongOrNull() ?: return WhenParse.Error(NEED_TIME)
            val unit = m.groupValues[2]
            val delayMs = when {
                unit.startsWith("sec") -> n * 1000L
                unit.startsWith("min") -> n * 60_000L
                else -> n * 3_600_000L
            }
            if (n <= 0) return WhenParse.Error("Pick a time in the future.")
            if (delayMs < minDelay) {
                return WhenParse.Error(
                    if (fastTest) "Scheduled jobs need at least 15 seconds in this test build."
                    else "Scheduled jobs need at least 15 minutes from now."
                )
            }
            val shown = when {
                unit.startsWith("sec") -> "in $n second" + (if (n == 1L) "" else "s")
                unit.startsWith("min") -> "in $n minute" + (if (n == 1L) "" else "s")
                else -> "in $n hour" + (if (n == 1L) "" else "s")
            }
            return WhenParse.Ok(now + delayMs, false, 0L, shown)
        }

        Regex("^today (\\d{1,2}):(\\d{2})$").matchEntire(raw)?.let { m ->
            val h = m.groupValues[1].toIntOrNull() ?: return WhenParse.Error(NEED_TIME)
            val min = m.groupValues[2].toIntOrNull() ?: return WhenParse.Error(NEED_TIME)
            if (h !in 0..23 || min !in 0..59) return WhenParse.Error("That clock time is not valid.")
            val runAt = atTime(now, zone, h, min, dayOffset = 0) ?: return WhenParse.Error("That clock time is not valid.")
            if (runAt <= now) return WhenParse.Error("That time has already passed today. Pick a later time.")
            if (runAt - now < minDelay) {
                return WhenParse.Error(
                    if (fastTest) "Scheduled jobs need at least 15 seconds in this test build."
                    else "Scheduled jobs need at least 15 minutes from now."
                )
            }
            return WhenParse.Ok(runAt, false, 0L, "today %02d:%02d".format(Locale.US, h, min))
        }

        Regex("^tomorrow (\\d{1,2}):(\\d{2})$").matchEntire(raw)?.let { m ->
            val h = m.groupValues[1].toIntOrNull() ?: return WhenParse.Error(NEED_TIME)
            val min = m.groupValues[2].toIntOrNull() ?: return WhenParse.Error(NEED_TIME)
            if (h !in 0..23 || min !in 0..59) return WhenParse.Error("That clock time is not valid.")
            val runAt = atTime(now, zone, h, min, dayOffset = 1) ?: return WhenParse.Error("That clock time is not valid.")
            if (runAt - now < minDelay) {
                return WhenParse.Error(
                    if (fastTest) "Scheduled jobs need at least 15 seconds in this test build."
                    else "Scheduled jobs need at least 15 minutes from now."
                )
            }
            return WhenParse.Ok(runAt, false, 0L, "tomorrow %02d:%02d".format(Locale.US, h, min))
        }

        Regex("^every day (\\d{1,2}):(\\d{2})$").matchEntire(raw)?.let { m ->
            val h = m.groupValues[1].toIntOrNull() ?: return WhenParse.Error(NEED_TIME)
            val min = m.groupValues[2].toIntOrNull() ?: return WhenParse.Error(NEED_TIME)
            if (h !in 0..23 || min !in 0..59) return WhenParse.Error("That clock time is not valid.")
            var runAt = atTime(now, zone, h, min, dayOffset = 0) ?: return WhenParse.Error("That clock time is not valid.")
            if (runAt <= now) runAt = atTime(now, zone, h, min, dayOffset = 1) ?: return WhenParse.Error("That clock time is not valid.")
            return WhenParse.Ok(runAt, true, 24L * 60L, "every day %02d:%02d".format(Locale.US, h, min))
        }

        Regex("^every (\\d+) ?(minute|minutes|min|mins|hour|hours|hr|hrs)$").matchEntire(raw)?.let { m ->
            val n = m.groupValues[1].toLongOrNull() ?: return WhenParse.Error(NEED_TIME)
            val unit = m.groupValues[2]
            val minutes = if (unit.startsWith("hour")) n * 60L else n
            if (minutes <= 0L) return WhenParse.Error("Pick a time in the future.")
            if (minutes < JobRules.MIN_PERIODIC_MINUTES) {
                return WhenParse.Error("Repeating jobs need at least 15 minutes between runs.")
            }
            val label = if (unit.startsWith("hour")) "every $n hour" + (if (n == 1L) "" else "s") else "every $n minute" + (if (n == 1L) "" else "s")
            return WhenParse.Ok(now + minutes * 60_000L, true, minutes, label)
        }

        return WhenParse.Error(NEED_TIME)
    }

    private fun atTime(now: Long, zone: TimeZone, hour: Int, minute: Int, dayOffset: Int): Long? {
        return try {
            val cal = Calendar.getInstance(zone, Locale.US)
            cal.timeInMillis = now
            cal.add(Calendar.DAY_OF_YEAR, dayOffset)
            cal.set(Calendar.HOUR_OF_DAY, hour)
            cal.set(Calendar.MINUTE, minute)
            cal.set(Calendar.SECOND, 0)
            cal.set(Calendar.MILLISECOND, 0)
            cal.timeInMillis
        } catch (e: Exception) {
            null
        }
    }

    const val NEED_TIME = "I could not read that time. Use a plain phrase like \"in 20 minutes\", \"today 09:00\" or \"every day 08:00\"."
}

/** WorkManager operations, behind an interface so the job cap and cancel rules can be tested. */
interface WorkOps {
    fun enqueueOnce(uniqueName: String, jobId: Long, delayMs: Long)
    fun enqueuePeriodic(uniqueName: String, jobId: Long, intervalMinutes: Long, delayMs: Long)
    fun cancel(uniqueName: String)
}

object WorkManagerOps : WorkOps {
    override fun enqueueOnce(uniqueName: String, jobId: Long, delayMs: Long) {
        val ctx = JobApp.context ?: return
        val req = OneTimeWorkRequestBuilder<JobWorker>()
            .setInitialDelay(delayMs.coerceAtLeast(0L), TimeUnit.MILLISECONDS)
            .setInputData(workDataOf("job_id" to jobId))
            .build()
        WorkManager.getInstance(ctx).enqueueUniqueWork(uniqueName, ExistingWorkPolicy.REPLACE, req)
    }

    override fun enqueuePeriodic(uniqueName: String, jobId: Long, intervalMinutes: Long, delayMs: Long) {
        val ctx = JobApp.context ?: return
        val mins = intervalMinutes.coerceAtLeast(JobRules.MIN_PERIODIC_MINUTES)
        val req = PeriodicWorkRequestBuilder<JobWorker>(mins, TimeUnit.MINUTES)
            .setInitialDelay(delayMs.coerceAtLeast(0L), TimeUnit.MILLISECONDS)
            .setInputData(workDataOf("job_id" to jobId))
            .build()
        WorkManager.getInstance(ctx).enqueueUniquePeriodicWork(uniqueName, ExistingPeriodicWorkPolicy.UPDATE, req)
    }

    override fun cancel(uniqueName: String) {
        val ctx = JobApp.context ?: return
        WorkManager.getInstance(ctx).cancelUniqueWork(uniqueName)
    }
}

/** Holds the app context for WorkManager calls. Set in MainActivity and JobWorker. */
object JobApp {
    @Volatile
    var context: Context? = null
}

class JobScheduler(
    private val store: JobStore,
    private val work: WorkOps = WorkManagerOps,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val fastTest: Boolean = false
) {
    suspend fun schedule(whenText: String, what: String): String {
        val cleanWhat = what.trim().replace(Regex("\\s+"), " ")
        if (cleanWhat.isEmpty()) return "Error: schedule_job needs a plain instruction of what to do."
        if (store.activeCount() >= JobRules.MAX_ACTIVE_JOBS) {
            return "You already have ${JobRules.MAX_ACTIVE_JOBS} active jobs. Cancel one before you add another."
        }
        val now = clock()
        val parsed = when (val p = TimePhrase.parse(whenText, now, fastTest = fastTest)) {
            is WhenParse.Ok -> p
            is WhenParse.Error -> return "Error: ${p.message}"
        }
        val name = "fixer_job_" + UUID.randomUUID().toString()
        val id = store.addJob(name, parsed.normalized, cleanWhat, parsed.runAt, parsed.periodic, parsed.intervalMinutes, parsed.runAt, now)
        try {
            if (parsed.periodic) {
                work.enqueuePeriodic(name, id, parsed.intervalMinutes, parsed.runAt - now)
            } else {
                work.enqueueOnce(name, id, parsed.runAt - now)
            }
        } catch (e: Exception) {
            store.deactivateJob(id)
            return "Error: could not schedule the job: ${e.message ?: "unknown error"}"
        }
        val next = JobText.formatNext(parsed.runAt)
        val repeat = if (parsed.periodic) " It repeats every ${parsed.intervalMinutes} minutes." else ""
        return "Scheduled job #$id: $cleanWhat. Runs ${parsed.normalized} (next: $next).$repeat Active jobs: ${store.activeCount()} of ${JobRules.MAX_ACTIVE_JOBS}."
    }

    fun cancel(job: ScheduledJob): String {
        try {
            work.cancel(job.uniqueName)
        } catch (e: Exception) {
        }
        store.deactivateJob(job.id)
        return "Cancelled job #${job.id}."
    }
}

/** Tool-facing scheduler. MainActivity sets the real functions; tests pass a fake JobOps. */
interface JobOps {
    suspend fun schedule(whenText: String, what: String): String
}

object JobBridge : JobOps {
    @Volatile
    var scheduleFn: (suspend (String, String) -> String)? = null

    @Volatile
    var permissionFn: (suspend () -> Boolean)? = null

    override suspend fun schedule(whenText: String, what: String): String {
        val fn = scheduleFn ?: return "Error: scheduled jobs are not ready. Go back to the chat and try again."
        val allowed = permissionFn?.invoke() ?: true
        val result = fn(whenText, what)
        if (!allowed && result.startsWith("Scheduled ")) {
            return "$result Notification permission is off, so the result will wait inside the app."
        }
        return result
    }
}

object JobText {
    fun formatNext(at: Long): String = SimpleDateFormat("MMM d, HH:mm", Locale.US).format(Date(at))

    fun formatNextLong(at: Long): String = SimpleDateFormat("EEE MMM d, HH:mm", Locale.US).format(Date(at))

    /** One short line for a notification title. */
    fun shortLine(text: String, max: Int = 64): String {
        val clean = text.replace(Regex("\\s+"), " ").trim()
        if (clean.isEmpty()) return "Scheduled job"
        return if (clean.length <= max) clean else clean.take(max - 1).trimEnd() + "\u2026"
    }

    /** Up to two sentences of the result for the notification body. */
    fun brief(text: String, max: Int = 220): String {
        val clean = text.replace(Regex("\\s+"), " ").trim()
        if (clean.isEmpty()) return "Finished."
        val sentences = clean.split(Regex("(?<=[.!?])\\s+"))
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .take(2)
            .joinToString(" ")
        val out = sentences.ifBlank { clean }
        return if (out.length <= max) out else out.take(max - 1).trimEnd() + "\u2026"
    }
}

/** Runs a job block with the hard 5-step and 90-second caps. */
class JobRunner(
    private val timeCapMs: Long = JobRules.TIME_CAP_MS
) {
    suspend fun run(maxSteps: Int = JobRules.MAX_STEPS, block: suspend (Int) -> String): String {
        val out = withTimeoutOrNull(timeCapMs) { block(maxSteps) }
        if (out == null) return "The job ran out of time after ${timeCapMs / 1000} seconds."
        return out.trim().ifBlank { "The job finished but gave no answer." }
    }
}

/** WorkManager worker: runs the normal agent loop with background-only tools, then stores and posts the result. */
class JobWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        JobApp.context = applicationContext
        val jobId = inputData.getLong("job_id", -1L)
        val db = MemoryDb(applicationContext)
        val job = db.job(jobId) ?: return Result.success()
        if (!job.active) return Result.success()
        Log.i(TAG, "JOB START id=${job.id} what=${job.what.take(80)} periodic=${job.periodic}")
        val resultText = try {
            JobRunner().run { steps ->
                runJobModel(applicationContext, db, job, steps)
            }
        } catch (e: Exception) {
            "Error: ${e.message ?: "the scheduled job failed"}"
        }
        val now = System.currentTimeMillis()
        val resultId = db.addResult(job.id, job.what, resultText, now)
        Log.i(TAG, "JOB DONE id=${job.id} resultId=$resultId text=${resultText.take(240).replace("\n", " | ")}")
        val allowed = Notifier.canNotify(applicationContext)
        if (allowed) {
            val posted = Notifier.postJobResult(applicationContext, resultId, job.what, JobText.brief(resultText))
            if (posted) db.markResultNotified(resultId)
        } else {
            Log.i(TAG, "JOB NOTIFY skipped: permission off, result waits in app resultId=$resultId")
        }
        if (job.periodic) {
            db.updateNextRun(job.id, now + job.intervalMinutes * 60_000L)
        } else {
            db.deactivateJob(job.id)
        }
        return Result.success()
    }

    private suspend fun runJobModel(context: Context, db: MemoryDb, job: ScheduledJob, steps: Int): String {
        val endpoints = BuiltInKeys.normalEndpoints()
        if (endpoints.isEmpty()) return "This build has no built-in model key, so the scheduled job could not run."
        val docsDir = context.getExternalFilesDir(android.os.Environment.DIRECTORY_DOCUMENTS) ?: File(context.filesDir, "documents")
        val files = FileStore(docsDir, File(context.cacheDir, "incognito_files")) { false }
        val memory = MemoryService(db, incognito = { false })
        val tools = ToolRunner(
            memory = memory,
            files = files,
            web = BackgroundWeb(),
            jobs = object : JobOps {
                override suspend fun schedule(whenText: String, what: String): String = "Error: a scheduled job cannot schedule another job."
            },
            background = true
        )
        val agent = Agent(ModelClient())
        return agent.run(
            endpoints = endpoints,
            maxSteps = steps,
            history = listOf(ChatMessage("user", job.what)),
            tools = tools,
            system = AgentPrompt.jobPrompt(job.what, memory.promptBlock(job.what)),
            onStepStart = { label -> Log.i(TAG, "JOB STEP: ${label.take(160)}") },
            onStepEnd = { label, ok, snippet ->
                Log.i(TAG, "JOB STEP END ok=$ok: ${label.take(160)}")
                if (snippet.isNotBlank()) Log.i(TAG, "JOB RESULT: ${snippet.take(280).replace("\n", " | ")}")
            }
        )
    }

    companion object {
        const val TAG = "FixerJob"
    }
}

/** Read-only web tools for a job while the app is closed. No WebView, so forms and clicks are refused plainly. */
class BackgroundWeb(
    private val fetcher: suspend (String) -> PageInfo = { url -> fetchPage(url) }
) : WebOps {
    @Volatile
    private var current: PageInfo? = null

    override suspend fun open(url: String): PageInfo {
        val info = fetcher(url)
        if (info.error == null) current = info
        return info
    }

    override suspend fun readPage(): String {
        val info = current ?: return "Error: no page is open in this job. Call open_url first."
        return "URL: ${info.url}\nTitle: ${info.title}\nVisible text:\n${info.text.take(4500)}"
    }

    override suspend fun click(target: String): String =
        "Error: clicking needs the in-app browser. A scheduled job can read pages while the app is closed, but cannot click or fill forms."

    override suspend fun typeInto(field: String, text: String): String =
        "Error: typing needs the in-app browser. A scheduled job can read pages while the app is closed, but cannot click or fill forms."

    override suspend fun scroll(direction: String): String {
        val info = current ?: return "Error: no page is open in this job. Call open_url first."
        return "Scheduled jobs read the whole page at once. Page text:\n${info.text.take(4500)}"
    }

    override suspend fun waitFor(ms: Long?, text: String?): String {
        if (ms != null) {
            kotlinx.coroutines.delay(ms.coerceIn(0L, 10_000L))
            return "Waited ${ms.coerceIn(0L, 10_000L)} ms."
        }
        val info = current ?: return "Error: no page is open in this job. Call open_url first."
        val t = text.orEmpty()
        return if (info.text.contains(t, ignoreCase = true)) "Found text \"$t\" on the page."
        else "Error: text \"$t\" was not found on the page."
    }

    override suspend fun goBack(): String = "Error: go_back needs the in-app browser, which is not open while the app is closed."

    override suspend fun describe(): String = readPage()

    override suspend fun uploadFile(field: String, file: File): String =
        "Error: uploading needs the in-app browser. A scheduled job cannot upload files while the app is closed."

    companion object {
        private val http = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()

        suspend fun fetchPage(url: String): PageInfo = withContext(Dispatchers.IO) {
            try {
                val req = Request.Builder().url(url)
                    .header("User-Agent", "Mozilla/5.0 (Linux; Android 14; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36")
                    .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                    .header("Accept-Language", "en-US,en;q=0.9")
                    .build()
                http.newCall(req).execute().use { resp ->
                    val raw = resp.body?.string().orEmpty()
                    val type = resp.header("Content-Type").orEmpty()
                    if (resp.code in listOf(401, 403, 407, 429, 451)) {
                        return@withContext PageInfo(url, "", "", "The page blocked Rook (HTTP ${resp.code}). Skip it and try another search result.")
                    }
                    if (resp.code !in 200..299) {
                        return@withContext PageInfo(url, "", "", "The page returned HTTP ${resp.code}. Try another search result.")
                    }
                    if (type.isNotBlank() && !type.contains("html") && !type.contains("text")) {
                        return@withContext PageInfo(url, "", "", "The link is not a text page ($type). Try another search result.")
                    }
                    val title = Regex("(?is)<title[^>]*>(.*?)</title>").find(raw)?.groupValues?.get(1)?.let(::decodeEntities)?.trim().orEmpty()
                    val text = htmlToText(raw)
                    val low = text.lowercase()
                    val wall = listOf("enable javascript", "verify you are human", "are you a robot", "captcha", "access denied", "checking your browser", "just a moment", "before you continue", "cookie preferences")
                    val blockedMark = wall.any { low.contains(it) }
                    if (title.isBlank() && text.isBlank()) {
                        return@withContext PageInfo(url, "", "", "The page had no readable text. Try another search result.")
                    }
                    if (blockedMark && text.length < 700) {
                        return@withContext PageInfo(url, "", "", "The page is a cookie wall or block page with little readable text. Try another search result.")
                    }
                    if (text.length < 80) {
                        return@withContext PageInfo(url, "", "", "The page had almost no readable text. Try another search result.")
                    }
                    PageInfo(url, title, text.take(6000), null)
                }
            } catch (e: Exception) {
                PageInfo(url, "", "", "Could not open the page: ${e.message ?: "network error"}")
            }
        }

        fun htmlToText(html: String): String {
            var s = html.replace(Regex("(?is)<(script|style|noscript|svg)[^>]*>.*?</\\1>"), " ")
            s = s.replace(Regex("(?i)<br\\s*/?>|</p>|</div>|</li>|</h[1-6]>|</tr>"), "\n")
            s = s.replace(Regex("(?s)<[^>]+>"), " ")
            s = decodeEntities(s)
            return s.lines().map { it.replace(Regex("[ \\t\\x0B\\f\\r]+"), " ").trim() }
                .filter { it.isNotEmpty() }.joinToString("\n").take(6000)
        }

        fun decodeEntities(s: String): String {
            var out = s.replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
                .replace("&quot;", "\"").replace("&#39;", "'").replace("&apos;", "'")
            out = Regex("&#(\\d+);").replace(out) { m -> m.groupValues[1].toIntOrNull()?.let { code -> String(Character.toChars(code)) } ?: m.value }
            return out
        }
    }
}

/** Saves the first-time notification prompt flag for scheduled jobs. */
object JobPrefs {
    private const val PREFS = "pocket_jobs"
    private const val K_ASKED = "notif_asked"

    fun notifAsked(context: Context): Boolean = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(K_ASKED, false)
    fun setNotifAsked(context: Context) { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(K_ASKED, true).apply() }
}
