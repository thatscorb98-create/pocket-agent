package com.corbin.pocketagent

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit

/** A saved alarm, timer or reminder. One-shot at an exact local time, or repeating. */
data class TimerItem(
    val id: Long,
    val text: String,
    val whenText: String,
    val kind: String, // once, daily, weekdays, weekly, minutes
    val intervalMinutes: Long = 0,
    val hour: Int = 0,
    val minute: Int = 0,
    val dayOfWeek: Int = 0, // 1 = Monday .. 7 = Sunday
    val fireAt: Long = 0,
    val nextFireAt: Long = 0,
    val enabled: Boolean = true,
    val createdAt: Long = 0,
    val lastFiredAt: Long = 0
)

sealed class TimerParse {
    data class Ok(
        val kind: String,
        val fireAt: Long,
        val intervalMinutes: Long,
        val hour: Int,
        val minute: Int,
        val dayOfWeek: Int,
        val normalized: String
    ) : TimerParse()
    data class Error(val message: String) : TimerParse()
}

/** Pure timer rules: reading plain time phrases and working out the next fire time. */
object TimerRules {
    const val MIN_REPEAT_MINUTES = 15L
    const val MAX_REPEAT_MINUTES = 7 * 24 * 60L
    const val MAX_WHAT_CHARS = 200

    private val DAYS = mapOf(
        "monday" to 1, "tuesday" to 2, "wednesday" to 3, "thursday" to 4,
        "friday" to 5, "saturday" to 6, "sunday" to 7
    )
    private val DAY_NAMES = listOf("", "Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday")

    /** Parses a clock like "3pm", "3:30 pm", "15:30". Returns hour and minute, or null. */
    private fun clock(raw: String): Pair<Int, Int>? {
        val m = Regex("^(\\d{1,2})(?::(\\d{2}))?\\s*(am|pm)?$").matchEntire(raw.trim()) ?: return null
        var h = m.groupValues[1].toIntOrNull() ?: return null
        val min = if (m.groupValues[2].isEmpty()) 0 else m.groupValues[2].toIntOrNull() ?: return null
        val ap = m.groupValues[3]
        if (min !in 0..59) return null
        if (ap.isEmpty()) {
            if (m.groupValues[2].isEmpty()) return null // a bare hour needs am/pm
            if (h !in 0..23) return null
        } else {
            if (h !in 1..12) return null
            h = when {
                ap == "am" && h == 12 -> 0
                ap == "pm" && h != 12 -> h + 12
                else -> h
            }
        }
        return h to min
    }

    private fun clockAt(now: Long, zone: TimeZone, dayOffset: Int, hour: Int, minute: Int): Long {
        val c = Calendar.getInstance(zone, Locale.US)
        c.timeInMillis = now
        c.add(Calendar.DAY_OF_YEAR, dayOffset)
        c.set(Calendar.HOUR_OF_DAY, hour)
        c.set(Calendar.MINUTE, minute)
        c.set(Calendar.SECOND, 0)
        c.set(Calendar.MILLISECOND, 0)
        return c.timeInMillis
    }

