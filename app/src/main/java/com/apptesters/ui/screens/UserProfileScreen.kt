package com.apptesters.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.apptesters.data.repository.TesterProfileDto
import com.apptesters.data.repository.TesterProfileRepository
import com.apptesters.domain.userMessage
import com.apptesters.ui.components.*
import com.apptesters.ui.theme.Atc
import com.apptesters.ui.theme.Bricolage
import kotlinx.coroutines.launch

/** Another user's profile, opened by a developer from a notification or Live progress. */
@Composable
fun UserProfileScreen(
    userId: String,
    onBack: () -> Unit = {},
    onOpenApp: (String) -> Unit = {}
) {
    val c = Atc.colors
    val scope = rememberCoroutineScope()
    var data by remember { mutableStateOf<TesterProfileDto?>(null) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }

    suspend fun load() {
        val r = TesterProfileRepository().get(userId)
        r.onSuccess { data = it; error = null }
        r.onFailure { error = it.userMessage() }
        loading = false
    }
    LaunchedEffect(userId) { load() }

    Column(Modifier.fillMaxSize().background(c.bg).navigationBarsPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
        AtcTopBar(onBack = onBack, title = "Tester profile")
        val d = data
        when {
            loading -> LoadingBox(Modifier.weight(1f))
            d == null -> ErrorBox(error ?: "Could not load.", onRetry = { loading = true; scope.launch { load() } }, modifier = Modifier.weight(1f))
            else -> Column(
                Modifier.weight(1f).fillMaxWidth().widthIn(max = 640.dp).verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp)
            ) {
                val p = d.profile
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(80.dp).clip(CircleShape).background(tintFor(p.displayName)), contentAlignment = Alignment.Center) {
                        if (!p.avatarUrl.isNullOrBlank()) AsyncImage(p.avatarUrl, p.displayName, Modifier.fillMaxSize())
                        else Text(p.displayName.trim().take(2).uppercase(), color = Color(0xFF121212), fontWeight = FontWeight.Bold, fontSize = 26.sp)
                    }
                    Spacer(Modifier.width(16.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(p.displayName, color = c.ink, fontFamily = Bricolage, fontWeight = FontWeight.ExtraBold, fontSize = 26.sp, lineHeight = 28.sp)
                        if (!p.username.isNullOrBlank()) Text("@${p.username}", color = c.muted, fontSize = 14.sp)
                        OnlineStatusBadge(isOnline = p.isOnline, lastSeenAt = p.lastSeenAt)
                    }
                }
                if (!p.bio.isNullOrBlank()) Text(p.bio, color = c.ink, fontSize = 15.sp, lineHeight = 21.sp)

                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    listOf(d.stats.karma to "Karma", d.stats.appsTested to "Apps tested", d.stats.bestStreak to "Best streak").forEach { (n, label) ->
                        Column(
                            Modifier.weight(1f).clip(RoundedCornerShape(20.dp)).background(c.surface).padding(horizontal = 12.dp, vertical = 14.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text("$n", color = c.ink, fontFamily = Bricolage, fontWeight = FontWeight.ExtraBold, fontSize = 26.sp)
                            Text(label, color = c.muted, fontSize = 13.sp)
                        }
                    }
                }

                if (d.withYou.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        SectionHeader("Testing your apps")
                        AtcCard {
                            d.withYou.forEachIndexed { i, a ->
                                if (i > 0) HorizontalDivider(color = c.divider)
                                Row(Modifier.fillMaxWidth().clickable { onOpenApp(a.appId) }.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                                    AppIcon(a.iconUrl, a.name, 44.dp)
                                    Spacer(Modifier.width(12.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(a.name, color = c.ink, fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1)
                                        Text("${a.status.replaceFirstChar { it.uppercase() }} · ${a.daysDone} days checked in", color = c.muted, fontSize = 13.sp)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
