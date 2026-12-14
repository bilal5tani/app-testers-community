package com.apptesters.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.apptesters.data.AppConfig
import com.apptesters.data.dto.ProfileResponseDto
import com.apptesters.data.repository.CommunityRepository
import com.apptesters.data.repository.PreferencesRepository
import com.apptesters.data.repository.ProfileRepository
import com.apptesters.domain.AppInstallVerifier
import com.apptesters.domain.userMessage
import com.apptesters.ui.components.*
import com.apptesters.ui.theme.Atc
import com.apptesters.ui.theme.Bricolage
import com.apptesters.ui.theme.Lime
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfileScreen(
    onNavigateToSettings: () -> Unit = {},
    onNavigateToEditProfile: () -> Unit = {},
    onNavigateToAppDetail: (String) -> Unit = {},
    onNavigateToLeaderboard: () -> Unit = {}
) {
    val c = Atc.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { PreferencesRepository(context.applicationContext) }
    val communityRepo = remember { CommunityRepository() }
    var groupConfig by rememberCommunityGroupConfig()
    val localGroupJoined by prefs.communityGroupJoinedFlow.collectAsState(initial = false)
    val isGroupJoined = localGroupJoined || groupConfig.joinedCommunityGroup
    var copiedGroupEmail by remember { mutableStateOf(false) }
    var data by remember { mutableStateOf<ProfileResponseDto?>(null) }
    var loading by remember { mutableStateOf(true) }
    var isRefreshing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    suspend fun load(isPull: Boolean = false) {
        if (isPull) isRefreshing = true
        val r = ProfileRepository().getProfile()
        r.onSuccess { data = it; error = null }
        r.onFailure { if (data == null) error = it.userMessage() }
        loading = false
        isRefreshing = false
    }
    LaunchedEffect(Unit) { load() }

    Box(Modifier.fillMaxSize().background(c.bg).statusBarsPadding()) {
        val d = data
        when {
            loading && d == null -> LoadingBox()
            d == null -> ErrorBox(error ?: "Could not load.", onRetry = { loading = true; scope.launch { load() } })
            else -> {
                val p = d.profile
                PullToRefreshBox(
                    isRefreshing = isRefreshing,
                    onRefresh = { scope.launch { load(isPull = true) } },
                    modifier = Modifier.fillMaxSize()
                ) {
                    Column(
                        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                            .padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Column(Modifier.fillMaxWidth().widthIn(max = 640.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
                            // Header
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (!p.avatarUrl.isNullOrBlank()) coil.compose.AsyncImage(
                                    p.avatarUrl, p.displayName, Modifier.size(72.dp).clip(CircleShape),
                                    contentScale = androidx.compose.ui.layout.ContentScale.Crop
                                ) else InitialsCircle(p.displayName, 72.dp)
                                Spacer(Modifier.width(14.dp))
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        p.displayName, color = c.ink, fontFamily = Bricolage,
                                        fontWeight = FontWeight.ExtraBold, fontSize = 26.sp, lineHeight = 28.sp,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis
                                    )
                                    Text("@${p.username ?: ""} · Karma ${p.karma}", color = c.muted, fontSize = 14.sp)
                                    if (!p.bio.isNullOrBlank()) {
                                        Text(p.bio, color = c.muted, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                                CircleIconButton(
                                    icon = AtcIcons.Sliders,
                                    onClick = onNavigateToSettings,
                                    contentDescription = "Settings"
                                )
                            }
                            PillButton("Edit profile", onNavigateToEditProfile, Modifier.fillMaxWidth(), 48.dp, outlined = true, content = c.ink)

                            // Stats
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                val ink = Color(0xFF121212)
                                Stat(d.stats.appsTested, "Apps tested", ink, Lime, Modifier.weight(1f))
                                Stat(d.stats.bestStreak, "Best streak", Lime, ink, Modifier.weight(1f))
                                Stat(d.stats.testersReceived, "Testers got", c.surface, c.ink, Modifier.weight(1f))
                            }

                            AtcCard(onClick = onNavigateToLeaderboard) {
                                Row(
                                    Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 14.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        Modifier.size(40.dp).clip(CircleShape).background(Lime),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        AtcIcon(AtcIcons.Trophy, Color(0xFF121212), 20.dp)
                                    }
                                    Spacer(Modifier.width(12.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text("Community leaderboard", color = c.ink, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                                        Text("Top testers, XP & reciprocity streaks", color = c.muted, fontSize = 13.sp)
                                    }
                                    AtcIcon(AtcIcons.Chevron, c.muted, 20.dp)
                                }
                            }

                            AtcCard(
                                onClick = {
                                    shareText(
                                        context,
                                        "Join App Testers Community to get 12+ real testers for your 14-day Play Console closed test: ${AppConfig.APP_INVITE_URL}",
                                        "Invite friends"
                                    )
                                },
                                modifier = Modifier.testTag("profile_invite_friends_card")
                            ) {
                                Row(
                                    Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 14.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        Modifier.size(40.dp).clip(CircleShape).background(c.surfaceAlt),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        AtcIcon(AtcIcons.Share, c.ink, 20.dp)
                                    }
                                    Spacer(Modifier.width(12.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text("Invite friends", color = c.ink, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                                        Text("Share App Testers Community with other devs", color = c.muted, fontSize = 13.sp)
                                    }
                                    AtcIcon(AtcIcons.Chevron, c.muted, 20.dp)
                                }
                            }

                            // My apps
                            if (d.myApps.isNotEmpty()) Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                SectionHeader("My apps", "${d.myApps.size}")
                                AtcCard {
                                    d.myApps.forEachIndexed { i, app ->
                                        if (i > 0) HorizontalDivider(color = c.divider)
                                        Row(Modifier.clickable { onNavigateToAppDetail(app.id) }.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                                            AppIcon(app.iconUrl, app.title, 44.dp)
                                            Spacer(Modifier.width(12.dp))
                                            Column(Modifier.weight(1f)) {
                                                Text(app.title, color = c.ink, fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                Text("${app.status.replaceFirstChar { it.uppercase() }} · Day ${app.qualifiedDays} of 14", color = c.muted, fontSize = 13.sp)
                                            }
                                            AtcIcon(AtcIcons.Chevron, c.muted, 20.dp)
                                        }
                                    }
                                }
                            }

                            // Testing setup
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                SectionHeader("Testing setup", "Edit", onNavigateToEditProfile)
                                AtcCard {
                                    listOf(
                                        "Play account email" to d.private?.playEmail,
                                        "Test device" to d.private?.deviceModel,
                                        "Android version" to d.private?.androidVersion
                                    ).forEachIndexed { i, (label, value) ->
                                        if (i > 0) HorizontalDivider(color = c.divider)
                                        Row(Modifier.fillMaxWidth().padding(14.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                                            Text(label, color = c.muted, fontSize = 14.sp)
                                            Spacer(Modifier.width(12.dp))
                                            Text(value?.ifBlank { null } ?: "Not set", color = c.ink, fontWeight = FontWeight.Bold, fontSize = 14.sp, textAlign = TextAlign.End, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                    }
                                }
                            }

                            // Common Community Google Group (compact once joined)
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                SectionHeader("Community Google Group", if (isGroupJoined) "Joined ✓" else "Action needed")
                                AtcCard {
                                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                        if (!isGroupJoined) {
                                            Text(
                                                "Join once to install community apps, or copy this email to paste in Play Console → Closed testing → Google Groups:",
                                                color = c.muted,
                                                fontSize = 13.sp,
                                                lineHeight = 18.sp
                                            )
                                        }
                                        Text(
                                            groupConfig.groupEmail,
                                            color = c.ink,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 13.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            PillButton(
                                                text = "Open group",
                                                height = 44.dp,
                                                container = if (isGroupJoined) c.surfaceAlt else Lime,
                                                content = if (isGroupJoined) c.ink else Color(0xFF121212),
                                                modifier = Modifier.weight(1f).testTag("profile_open_community_group"),
                                                onClick = { AppInstallVerifier.openExternalUrl(context, groupConfig.groupUrl) }
                                            )
                                            PillButton(
                                                text = if (copiedGroupEmail) "Copied ✓" else "Copy email",
                                                height = 44.dp,
                                                outlined = true,
                                                content = c.ink,
                                                modifier = Modifier.weight(1f).testTag("profile_copy_community_email"),
                                                onClick = {
                                                    copyTextToClipboard(context, "Community Google Group Email", groupConfig.groupEmail)
                                                    copiedGroupEmail = true
                                                }
                                            )
                                        }
                                        if (!isGroupJoined) {
                                            PillButton(
                                                text = "I've joined this group",
                                                height = 44.dp,
                                                outlined = true,
                                                content = c.ink,
                                                modifier = Modifier.fillMaxWidth().testTag("profile_mark_group_joined"),
                                                onClick = {
                                                    scope.launch {
                                                        prefs.setCommunityGroupJoined(true)
                                                        communityRepo.setGroupJoined(true).onSuccess { groupConfig = it }
                                                    }
                                                }
                                            )
                                        }
                                    }
                                }
                            }

                            // History
                            if (d.history.isNotEmpty()) Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                SectionHeader("Recently tested", "${d.history.size}")
                                AtcCard {
                                    d.history.forEachIndexed { i, h ->
                                        if (i > 0) HorizontalDivider(color = c.divider)
                                        val done = h.status == "completed"
                                        Row(Modifier.clickable { onNavigateToAppDetail(h.appId) }.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                                            AppIcon(h.iconUrl, h.title, 44.dp)
                                            Spacer(Modifier.width(12.dp))
                                            Column(Modifier.weight(1f)) {
                                                Text(h.title, color = c.ink, fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                Text("${h.daysDone} of 14 days", color = c.muted, fontSize = 13.sp)
                                            }
                                            Text(
                                                if (done) "Completed" else h.status.replaceFirstChar { it.uppercase() },
                                                color = if (done) Color(0xFF121212) else c.ink, fontWeight = FontWeight.Bold, fontSize = 12.sp,
                                                modifier = Modifier.clip(CircleShape).background(if (done) Lime else Color.Transparent)
                                                    .border(1.5.dp, if (done) Lime else if (c.isDark) c.line else Color(0xFF121212), CircleShape)
                                                    .padding(horizontal = 10.dp, vertical = 5.dp)
                                            )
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
}

@Composable
private fun Stat(value: Int, label: String, bg: Color, fg: Color, modifier: Modifier) {
    Column(modifier.clip(RoundedCornerShape(20.dp)).background(bg).padding(horizontal = 12.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text("$value", color = fg, fontFamily = Bricolage, fontWeight = FontWeight.ExtraBold, fontSize = 30.sp)
        Text(label, color = fg.copy(alpha = 0.85f), fontSize = 13.sp)
    }
}