    /** Reads "in 20 minutes", "at 3pm", "tomorrow 09:00", "daily at 8am", "weekdays at 8am", "every monday at 9:00", "every 30 minutes", "2026-12-26 15:30". */
    fun parseWhen(whenText: String, now: Long, zone: TimeZone = TimeZone.getDefault()): TimerParse {
        val raw = whenText.trim().lowercase(Locale.US).replace(Regex("\\s+"), " ").trimEnd('.')
        if (raw.isEmpty()) return TimerParse.Error("Say when the timer should fire, for example \"in 20 minutes\" or \"at 3pm\".")

        Regex("^in (\\d+) ?(second|seconds|sec|secs|minute|minutes|min|mins|hour|hours|hr|hrs)$").matchEntire(raw)?.let { m ->
            val n = m.groupValues[1].toLongOrNull() ?: return TimerParse.Error("Say a number of minutes or hours.")
            val unit = m.groupValues[2]
            val delayMs = when {
                unit.startsWith("sec") -> n * 1000L
                unit.startsWith("min") -> n * 60_000L
                else -> n * 3_600_000L
            }
            if (n <= 0L) return TimerParse.Error("Pick a time in the future.")
            val shown = when {
                unit.startsWith("sec") -> "in $n second" + (if (n == 1L) "" else "s")
                unit.startsWith("min") -> "in $n minute" + (if (n == 1L) "" else "s")
                else -> "in $n hour" + (if (n == 1L) "" else "s")
            }
            return TimerParse.Ok("once", now + delayMs, 0L, 0, 0, 0, shown)
        }

        Regex("^at (.+)$").matchEntire(raw)?.let { m ->
            val c = clock(m.groupValues[1]) ?: return TimerParse.Error("That clock time is not valid. Try \"at 3pm\" or \"at 15:30\".")
            var at = clockAt(now, zone, 0, c.first, c.second)
            if (at <= now) at = clockAt(now, zone, 1, c.first, c.second)
            return TimerParse.Ok("once", at, 0L, 0, 0, 0, "at " + "%02d:%02d".format(Locale.US, c.first, c.second))
        }

        Regex("^(today|tomorrow) (?:at )?(.+)$").matchEntire(raw)?.let { m ->
            val c = clock(m.groupValues[2]) ?: return TimerParse.Error("That clock time is not valid. Try \"tomorrow at 8am\" or \"today 15:30\".")
            val offset = if (m.groupValues[1] == "today") 0 else 1
            val at = clockAt(now, zone, offset, c.first, c.second)
            if (at <= now) return TimerParse.Error("That time has already passed today. Pick a later time.")
            return TimerParse.Ok("once", at, 0L, 0, 0, 0, m.groupValues[1] + " %02d:%02d".format(Locale.US, c.first, c.second))
        }

        Regex("^(\\d{4})-(\\d{1,2})-(\\d{1,2})(?: at| )?(\\d{1,2}):(\\d{2})$").matchEntire(raw)?.let { m ->
            val y = m.groupValues[1].toIntOrNull() ?: return TimerParse.Error("That date is not valid.")
            val mo = m.groupValues[2].toIntOrNull() ?: return TimerParse.Error("That date is not valid.")
            val d = m.groupValues[3].toIntOrNull() ?: return TimerParse.Error("That date is not valid.")
            val h = m.groupValues[4].toIntOrNull() ?: return TimerParse.Error("That time is not valid.")
            val mi = m.groupValues[5].toIntOrNull() ?: return TimerParse.Error("That time is not valid.")
            if (mo !in 1..12 || d !in 1..31 || h !in 0..23 || mi !in 0..59) return TimerParse.Error("That date or time is not valid.")
            val c = Calendar.getInstance(zone, Locale.US)
            c.clear()
            c.set(y, mo - 1, d, h, mi, 0)
            val at = c.timeInMillis
            if (at <= now) return TimerParse.Error("That time has already passed. Pick a time in the future.")
            return TimerParse.Ok("once", at, 0L, 0, 0, 0, "%04d-%02d-%02d %02d:%02d".format(Locale.US, y, mo, d, h, mi))
        }

        Regex("^(?:every day|daily)(?: at)? (.+)$").matchEntire(raw)?.let { m ->
            val c = clock(m.groupValues[1]) ?: return TimerParse.Error("That clock time is not valid. Try \"daily at 8am\".")
            return TimerParse.Ok("daily", 0L, 0L, c.first, c.second, 0, "every day at %02d:%02d".format(Locale.US, c.first, c.second))
        }

        Regex("^(?:weekdays|every weekday)(?: at)? (.+)$").matchEntire(raw)?.let { m ->
            val c = clock(m.groupValues[1]) ?: return TimerParse.Error("That clock time is not valid. Try \"weekdays at 8am\".")
            return TimerParse.Ok("weekdays", 0L, 0L, c.first, c.second, 0, "weekdays at %02d:%02d".format(Locale.US, c.first, c.second))
        }

        Regex("^(?:weekly on|every) (monday|tuesday|wednesday|thursday|friday|saturday|sunday)(?: at)? (.+)$").matchEntire(raw)?.let { m ->
            val c = clock(m.groupValues[2]) ?: return TimerParse.Error("That clock time is not valid. Try \"every monday at 9am\".")
            val dow = DAYS[m.groupValues[1]] ?: 1
            return TimerParse.Ok("weekly", 0L, 0L, c.first, c.second, dow, "every ${m.groupValues[1]} at %02d:%02d".format(Locale.US, c.first, c.second))
        }

        Regex("^every (\\d+) ?(minute|minutes|min|mins)$").matchEntire(raw)?.let { m ->
            val n = m.groupValues[1].toLongOrNull() ?: return TimerParse.Error("Say how many minutes.")
            if (n < MIN_REPEAT_MINUTES) return TimerParse.Error("The shortest repeat is every $MIN_REPEAT_MINUTES minutes. For one reminder, say \"in 5 minutes\".")
            if (n > MAX_REPEAT_MINUTES) return TimerParse.Error("Keep the repeat under 7 days.")
            return TimerParse.Ok("minutes", 0L, n, 0, 0, 0, "every $n minutes")
        }

        return TimerParse.Error("I could not read that time. Try \"in 20 minutes\", \"at 3pm\", \"tomorrow 09:00\", \"daily at 8am\", \"weekdays at 8am\", \"every monday at 9:00\" or \"every 30 minutes\".")
    }

