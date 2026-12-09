package com.apptesters.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.apptesters.data.RealtimeFeeds
import com.apptesters.data.dto.HomeResponseDto
import com.apptesters.data.dto.TodayCheckInDto
import com.apptesters.data.repository.AppsRepository
import com.apptesters.data.repository.HomeRepository
import com.apptesters.data.repository.ProfileRepository
import com.apptesters.domain.AppInstallVerifier
import com.apptesters.domain.InstallVerificationManager
import com.apptesters.domain.userMessage
import com.apptesters.push.DailyReminderScheduler
import com.apptesters.ui.components.*
import com.apptesters.ui.theme.Atc
import com.apptesters.ui.theme.Bricolage
import com.apptesters.ui.theme.Lime
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    onNavigateToDiscover: () -> Unit = {},
    onNavigateToAppDetail: (String) -> Unit = {},
    onNavigateToLiveProgress: (String) -> Unit = {},
    onNavigateToInbox: () -> Unit = {},
    onNavigateToAddApp: () -> Unit = {},
    onNavigateToLeaderboard: () -> Unit = {},
) {
    val c = Atc.colors
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var data by remember { mutableStateOf<HomeResponseDto?>(null) }
    var name by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(true) }
    var isRefreshing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var checkingId by remember { mutableStateOf<String?>(null) }
    var installPromptApp by remember { mutableStateOf<TodayCheckInDto?>(null) }
    var resumeTick by remember { mutableIntStateOf(0) }

    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) resumeTick++
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }

    suspend fun load(isPull: Boolean = false) {
        if (isPull) isRefreshing = true
        val r = HomeRepository().getHome()
        if (r.isSuccess) {
            val loaded = r.getOrNull()
            data = loaded
            error = null
            loaded?.let { home ->
                val pending = home.todayCheckins.count { !it.checkedInToday }
                DailyReminderScheduler.updateSchedule(context, pendingCount = pending)
            }
        } else {
            if (data == null) error = r.exceptionOrNull()?.userMessage()
            else snackbar.showSnackbar(r.exceptionOrNull()?.userMessage() ?: "Could not refresh.")
        }
        loading = false
        isRefreshing = false
    }

    LaunchedEffect(Unit) {
        load()
        ProfileRepository().getProfile().getOrNull()?.let { name = it.profile.displayName }
    }

    // Sync local install status to Supabase `tester_status` whenever data or foreground resume updates
    LaunchedEffect(data?.todayCheckins, resumeTick) {
        val list = data?.todayCheckins ?: return@LaunchedEffect
        val verifier = InstallVerificationManager()
        list.forEach { ci ->
            val pkgInfo = verifier.checkLocalInstall(context, ci.packageName)
            if (pkgInfo.isInstalled && !ci.installedVerified) {
                verifier.verifyAndSync(context, ci.appId, ci.packageName)
            }
        }
    }

    // Live updates via Realtime
    LaunchedEffect(Unit) {
        runCatching {
            RealtimeFeeds.discoverChanges().collect {
                delay(450)
                load(isPull = false)
            }
        }
    }

    installPromptApp?.let { target ->
        AlertDialog(
            onDismissRequest = { installPromptApp = null },
            title = { Text("Install ${target.title} first") },
            text = {
                Text("Check-ins verify that ${target.title} (${target.packageName}) is installed on your phone. Install it from Google Play, open it once, then tap Check in.")
            },
            confirmButton = {
                TextButton(onClick = {
                    installPromptApp = null
                    if (!AppInstallVerifier.openExternalUrl(context, target.playStoreUrl)) {
                        scope.launch { snackbar.showSnackbar("Could not open Play Store link.") }
                    }
                }) { Text("Open Play Store") }
            },
            dismissButton = {
                TextButton(onClick = {
                    installPromptApp = null
                    onNavigateToAppDetail(target.appId)
                }) { Text("App details") }
            }
        )
    }

    Box(Modifier.fillMaxSize().background(c.bg).statusBarsPadding()) {
        val d = data
        when {
            loading && d == null -> LoadingBox()
            d == null -> ErrorBox(error ?: "Could not load.", onRetry = { scope.launch { loading = true; load() } })
            else -> PullToRefreshBox(
                isRefreshing = isRefreshing,
                onRefresh = { scope.launch { load(isPull = true) } },
                modifier = Modifier.fillMaxSize()
            ) {
                Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Column(Modifier.fillMaxWidth().widthIn(max = 640.dp)) {
                        // Header
                        Row(
                            Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            InitialsCircle(name.ifBlank { "?" })
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text("Salam,", color = c.muted, fontSize = 13.sp)
                                Text(
                                    name.substringBefore(" ").ifBlank { "there" }, color = c.ink,
                                    fontFamily = Bricolage, fontWeight = FontWeight.Bold, fontSize = 22.sp, lineHeight = 24.sp
                                )
                            }
                            CircleIconButton(
                                AtcIcons.Trophy,
                                onNavigateToLeaderboard,
                                modifier = Modifier.testTag("home_leaderboard_button")
                            )
                            Spacer(Modifier.width(8.dp))
                            CircleIconButton(AtcIcons.Bell, onNavigateToInbox, badge = d.unreadNotifications > 0)
                        }

                        Column(
                            Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp),
                            verticalArrangement = Arrangement.spacedBy(24.dp)
                        ) {
                            // Hero
                            val app = d.myApp
                            if (app != null) {
                                Column(
                                    Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(c.heroBg).padding(20.dp),
                                    verticalArrangement = Arrangement.spacedBy(16.dp)
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        AppIcon(app.iconUrl, app.title, 44.dp)
                                        Spacer(Modifier.width(12.dp))
                                        Column(Modifier.weight(1f)) {
                                            Text(app.title, color = c.heroInk, fontWeight = FontWeight.Bold, fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text("Closed testing · ${app.checkedInToday} checked in today", color = c.heroMuted, fontSize = 13.sp)
                                        }
                                        Row(
                                            Modifier.border(1.5.dp, c.heroAccent, CircleShape).padding(horizontal = 10.dp, vertical = 4.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Box(Modifier.size(7.dp).clip(CircleShape).background(c.heroAccent))
                                            Spacer(Modifier.width(6.dp))
                                            Text(app.status.replaceFirstChar { it.uppercase() }, color = c.heroAccent, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                        }
                                    }
                                    Row(verticalAlignment = Alignment.Bottom) {
                                        Text("${app.joinedCount}", color = c.heroInk, fontFamily = Bricolage, fontWeight = FontWeight.ExtraBold, fontSize = 60.sp, lineHeight = 60.sp)
                                        Spacer(Modifier.width(8.dp))
                                        Text("of ${app.testersNeeded} testers", color = c.heroMuted, fontSize = 18.sp, modifier = Modifier.padding(bottom = 8.dp))
                                        Spacer(Modifier.weight(1f))
                                        Text("Day ${app.qualifiedDays} / 14", color = c.heroAccent, fontWeight = FontWeight.Bold, fontSize = 14.sp, modifier = Modifier.padding(bottom = 8.dp))
                                    }
                                    SegmentBar(app.qualifiedDays, 14, c.heroSegOn, c.heroSegOff)
                                    PillButton(
                                        "See live progress", { onNavigateToLiveProgress(app.id) },
                                        Modifier.fillMaxWidth().testTag("see_live_progress_button"), height = 48.dp,
                                        container = if (c.isDark) c.heroInk else c.accent,
                                        content = if (c.isDark) c.accent else c.onAccent,
                                        trailingIcon = AtcIcons.Arrow
                                    )
                                }
                            }

                            // Today's check-ins
                            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                val done = d.todayCheckins.count { it.checkedInToday }
                                SectionHeader("Today's check-ins", "$done of ${d.todayCheckins.size} done")
                                if (d.todayCheckins.isEmpty()) {
                                    AtcCard(onClick = onNavigateToDiscover) {
                                        Text(
                                            "You are not testing any app yet. Tap to browse Discover and start your 14-day run.",
                                            color = c.muted, fontSize = 14.sp, modifier = Modifier.padding(16.dp)
                                        )
                                    }
                                } else AtcCard {
                                    d.todayCheckins.forEachIndexed { i, ci ->
                                        if (i > 0) HorizontalDivider(color = c.divider)
                                        val isInstalled = remember(ci.packageName, resumeTick) {
                                            AppInstallVerifier.isAppInstalled(context, ci.packageName)
                                        }
                                        val isDone = ci.checkedInToday
                                        val busy = checkingId == ci.appId
                                        Row(
                                            Modifier.clickable { onNavigateToAppDetail(ci.appId) }
                                                .padding(horizontal = 14.dp, vertical = 12.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            AppIcon(ci.iconUrl, ci.title, 44.dp)
                                            Spacer(Modifier.width(12.dp))
                                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                                Text(ci.title, color = c.ink, fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                Text(
                                                    "Day ${ci.daysDone}/${ci.requiredDays} · Streak ${ci.streak}d",
                                                    color = c.muted, fontSize = 13.sp
                                                )
                                                Text(
                                                    text = if (isInstalled) "Installed ✓" else "Not installed yet",
                                                    color = if (isInstalled) (if (c.isDark) Lime else Color(0xFF1B5E20)) else c.danger,
                                                    fontWeight = FontWeight.SemiBold,
                                                    fontSize = 12.sp
                                                )
                                            }
                                            Spacer(Modifier.width(8.dp))
                                            Box(
                                                Modifier
                                                    .heightIn(min = 48.dp)
                                                    .widthIn(min = 98.dp)
                                                    .clip(CircleShape)
                                                    .background(
                                                        when {
                                                            isDone -> c.accent
                                                            !isInstalled -> c.surfaceAlt
                                                            c.isDark -> Color.Transparent
                                                            else -> Color(0xFF121212)
                                                        }
                                                    )
                                                    .then(
                                                        if (!isDone && (!isInstalled || c.isDark))
                                                            Modifier.border(1.5.dp, if (isInstalled) c.accent else c.line, CircleShape)
                                                        else Modifier
                                                    )
                                                    .clickable(enabled = !isDone && checkingId == null) {
                                                        if (!isInstalled) {
                                                            installPromptApp = ci
                                                        } else {
                                                            scope.launch {
                                                                checkingId = ci.appId
                                                                InstallVerificationManager().verifyAndSync(context, ci.appId, ci.packageName)
                                                                val r = HomeRepository().checkIn(ci.appId)
                                                                checkingId = null
                                                                if (r.isSuccess) load()
                                                                else snackbar.showSnackbar(r.exceptionOrNull()?.userMessage() ?: "Check-in failed")
                                                            }
                                                        }
                                                    }
                                                    .padding(horizontal = 14.dp)
                                                    .testTag("home_checkin_button"),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Text(
                                                    text = when {
                                                        isDone -> "Done today"
                                                        busy -> "…"
                                                        !isInstalled -> "Install"
                                                        else -> "Check in"
                                                    },
                                                    color = when {
                                                        isDone -> c.onAccent
                                                        !isInstalled -> c.ink
                                                        else -> c.accent
                                                    },
                                                    fontWeight = FontWeight.Bold, fontSize = 14.sp
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            // Needs testers
                            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                SectionHeader("Needs testers", "See all", onNavigateToDiscover)
                                d.needsTesters.forEach { n ->
                                    val target = n.testersNeeded.coerceAtLeast(1)
                                    val joined = n.joinedCount.coerceAtLeast((target - n.spotsLeft).coerceAtLeast(0))
                                    AtcCard(onClick = { onNavigateToAppDetail(n.id) }) {
                                        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                                            AppIcon(n.iconUrl, n.title, 48.dp)
                                            Spacer(Modifier.width(12.dp))
                                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                    Text(n.title, color = c.ink, fontWeight = FontWeight.Bold, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                                                    if (n.ownerActiveToday) {
                                                        Box(Modifier.clip(CircleShape).background(Lime.copy(alpha = 0.25f)).padding(horizontal = 7.dp, vertical = 2.dp)) {
                                                            Text("Active", color = if (c.isDark) Lime else Color(0xFF121212), fontWeight = FontWeight.Bold, fontSize = 10.sp)
                                                        }
                                                    }
                                                }
                                                Text(
                                                    "@${n.ownerName} · $joined/$target slots · ${n.spotsLeft} left",
                                                    color = c.muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
                                                )
                                                ThinBar(joined / target.toFloat())
                                            }
                                            Spacer(Modifier.width(8.dp))
                                            AtcIcon(AtcIcons.Chevron, c.ink, 20.dp)
                                        }
                                    }
                                }
                                DashedButton("Add your app to the queue", AtcIcons.Plus, onNavigateToAddApp)
                            }
                        }
                    }
                }
            }
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
    }
}
