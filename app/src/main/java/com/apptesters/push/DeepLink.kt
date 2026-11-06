package com.apptesters.push

import android.content.Intent
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Where a tapped push notification should take the user.
 * Value is "inbox", "app/<id>" or "app/<id>/progress"; null = nothing pending.
 */
object DeepLink {
    val pending = MutableStateFlow<String?>(null)

    fun consume() { pending.value = null }

    /** Reads the extras FCM puts on the launch intent (background) or the ones we add (foreground). */
    fun fromIntent(intent: Intent?) {
        val extras = intent?.extras ?: return
        val route = extras.getString("route")
        val type = extras.getString("type")
        pending.value = when {
            route != null && route.startsWith("app/") -> route
            route != null || type != null -> "inbox"
            else -> return
        }
        // handled once: a rotation must not replay it
        intent.removeExtra("route")
        intent.removeExtra("type")
    }
}
