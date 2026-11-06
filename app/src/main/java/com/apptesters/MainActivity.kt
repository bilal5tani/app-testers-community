package com.apptesters

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.apptesters.push.DeepLink
import com.apptesters.push.Notifications
import com.apptesters.ui.navigation.AppRoot
import com.apptesters.ui.theme.AppTestersCommunityTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Notifications.createChannels(this)
        DeepLink.fromIntent(intent)
        enableEdgeToEdge()
        setContent {
            AppTestersCommunityTheme {
                AppRoot()
            }
        }
    }

    /** App already open and a notification was tapped. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        DeepLink.fromIntent(intent)
    }
}
