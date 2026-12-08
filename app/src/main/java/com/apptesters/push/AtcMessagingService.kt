package com.apptesters.push

import android.Manifest
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.apptesters.MainActivity
import com.apptesters.R
import com.apptesters.data.AuthRepository
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class AtcMessagingService : FirebaseMessagingService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onNewToken(token: String) {
        scope.launch {
            val repo = AuthRepository(applicationContext)
            if (!repo.isSignedOut) {
                repo.registerDeviceToken(token)
                PushRegistrar.syncSavedTopics(applicationContext)
            }
        }
    }

    /** Called when a message arrives while the app is open, or for data-only FCM payloads in any state. */
    override fun onMessageReceived(message: RemoteMessage) {
        val title = message.notification?.title ?: message.data["title"]?.takeIf { it.isNotBlank() } ?: return
        val body = message.notification?.body ?: message.data["body"].orEmpty()
        val type = message.data["type"]
        val appId = message.data["app_id"]?.takeIf { it.isNotBlank() }
        val route = message.data["route"]?.takeIf { it.isNotBlank() }
            ?: appId?.let { "app/$it" }
            ?: when (type) {
                "new_apps" -> "discover"
                else -> "inbox"
            }

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED && android.os.Build.VERSION.SDK_INT >= 33
        ) return

        Notifications.createChannels(this)

        val requestCode = (message.messageId ?: "$type:$route:$title").hashCode()
        val open = PendingIntent.getActivity(
            this,
            requestCode,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP).apply {
                putExtra("route", route)
                putExtra("type", type ?: "notification")
                if (appId != null) putExtra("app_id", appId)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val priority = when (type) {
            "new_apps", "session_nearing_complete", "remind", "streak_risk", "nudge" ->
                NotificationCompat.PRIORITY_HIGH
            else -> NotificationCompat.PRIORITY_DEFAULT
        }

        val n = NotificationCompat.Builder(this, Notifications.channelForType(type))
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(priority)
            .setAutoCancel(true)
            .setContentIntent(open)
            .build()
        NotificationManagerCompat.from(this).notify(requestCode, n)
    }
}
