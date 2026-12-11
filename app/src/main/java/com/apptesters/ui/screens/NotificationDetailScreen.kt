package com.apptesters.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.apptesters.data.dto.NotificationDto
import com.apptesters.data.repository.InboxRepository
import com.apptesters.ui.components.*
import com.apptesters.ui.theme.Atc
import com.apptesters.ui.theme.Bricolage
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

private fun fullDate(iso: String): String = runCatching {
    OffsetDateTime.parse(iso).atZoneSameInstant(java.time.ZoneId.systemDefault())
        .format(DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT))
}.getOrElse { shortTime(iso) }

/** Full view of one notification. Opening it marks it as read. */
@Composable
fun NotificationDetailScreen(
    notification: NotificationDto,
    onBack: () -> Unit = {},
    onOpenApp: (String) -> Unit = {},
    onOpenProfile: (String) -> Unit = {},
    onOpenSwaps: () -> Unit = {}
) {
    val c = Atc.colors
    val appId = routeAppId(notification.data)
    val swapRoute = isSwapRoute(notification.data)
    // After the developer deletes an app there is nothing left to open.
    val testerId = Regex("\"tester_id\"\\s*:\\s*\"([^\"]+)\"").find(notification.data ?: "")?.groupValues?.get(1)
    val canOpen = appId != null && notification.event != "app_deleted"
    val (icon, tint) = iconFor(notification.event)

    LaunchedEffect(notification.id) {
        if (notification.readAt == null) InboxRepository().markRead(listOf(notification.id))
    }

    Column(Modifier.fillMaxSize().background(c.bg).navigationBarsPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
        AtcTopBar(onBack = onBack, title = "Notification")
        Column(
            Modifier.weight(1f).fillMaxWidth().widthIn(max = 640.dp).verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            Box(Modifier.size(56.dp).clip(CircleShape).background(tint), contentAlignment = Alignment.Center) {
                AtcIcon(icon, Color(0xFF121212), 28.dp)
            }
            Text(
                notification.title.ifBlank { notification.event.replace('_', ' ').replaceFirstChar { it.uppercase() } },
                color = c.ink, fontFamily = Bricolage, fontWeight = FontWeight.ExtraBold, fontSize = 28.sp, lineHeight = 32.sp
            )
            Text(fullDate(notification.createdAt), color = c.muted, fontSize = 13.sp)
            if (notification.body.isNotBlank()) {
                AtcCard {
                    Text(notification.body, color = c.ink, fontSize = 16.sp, lineHeight = 24.sp, modifier = Modifier.padding(18.dp))
                }
            }
            if (notification.event == "rejoin_request") {
                Text("Open the app's Live progress to approve or decline.", color = c.muted, fontSize = 13.sp)
            }
        }
        if (canOpen || swapRoute || testerId != null) {
            Column(
                Modifier.fillMaxWidth().widthIn(max = 640.dp).padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (testerId != null) {
                    PillButton("View tester profile", { onOpenProfile(testerId) }, Modifier.fillMaxWidth(), 54.dp, outlined = true, content = c.ink)
                }
                if (swapRoute) {
                    val ctaBg = if (c.isDark) c.accent else c.ink
                    val ctaFg = if (c.isDark) c.onAccent else c.accent
                    PillButton("Open Swap Test", onOpenSwaps, Modifier.fillMaxWidth(), 54.dp, ctaBg, ctaFg, leadingIcon = AtcIcons.Swap)
                } else if (canOpen) {
                    val ctaBg = if (c.isDark) c.accent else c.ink
                    val ctaFg = if (c.isDark) c.onAccent else c.accent
                    PillButton("Open app", { onOpenApp(appId!!) }, Modifier.fillMaxWidth(), 54.dp, ctaBg, ctaFg)
                }
            }
        }
    }
}
