package com.apptesters.push

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import com.apptesters.data.repository.SettingsRepository

/** Call once inside the signed-in part of the app: asks for permission, registers the FCM token, and syncs topics/reminders. */
@Composable
fun PushSetup() {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }

    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        PushRegistrar.registerCurrentToken(context)
        SettingsRepository().savePrefs(emptyMap()).onSuccess { prefs ->
            PushRegistrar.syncNewAppsTopic(context, prefs.newApps)
            DailyReminderScheduler.updateSchedule(
                context = context,
                enabled = prefs.remind,
                remindAt = prefs.remindAt
            )
        }
    }
}
