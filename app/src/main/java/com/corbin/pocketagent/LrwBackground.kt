package com.corbin.pocketagent

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.File
import java.util.Calendar

/** Schedules the daily LRW alarm so it fires even when Rook is closed. */
object LrwAlarmScheduler {
    const val REQUEST_CODE = 4730
    private const val PREFS = "rook_lrw_alarm"
    private const val K_NEXT = "next_at"

    fun hasNetwork(context: Context): Boolean = try {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val net = cm?.activeNetwork
        val caps = if (net != null) cm?.getNetworkCapabilities(net) else null
        caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    } catch (e: Exception) { false }

    private fun alarmManager(context: Context): AlarmManager? =
        context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager

    private fun pending(context: Context): PendingIntent {
        val i = Intent(context, LrwAlarmReceiver::class.java).setAction("com.corbin.pocketagent.LRW_ALARM")
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE else 0)
        return PendingIntent.getBroadcast(context, REQUEST_CODE, i, flags)
    }

    /** Next alarm time for the daily LRW workflow. Returns 0 when disabled or manual. */
    fun nextAt(ws: JSONObject, now: Long): Long {
        val sched = ws.optJSONObject("schedule") ?: return 0L
        if (!sched.optBoolean("enabled", true)) return 0L
        val mins = LrwRules.timeMinutes(sched.optString("time", LrwRules.DEFAULT_TIME)) ?: return 0L
        val cal = Calendar.getInstance().apply {
            timeInMillis = now
            set(Calendar.HOUR_OF_DAY, mins / 60)
            set(Calendar.MINUTE, mins % 60)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        if (cal.timeInMillis <= now) {
            // If the time just passed today and today's run has not happened, fire shortly.
            if (sched.optString("lastRunDay", "") != LrwRules.dayKey(now) && now - cal.timeInMillis <= 10 * 60_000L) {
                return now + 3000L
            }
            cal.add(Calendar.DAY_OF_YEAR, 1)
        }
        return cal.timeInMillis
    }

    /** Arms the system alarm for the next daily LRW run. Returns the alarm time or 0. */
    fun schedule(context: Context, ws: JSONObject? = null, now: Long = System.currentTimeMillis()): Long {
        val app = context.applicationContext
        val am = alarmManager(app) ?: return 0L
        val workspace = ws ?: try { LrwStore(File(app.filesDir, "lrw")).load() } catch (e: Exception) { JSONObject() }
        val at = if (ModePrefs.isAbliterated(app)) 0L else nextAt(workspace, now)
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (at <= 0L) {
            try { am.cancel(pending(app)) } catch (e: Exception) { }
            prefs.edit().putLong(K_NEXT, 0L).apply()
            return 0L
        }
        try {
            armExact(app, am, at)
            prefs.edit().putLong(K_NEXT, at).apply()
        } catch (e: Exception) {
            // Fallback: setAlarmClock is always exact and exempt from background limits.
            try {
                val show = PendingIntent.getActivity(app, REQUEST_CODE + 1, Intent(app, MainActivity::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                am.setAlarmClock(AlarmManager.AlarmClockInfo(at, show), pending(app))
                prefs.edit().putLong(K_NEXT, at).apply()
            } catch (e2: Exception) { return 0L }
        }
        return at
    }

    fun scheduledAt(context: Context): Long =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong(K_NEXT, 0L)

    fun cancel(context: Context) {
        val app = context.applicationContext
        try { alarmManager(app)?.cancel(pending(app)) } catch (e: Exception) { }
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putLong(K_NEXT, 0L).apply()
    }
}

/** Uses exact-and-allow-while-idle so Android 14 allows the foreground service to start. */
fun armExact(context: Context, am: AlarmManager, at: Long) {
    val pi = PendingIntent.getBroadcast(
        context, LrwAlarmScheduler.REQUEST_CODE,
        Intent(context, LrwAlarmReceiver::class.java).setAction("com.corbin.pocketagent.LRW_ALARM"),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )
    if (Build.VERSION.SDK_INT >= 23) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
    else am.setExact(AlarmManager.RTC_WAKEUP, at, pi)
}

/** Wakes on the daily alarm, checks safety rules, and starts the foreground run service. */
class LrwAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        if (ModePrefs.isAbliterated(app)) return
        if (!LrwAlarmScheduler.hasNetwork(app)) {
            // Try again in 15 minutes; still capped to one run per day by lastRunDay.
            val am = app.getSystemService(Context.ALARM_SERVICE) as? AlarmManager
            try {
                if (am != null) armExact(app, am, System.currentTimeMillis() + 15 * 60_000L)
            } catch (e: Exception) { }
            return
        }
        try {
            val ws = LrwStore(File(app.filesDir, "lrw")).load()
            val sched = ws.optJSONObject("schedule") ?: return
            if (!sched.optBoolean("enabled", true)) return
            if (sched.optString("lastRunDay", "") == LrwRules.dayKey(System.currentTimeMillis())) {
                LrwAlarmScheduler.schedule(app, ws)
                return
            }
            // Keep the day lock until the service confirms it ran, so a loop cannot start twice.
            val svc = Intent(app, LrwRunService::class.java)
                .putExtra("trigger", "auto")
                .putExtra("line", LrwRules.autoStartLine(sched, System.currentTimeMillis()))
            if (Build.VERSION.SDK_INT >= 26) app.startForegroundService(svc) else app.startService(svc)
        } catch (e: Exception) { /* alarm failure must not crash */ }
    }
}

