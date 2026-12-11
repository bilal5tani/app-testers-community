package com.apptesters.push

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.apptesters.data.repository.PresenceRepository
import com.apptesters.data.repository.SettingsRepository
import com.apptesters.domain.InstallVerificationManager
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

/** Call once inside the signed-in part of the app: asks for permission, registers the FCM token, syncs presence/reminders/install status. */
@Composable
fun PushSetup() {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    var resumeTick by remember { mutableIntStateOf(0) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) resumeTick++
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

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

    LaunchedEffect(lifecycleOwner) {
        val presenceRepo = PresenceRepository()
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (isActive) {
                runCatching { presenceRepo.ping() }
                delay(180_000L)
            }
        }
    }

    LaunchedEffect(resumeTick) {
        if (resumeTick > 1) {
            delay(1_200L)
            runCatching { InstallVerificationManager().syncFromHome(context) }
        }
    }
}

