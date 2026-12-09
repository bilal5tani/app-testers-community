package com.apptesters.push

import android.content.Context
import android.util.Log
import androidx.core.content.edit
import com.apptesters.data.AuthRepository
import com.google.firebase.FirebaseApp
import com.google.firebase.messaging.FirebaseMessaging
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

object PushRegistrar {
    const val TOPIC_NEW_APPS = "new_apps"
    private const val PREFS_NAME = "atc_push_prefs"
    private const val KEY_NEW_APPS_TOPIC = "topic_new_apps_enabled"

    /** Fetches the current FCM token, stores it with rpc_register_device, and syncs topic subscriptions. Never throws. */
    suspend fun registerCurrentToken(context: Context) {
        try {
            if (FirebaseApp.getApps(context).isEmpty()) {
                Log.e("ATC_PUSH", "Firebase not initialised: google-services plugin / google-services.json missing")
                return
            }
            val appCtx = context.applicationContext
            val token = fetchToken()
            if (token != null) {
                AuthRepository(appCtx).registerDeviceToken(token)
            }
            syncSavedTopics(appCtx)
        } catch (e: Exception) {
            Log.e("ATC_PUSH", "register failed: ${e.javaClass.simpleName}: ${e.message}", e)
        }
    }

    suspend fun syncNewAppsTopic(context: Context, enabled: Boolean) {
        val appCtx = context.applicationContext
        appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit {
            putBoolean(KEY_NEW_APPS_TOPIC, enabled)
        }
        syncTopicState(appCtx, TOPIC_NEW_APPS, enabled)
    }

    suspend fun syncSavedTopics(context: Context) {
        val appCtx = context.applicationContext
        val enabled = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_NEW_APPS_TOPIC, true)
        syncTopicState(appCtx, TOPIC_NEW_APPS, enabled)
    }

    suspend fun onSignOut(context: Context) {
        syncTopicState(context.applicationContext, TOPIC_NEW_APPS, subscribe = false)
    }

    private suspend fun syncTopicState(context: Context, topic: String, subscribe: Boolean) {
        try {
            if (FirebaseApp.getApps(context).isEmpty()) return
            suspendCancellableCoroutine<Unit> { cont ->
                val task = if (subscribe) {
                    FirebaseMessaging.getInstance().subscribeToTopic(topic)
                } else {
                    FirebaseMessaging.getInstance().unsubscribeFromTopic(topic)
                }
                task.addOnCompleteListener {
                    if (!it.isSuccessful) {
                        Log.w("ATC_PUSH", "topic sync ($topic=$subscribe) failed: ${it.exception?.message}")
                    }
                    if (cont.isActive) cont.resume(Unit)
                }
            }
        } catch (e: Exception) {
            Log.w("ATC_PUSH", "topic sync error: ${e.message}")
        }
    }

    private suspend fun fetchToken(): String? = suspendCancellableCoroutine { cont ->
        FirebaseMessaging.getInstance().token.addOnCompleteListener { task ->
            if (cont.isActive) cont.resume(if (task.isSuccessful) task.result else null)
        }
    }
}