    /** Next fire time for a timer, strictly after [now] for repeating timers. */
    fun nextFire(kind: String, now: Long, fireAt: Long, intervalMinutes: Long, hour: Int, minute: Int, dayOfWeek: Int, zone: TimeZone = TimeZone.getDefault()): Long =
        when (kind) {
            "once" -> fireAt
            "minutes" -> now + intervalMinutes.coerceAtLeast(MIN_REPEAT_MINUTES) * 60_000L
            "daily" -> nextClock(now, zone, hour, minute) { true }
            "weekdays" -> nextClock(now, zone, hour, minute) { d -> d != Calendar.SATURDAY && d != Calendar.SUNDAY }
            "weekly" -> nextClock(now, zone, hour, minute) { d -> isoDay(d) == dayOfWeek }
            else -> fireAt
        }

    private fun isoDay(calendarDay: Int): Int = when (calendarDay) {
        Calendar.MONDAY -> 1
        Calendar.TUESDAY -> 2
        Calendar.WEDNESDAY -> 3
        Calendar.THURSDAY -> 4
        Calendar.FRIDAY -> 5
        Calendar.SATURDAY -> 6
        else -> 7
    }

    private fun nextClock(now: Long, zone: TimeZone, hour: Int, minute: Int, allowed: (Int) -> Boolean): Long {
        for (i in 0..8) {
            val c = Calendar.getInstance(zone, Locale.US)
            c.timeInMillis = now
            c.add(Calendar.DAY_OF_YEAR, i)
            c.set(Calendar.HOUR_OF_DAY, hour)
            c.set(Calendar.MINUTE, minute)
            c.set(Calendar.SECOND, 0)
            c.set(Calendar.MILLISECOND, 0)
            if (c.timeInMillis <= now) continue
            if (!allowed(c.get(Calendar.DAY_OF_WEEK))) continue
            return c.timeInMillis
        }
        return now + 24 * 60 * 60_000L
    }

    fun formatTime(at: Long, zone: TimeZone = TimeZone.getDefault()): String {
        val f = SimpleDateFormat("EEE MMM d, HH:mm", Locale.US)
        f.timeZone = zone
        return f.format(Date(at))
    }

    fun describe(t: TimerItem): String = when (t.kind) {
        "once" -> "once, " + formatTime(t.fireAt)
        "minutes" -> "every ${t.intervalMinutes} minutes"
        "daily" -> "every day at %02d:%02d".format(Locale.US, t.hour, t.minute)
        "weekdays" -> "weekdays at %02d:%02d".format(Locale.US, t.hour, t.minute)
        "weekly" -> "every ${DAY_NAMES.getOrElse(t.dayOfWeek) { "week" }} at %02d:%02d".format(Locale.US, t.hour, t.minute)
        else -> t.whenText
    }

    /** Plain confirmation the agent must give: what was set and exactly when it fires. */
    fun confirmLine(t: TimerItem, zone: TimeZone = TimeZone.getDefault()): String {
        val next = if (t.kind == "once") "once at " + formatTime(t.fireAt, zone) else describe(t) + ", next at " + formatTime(t.nextFireAt, zone)
        return "Timer #${t.id} set: ${t.text} ($next)."
    }

