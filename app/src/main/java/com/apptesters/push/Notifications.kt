package com.apptesters.push

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build

/** Channel ids must match CHANNEL_FOR_TYPE in the send-push Edge Function. */
object Notifications {
    const val CH_REMINDERS = "reminders"
    const val CH_PROGRESS = "progress"
    const val CH_SOCIAL = "social"
    const val CH_NEW_APPS = "new_apps_alerts"
    const val CH_SESSION_ALERTS = "session_alerts"

    fun createChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CH_REMINDERS, "Reminders", NotificationManager.IMPORTANCE_HIGH)
                .apply { description = "Daily check-in reminders and nudges" }
        )
        nm.createNotificationChannel(
            NotificationChannel(CH_NEW_APPS, "New apps for testing", NotificationManager.IMPORTANCE_HIGH)
                .apply { description = "Real-time alerts when developers post new apps needing testers" }
        )
        nm.createNotificationChannel(
            NotificationChannel(CH_SESSION_ALERTS, "14-day milestones", NotificationManager.IMPORTANCE_HIGH)
                .apply { description = "Alerts when a 14-day test session is nearing completion" }
        )
        nm.createNotificationChannel(
            NotificationChannel(CH_PROGRESS, "Test progress", NotificationManager.IMPORTANCE_DEFAULT)
                .apply { description = "Testers joining, leaving and 14-day progress" }
        )
        nm.createNotificationChannel(
            NotificationChannel(CH_SOCIAL, "Weekly summary", NotificationManager.IMPORTANCE_LOW)
                .apply { description = "Weekly testing activity summary" }
        )
    }

    fun channelForType(type: String?): String = when (type) {
        "remind", "streak_risk", "nudge" -> CH_REMINDERS
        "new_apps" -> CH_NEW_APPS
        "session_nearing_complete" -> CH_SESSION_ALERTS
        "weekly" -> CH_SOCIAL
        else -> CH_PROGRESS
    }
}
