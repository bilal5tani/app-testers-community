package com.apptesters.push

import android.Manifest
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import com.apptesters.MainActivity
import com.apptesters.R
import com.apptesters.domain.InstallVerificationManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Calendar

private const val PREFS_NAME = "atc_local_reminders"
private const val KEY_ENABLED = "remind_enabled"
private const val KEY_TIME = "remind_at"
private const val KEY_PENDING_COUNT = "pending_checkins"
private const val REQUEST_CODE_DAILY = 4401

/**
 * Lightweight on-device backup reminder using inexact AlarmManager repeating alarms
 * (requires zero extra permissions) so testers don't lose a 14-day streak if FCM is delayed.
 */
object DailyReminderScheduler {
    fun updateSchedule(
        context: Context,
        enabled: Boolean? = null,
        remindAt: String? = null,
        pendingCount: Int? = null
    ) {
        val appCtx = context.applicationContext
        val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit {
            if (enabled != null) putBoolean(KEY_ENABLED, enabled)
            if (remindAt != null) putString(KEY_TIME, remindAt)
            if (pendingCount != null) putInt(KEY_PENDING_COUNT, pendingCount.coerceAtLeast(0))
        }

        val isEnabled = enabled ?: prefs.getBoolean(KEY_ENABLED, true)
        val pending = pendingCount ?: prefs.getInt(KEY_PENDING_COUNT, 0)
        val timeStr = remindAt ?: prefs.getString(KEY_TIME, "20:00:00") ?: "20:00:00"

        val am = appCtx.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val pi = reminderPendingIntent(appCtx)

        if (!isEnabled || pending <= 0) {
            am.cancel(pi)
            return
        }

        val parts = timeStr.split(":")
        val hour = parts.getOrNull(0)?.toIntOrNull()?.coerceIn(0, 23) ?: 20
        val minute = parts.getOrNull(1)?.toIntOrNull()?.coerceIn(0, 59) ?: 0

        val now = Calendar.getInstance()
        val target = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, minute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            if (timeInMillis <= now.timeInMillis + 60_000L) {
                add(Calendar.DAY_OF_YEAR, 1)
            }
        }

        am.setInexactRepeating(
            AlarmManager.RTC_WAKEUP,
            target.timeInMillis,
            AlarmManager.INTERVAL_DAY,
            pi
        )
    }

    private fun reminderPendingIntent(context: Context): PendingIntent {
        val intent = Intent(context, DailyReminderReceiver::class.java)
        return PendingIntent.getBroadcast(
            context,
            REQUEST_CODE_DAILY,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}

class DailyReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val enabled = prefs.getBoolean(KEY_ENABLED, true)
        val pending = prefs.getInt(KEY_PENDING_COUNT, 0)
        if (!enabled || pending <= 0) return

        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }

        Notifications.createChannels(context)
        val openIntent = Intent(context, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
            putExtra("route", "home")
        }
        val pi = PendingIntent.getActivity(
            context,
            REQUEST_CODE_DAILY + 1,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val label = if (pending == 1) "1 app waiting for today's check-in"
        else "$pending apps waiting for today's check-in"

        val notification = NotificationCompat.Builder(context, Notifications.CH_REMINDERS)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("Keep your 14-day streak alive")
            .setContentText("You have $label. Open App Testers to check in.")
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()

        runCatching { NotificationManagerCompat.from(context).notify(REQUEST_CODE_DAILY, notification) }

        val pendingResult = goAsync()
        val appCtx = context.applicationContext
        CoroutineScope(Dispatchers.IO).launch {
            try {
                withTimeoutOrNull(8_000L) {
                    runCatching { InstallVerificationManager().syncFromHome(appCtx) }
                }
            } finally {
                pendingResult.finish()
            }
        }
    }
}
