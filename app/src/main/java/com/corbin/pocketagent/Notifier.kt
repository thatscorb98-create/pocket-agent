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

/** Posts a normal Android notification on the "Fixer" channel. */
object Notifier {
    const val CHANNEL_ID = "fixer"
    const val CHANNEL_NAME = "Fixer"

    private var nextId = 1000

    const val ACTION_OPEN_RESULT = "com.corbin.pocketagent.OPEN_RESULT"
    const val EXTRA_RESULT_ID = "open_result_id"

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
        channel.description = "Notifications from Fixer"
        manager.createNotificationChannel(channel)
        val title = "Fixer: " + JobText.shortLine(what)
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

    fun post(context: Context, title: String, text: String): String {
        val cleanTitle = title.trim().ifBlank { "Fixer" }.take(100)
        val cleanText = text.trim().take(500)
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return "Could not reach the notification service."
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(CHANNEL_ID, CHANNEL_NAME, NotificationManager.IMPORTANCE_DEFAULT)
            channel.description = "Notifications from Fixer"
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
            "Notification posted on the Fixer channel."
        } catch (e: SecurityException) {
            "Notification permission was refused, so I could not post a notification."
        }
    }
}