    /** Active timers with next fire times fixed after a reboot or app update. */
    fun rearm(timers: List<TimerItem>, now: Long, zone: TimeZone = TimeZone.getDefault()): List<TimerItem> =
        timers.filter { it.enabled }.map { t ->
            if (t.kind == "once") {
                if (t.fireAt <= now) t.copy(fireAt = now + 1_000L, nextFireAt = now + 1_000L) else t.copy(nextFireAt = t.fireAt)
            } else {
                val next = if (t.nextFireAt > now) t.nextFireAt else nextFire(t.kind, now, t.fireAt, t.intervalMinutes, t.hour, t.minute, t.dayOfWeek, zone)
                t.copy(nextFireAt = next)
            }
        }
}

/** Timer storage. MemoryDb implements it; tests use an in-memory fake. */
interface TimerStore {
    fun timers(): List<TimerItem>
    fun timer(id: Long): TimerItem?
    fun addTimer(t: TimerItem): Long
    fun updateTimer(t: TimerItem)
    fun setTimerEnabled(id: Long, enabled: Boolean)
    fun updateTimerNext(id: Long, nextFireAt: Long)
    fun markTimerFired(id: Long, at: Long)
    fun deleteTimer(id: Long)
}

/** Scheduling behind an interface so the rules can be tested without Android. */
interface TimerScheduleOps {
    /** Schedules a one-shot. Returns a plain note for the confirmation when it is not exact. */
    fun scheduleOnce(timerId: Long, at: Long): String
    fun scheduleRepeat(timerId: Long, at: Long)
    fun cancel(timerId: Long)
}

/** Fire one timer: post its notification, keep or delete it, and re-arm repeats. */
object TimerFiring {
    fun onFire(store: TimerStore, ops: TimerScheduleOps, id: Long, now: Long, zone: TimeZone = TimeZone.getDefault(), abliterated: Boolean = false): String {
        val t = store.timer(id) ?: return "gone"
        if (!t.enabled) return "off"
        if (abliterated) return "abliterated"
        store.markTimerFired(id, now)
        if (t.kind == "once") {
            ops.cancel(id)
            store.deleteTimer(id)
            return "fired once"
        }
        val next = TimerRules.nextFire(t.kind, now, t.fireAt, t.intervalMinutes, t.hour, t.minute, t.dayOfWeek, zone)
        store.updateTimerNext(id, next)
        ops.scheduleRepeat(id, next)
        return "fired, next $next"
    }
}