/** Foreground service that runs the real LRW loop while Rook is closed, with a 20 minute cap. */
class LrwRunService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    private var wake: PowerManager.WakeLock? = null

    companion object {
        const val CHANNEL = "rook_lrw"
        const val NOTIFY_RUNNING = 4731
        const val NOTIFY_RESULT = 4732
        const val ACTION_STOP = "com.corbin.pocketagent.LRW_STOP"
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            val ch = NotificationChannel(CHANNEL, "Local Reach Workshop", NotificationManager.IMPORTANCE_LOW)
            ch.description = "Daily Local Reach Workshop runs"
            nm.createNotificationChannel(ch)
        }
    }

    private fun openIntent(): PendingIntent {
        val i = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE else 0)
        return PendingIntent.getActivity(this, 4733, i, flags)
    }

    private fun showRunning(text: String) {
        ensureChannel()
        val n = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_fixer)
            .setContentTitle("Local Reach Workshop is running")
            .setContentText(text.take(110))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openIntent())
            .build()
        try {
            if (Build.VERSION.SDK_INT >= 29) startForeground(NOTIFY_RUNNING, n, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            else startForeground(NOTIFY_RUNNING, n)
        } catch (e: Exception) { }
    }

    private fun notifyResult(title: String, text: String) {
        ensureChannel()
        val n = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_fixer)
            .setContentTitle(title)
            .setContentText(text.take(120))
            .setStyle(NotificationCompat.BigTextStyle().bigText(text.take(500)))
            .setAutoCancel(true)
            .setContentIntent(openIntent())
            .build()
        try {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            nm?.notify(NOTIFY_RESULT, n)
        } catch (e: Exception) { }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            recordStopped()
            stopSelf()
            return START_NOT_STICKY
        }
        val trigger = intent?.getStringExtra("trigger") ?: "auto"
        val line = intent?.getStringExtra("line") ?: "Local Reach Workshop started on its own."
        if (ModePrefs.isAbliterated(this)) {
            notifyResult("Local Reach Workshop is off", "Abliterated mode: nothing was read or written.")
            stopSelf()
            return START_NOT_STICKY
        }
        if (job != null) return START_NOT_STICKY
        if (!LrwAlarmScheduler.hasNetwork(this)) {
            notifyResult("Local Reach Workshop did not start", "No network. It will try again later.")
            stopSelf()
            return START_NOT_STICKY
        }
        // Claim today before the model call so the alarm cannot start a second run.
        try {
            val store = LrwStore(File(filesDir, "lrw"))
            val ws = store.load()
            val sched = ws.optJSONObject("schedule") ?: JSONObject().also { ws.put("schedule", it) }
            sched.put("lastRunDay", LrwRules.dayKey(System.currentTimeMillis()))
            sched.put("lastRunAt", System.currentTimeMillis())
            store.save(ws)
        } catch (e: Exception) { }
        showRunning(line)
        try {
            val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
            wake = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "rook:lrw-run")?.apply { acquire(21 * 60_000L) }
        } catch (e: Exception) { }
        job = scope.launch {
            val summary = try {
                withTimeoutOrNull(20 * 60_000L) {
                    LrwRunEngine(applicationContext).run(trigger) { update -> showRunning(update) }
                } ?: "Local Reach Workshop stopped after the 20 minute cap. Nothing was sent."
            } catch (e: Exception) {
                "Local Reach Workshop run stopped: " + BuiltInKeys.mask(e.message ?: "unknown error")
            }
            try { wake?.release() } catch (e: Exception) { }
            notifyResult("Local Reach Workshop finished", summary)
            try {
                val store = LrwStore(File(applicationContext.filesDir, "lrw"))
                val ws = store.load()
                // If the cap hit before the engine could record it, record the stop now.
                val runs = ws.optJSONArray("runs")
                if (summary.startsWith("Local Reach Workshop stopped after") && (runs == null || runs.length() == 0 || runs.optJSONObject(runs.length() - 1)?.optString("summary") != summary)) {
                    store.markRun(trigger, summary, ws, System.currentTimeMillis(), 20 * 60_000L, "failed")
                }
                LrwAlarmScheduler.schedule(applicationContext, ws)
            } catch (e: Exception) { }
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun recordStopped() {
        try {
            val store = LrwStore(File(filesDir, "lrw"))
            val ws = store.load()
            store.markRun("manual", "Local Reach Workshop was stopped by Corbin. Nothing was sent.", ws, System.currentTimeMillis(), 0L, "failed")
            LrwAlarmScheduler.schedule(applicationContext, ws)
        } catch (e: Exception) { }
        notifyResult("Local Reach Workshop stopped", "Stopped by Corbin. Nothing was sent.")
    }

    override fun onDestroy() {
        try { job?.cancel() } catch (e: Exception) { }
        try { wake?.release() } catch (e: Exception) { }
        scope.cancel()
        super.onDestroy()
    }
}
