package com.corbin.pocketagent

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import androidx.core.app.NotificationCompat

/** Posts a normal Android notification on the "Fixer" channel. */
object Notifier {
    const val CHANNEL_ID = "fixer"
    const val CHANNEL_NAME = "Fixer"

    private var nextId = 1000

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