class TimerScheduler(
    private val store: TimerStore,
    private val ops: TimerScheduleOps,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val zone: TimeZone = TimeZone.getDefault(),
    private val abliterated: () -> Boolean = { false },
    private val notifyNow: (TimerItem) -> Boolean = { false }
) {
    val refusal = "Not saved: Abliterated mode never sets timers. Switch to Normal to set one."

    fun add(whenText: String, what: String): String {
        if (abliterated()) return refusal
        val cleanWhat = what.trim().replace(Regex("\\s+"), " ")
        if (cleanWhat.isEmpty()) return "Error: set_timer needs what to remind you about."
        if (cleanWhat.length > TimerRules.MAX_WHAT_CHARS) return "Error: keep the reminder text short (${TimerRules.MAX_WHAT_CHARS} letters or less)."
        val now = clock()
        val parsed = when (val p = TimerRules.parseWhen(whenText, now, zone)) {
            is TimerParse.Ok -> p
            is TimerParse.Error -> return "Error: ${p.message}"
        }
        val next = if (parsed.kind == "once") parsed.fireAt else TimerRules.nextFire(parsed.kind, now, parsed.fireAt, parsed.intervalMinutes, parsed.hour, parsed.minute, parsed.dayOfWeek, zone)
        val t = TimerItem(
            id = 0, text = cleanWhat, whenText = parsed.normalized, kind = parsed.kind,
            intervalMinutes = parsed.intervalMinutes, hour = parsed.hour, minute = parsed.minute,
            dayOfWeek = parsed.dayOfWeek, fireAt = parsed.fireAt, nextFireAt = next,
            enabled = true, createdAt = now, lastFiredAt = 0
        )
        val id = store.addTimer(t)
        val saved = t.copy(id = id)
        val note = try {
            if (parsed.kind == "once") ops.scheduleOnce(id, next) else { ops.scheduleRepeat(id, next); "" }
        } catch (e: Exception) {
            store.deleteTimer(id)
            return "Error: could not schedule the timer: ${e.message ?: "unknown error"}"
        }
        val base = TimerRules.confirmLine(saved, zone)
        return if (note.isNotBlank()) "$base $note" else base
    }

    fun list(): String {
        val all = store.timers()
        if (all.isEmpty()) return "No timers set."
        return all.joinToString("\n") { t ->
            val state = when {
                !t.enabled -> "paused"
                t.kind == "once" -> "once at " + TimerRules.formatTime(t.fireAt, zone)
                else -> TimerRules.describe(t) + ", next at " + TimerRules.formatTime(t.nextFireAt, zone)
            }
            "#${t.id} ${t.text} ($state)"
        }
    }

    fun cancel(arg: String): String {
        if (abliterated()) return "Abliterated mode: nothing changed."
        val all = store.timers()
        val id = arg.trim().removePrefix("#").toLongOrNull()
        val t = if (id != null) all.firstOrNull { it.id == id } else all.firstOrNull { it.text.contains(arg.trim(), ignoreCase = true) }
        if (t == null) return "Error: no timer matches \"${arg.trim()}\". Use list_timers to see the timer numbers."
        ops.cancel(t.id)
        store.deleteTimer(t.id)
        return "Cancelled timer #${t.id}: ${t.text}."
    }

    fun pause(t: TimerItem): String {
        if (abliterated()) return "Abliterated mode: nothing changed."
        ops.cancel(t.id)
        store.setTimerEnabled(t.id, false)
        return "Paused timer #${t.id}."
    }

    fun resume(t: TimerItem): String {
        if (abliterated()) return "Abliterated mode: nothing changed."
        val now = clock()
        val next = if (t.kind == "once") (if (t.fireAt > now) t.fireAt else now + 60_000L) else TimerRules.nextFire(t.kind, now, t.fireAt, t.intervalMinutes, t.hour, t.minute, t.dayOfWeek, zone)
        val fixed = t.copy(fireAt = if (t.kind == "once") next else t.fireAt, nextFireAt = next)
        store.updateTimer(fixed)
        store.setTimerEnabled(t.id, true)
        if (t.kind == "once") ops.scheduleOnce(t.id, next) else ops.scheduleRepeat(t.id, next)
        return "Resumed timer #${t.id}. Next: ${TimerRules.formatTime(next, zone)}."
    }

    fun delete(t: TimerItem): String {
        if (abliterated()) return "Abliterated mode: nothing changed."
        ops.cancel(t.id)
        store.deleteTimer(t.id)
        return "Deleted timer #${t.id}."
    }

    fun testNow(t: TimerItem): String {
        if (abliterated()) return "Abliterated mode: nothing changed."
        return if (notifyNow(t)) "Test notification posted for timer #${t.id}." else "Notifications are off on this phone, so the test could not show."
    }

    /** Re-arms every active timer after a reboot or app update. */
    fun rearmAll() {
        val now = clock()
        for (t in TimerRules.rearm(store.timers(), now, zone)) {
            store.updateTimerNext(t.id, t.nextFireAt)
            if (t.kind == "once") ops.scheduleOnce(t.id, t.nextFireAt) else ops.scheduleRepeat(t.id, t.nextFireAt)
        }
    }
}

/** Android scheduling: one-shot uses AlarmManager when exact alarms are allowed, else WorkManager with a note. */
object TimerAlarmOps : TimerScheduleOps {
    const val INEXACT_NOTE = "Exact alarms are off on this phone, so this reminder may arrive a few minutes late."
    private fun uniqueName(id: Long) = "timer_$id"

