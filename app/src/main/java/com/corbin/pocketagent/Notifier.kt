package com.corbin.pocketagent

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import android.Manifest
import android.content.pm.PackageManager

/** Posts a normal Android notification on the "Rook" channel. */
object Notifier {
    const val CHANNEL_ID = "fixer"
    const val CHANNEL_NAME = "Rook"

    private var nextId = 1000

    const val ACTION_OPEN_RESULT = "com.corbin.pocketagent.OPEN_RESULT"
    const val EXTRA_RESULT_ID = "open_result_id"

    const val CHANNEL_TIMERS = "rook_timers"
    const val CHANNEL_TIMERS_NAME = "Rook timers"
    const val ACTION_OPEN_TIMER = "com.corbin.pocketagent.OPEN_TIMER"
    const val EXTRA_TIMER_TEXT = "timer_text"

    /** Posts one timer or reminder on its own channel. Tapping it opens Rook chat with the message ready. */
    fun postTimer(context: Context, timerId: Long, text: String, repeating: Boolean): Boolean {
        if (!canNotify(context)) return false
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return false
        val channel = NotificationChannel(CHANNEL_TIMERS, CHANNEL_TIMERS_NAME, NotificationManager.IMPORTANCE_HIGH)
        channel.description = "Timers and reminders from Rook"
        manager.createNotificationChannel(channel)
        val body = text.trim().ifBlank { "Timer" }.take(500)
        val intent = Intent(context, MainActivity::class.java).apply {
            action = ACTION_OPEN_TIMER
            putExtra(EXTRA_TIMER_TEXT, body)
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val notifyId = (8000 + timerId).toInt()
        val pi = PendingIntent.getActivity(context, notifyId, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notification = NotificationCompat.Builder(context, CHANNEL_TIMERS)
            .setSmallIcon(R.drawable.ic_stat_fixer)
            .setContentTitle(if (repeating) "Rook reminder" else "Rook timer")
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        return try {
            manager.notify(notifyId, notification)
            true
        } catch (e: SecurityException) {
            false
        }
    }

    fun canNotify(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= 33) {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return false
        }
        return NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    /** Posts a finished scheduled job notification. Tapping it opens that result line in the chat. */
    fun postJobResult(context: Context, resultId: Long, what: String, brief: String): Boolean {
        if (!canNotify(context)) return false
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return false
        val channel = NotificationChannel(CHANNEL_ID, CHANNEL_NAME, NotificationManager.IMPORTANCE_DEFAULT)
        channel.description = "Notifications from Rook"
        manager.createNotificationChannel(channel)
        val title = "Rook: " + JobText.shortLine(what)
        val body = brief.ifBlank { "Finished." }
        val intent = Intent(context, MainActivity::class.java).apply {
            action = ACTION_OPEN_RESULT
            putExtra(EXTRA_RESULT_ID, resultId)
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pi = PendingIntent.getActivity(
            context, (3000 + resultId).toInt(), intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_fixer)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        return try {
            manager.notify((3000 + resultId).toInt(), notification)
            true
        } catch (e: SecurityException) {
            false
        }
    }

    /** Posts a finished automation task notification. Tapping it opens the Tasks screen. */
    fun postTaskResult(context: Context, taskId: Long, runId: Long, title: String, brief: String): Boolean {
        if (!canNotify(context)) return false
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return false
        val channel = NotificationChannel(CHANNEL_ID, CHANNEL_NAME, NotificationManager.IMPORTANCE_DEFAULT)
        channel.description = "Notifications from Rook"
        manager.createNotificationChannel(channel)
        val intent = Intent(context, TasksActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra("task_id", taskId)
        }
        val notifyId = (5000 + runId).toInt()
        val pi = PendingIntent.getActivity(
            context, notifyId, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_fixer)
            .setContentTitle("Rook task: " + JobText.shortLine(title))
            .setContentText(brief.ifBlank { "Finished." })
            .setStyle(NotificationCompat.BigTextStyle().bigText(brief.ifBlank { "Finished." }))
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        return try {
            manager.notify(notifyId, notification)
            true
        } catch (e: SecurityException) {
            false
        }
    }

    fun post(context: Context, title: String, text: String): String {
        val cleanTitle = title.trim().ifBlank { "Rook" }.take(100)
        val cleanText = text.trim().take(500)
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return "Could not reach the notification service."
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(CHANNEL_ID, CHANNEL_NAME, NotificationManager.IMPORTANCE_DEFAULT)
            channel.description = "Notifications from Rook"
            manager.createNotificationChannel(channel)
        }
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_fixer)
            .setContentTitle(cleanTitle)
            .setContentText(cleanText)
            .setStyle(NotificationCompat.BigTextStyle().bigText(cleanText))
            .setAutoCancel(true)
            .build()
        return try {
            manager.notify(nextId++, notification)
            "Notification posted on the Rook channel."
        } catch (e: SecurityException) {
            "Notification permission was refused, so I could not post a notification."
        }
    }
}