    override fun scheduleOnce(timerId: Long, at: Long): String {
        val ctx = JobApp.context ?: return ""
        val now = System.currentTimeMillis()
        val delay = (at - now).coerceAtLeast(0L)
        try {
            val am = ctx.getSystemService(Context.ALARM_SERVICE) as? AlarmManager
            val exact = am != null && (Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms())
            if (am != null && exact) {
                val pi = pending(ctx, timerId)
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
                return ""
            }
        } catch (e: Exception) {
            Log.i("FixerTimer", "exact alarm failed: ${e.message}")
        }
        enqueueWork(ctx, timerId, delay)
        return INEXACT_NOTE
    }

    override fun scheduleRepeat(timerId: Long, at: Long) {
        val ctx = JobApp.context ?: return
        enqueueWork(ctx, timerId, (at - System.currentTimeMillis()).coerceAtLeast(0L))
    }

    private fun enqueueWork(ctx: Context, timerId: Long, delay: Long) {
        try {
            val req = OneTimeWorkRequestBuilder<TimerWorker>()
                .setInitialDelay(delay, TimeUnit.MILLISECONDS)
                .setInputData(workDataOf("timer_id" to timerId))
                .build()
            WorkManager.getInstance(ctx).enqueueUniqueWork(uniqueName(timerId), ExistingWorkPolicy.REPLACE, req)
        } catch (e: Exception) {
            Log.i("FixerTimer", "work enqueue failed: ${e.message}")
        }
    }

    override fun cancel(timerId: Long) {
        val ctx = JobApp.context ?: return
        try {
            val am = ctx.getSystemService(Context.ALARM_SERVICE) as? AlarmManager
            am?.cancel(pending(ctx, timerId))
        } catch (e: Exception) { }
        try {
            WorkManager.getInstance(ctx).cancelUniqueWork(uniqueName(timerId))
        } catch (e: Exception) { }
    }

    private fun pending(ctx: Context, timerId: Long): PendingIntent {
        val i = Intent(ctx, TimerAlarmReceiver::class.java).putExtra("timer_id", timerId)
        return PendingIntent.getBroadcast(ctx, (8000 + timerId).toInt(), i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }
}

class TimerAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        JobApp.context = context.applicationContext
        val id = intent.getLongExtra("timer_id", -1L)
        if (id <= 0) return
        try {
            val db = MemoryDb(context)
            val t = db.timer(id) ?: return
            if (!t.enabled) return
            Notifier.postTimer(context, t.id, t.text, t.kind != "once")
            TimerFiring.onFire(db, TimerAlarmOps, id, System.currentTimeMillis())
        } catch (e: Exception) {
            Log.i("FixerTimer", "alarm fire failed: ${e.message}")
        }
    }
}

class TimerWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        JobApp.context = applicationContext
        val id = inputData.getLong("timer_id", -1L)
        if (id <= 0) return Result.success()
        try {
            val db = MemoryDb(applicationContext)
            val t = db.timer(id) ?: return Result.success()
            if (!t.enabled) return Result.success()
            val now = System.currentTimeMillis()
            if (t.nextFireAt > now + 15_000L) {
                // Fired early by the system: wait for the real time.
                TimerAlarmOps.scheduleRepeat(id, t.nextFireAt)
                return Result.success()
            }
            Notifier.postTimer(applicationContext, t.id, t.text, t.kind != "once")
            TimerFiring.onFire(db, TimerAlarmOps, id, now)
        } catch (e: Exception) {
            Log.i("FixerTimer", "worker fire failed: ${e.message}")
        }
        return Result.success()
    }
}

/** Tool-facing scheduler. MainActivity sets the real functions; tests pass a fake TimerOps. */
interface TimerOps {
    suspend fun add(whenText: String, what: String): String
    suspend fun list(): String
    suspend fun cancel(arg: String): String
}

object TimerBridge : TimerOps {
    @Volatile
    var addFn: (suspend (String, String) -> String)? = null

    @Volatile
    var listFn: (suspend () -> String)? = null

    @Volatile
    var cancelFn: (suspend (String) -> String)? = null

    override suspend fun add(whenText: String, what: String): String =
        addFn?.invoke(whenText, what) ?: "Error: timers are not ready. Go back to the chat and try again."

    override suspend fun list(): String = listFn?.invoke() ?: "Error: timers are not ready. Go back to the chat and try again."

    override suspend fun cancel(arg: String): String = cancelFn?.invoke(arg) ?: "Error: timers are not ready. Go back to the chat and try again."
}
