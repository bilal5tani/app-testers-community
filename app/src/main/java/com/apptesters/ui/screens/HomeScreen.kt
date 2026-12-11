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
    onNavigateToSwapHub: () -> Unit = {},
    onPendingSwapsChanged: (Int) -> Unit = {},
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
    var selectedMyAppIndex by remember { mutableIntStateOf(0) }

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
                onPendingSwapsChanged(home.pendingSwapsCount)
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

    // Sync local install & uninstall status to Supabase `tester_status` whenever data or foreground resume updates
    LaunchedEffect(data?.todayCheckins, resumeTick) {
        val list = data?.todayCheckins ?: return@LaunchedEffect
        if (InstallVerificationManager().syncAllActiveTests(context, list)) {
            load(isPull = false)
        }
    }

    // Live updates via Realtime (debounced/conflated)
    LaunchedEffect(Unit) {
        runCatching {
            RealtimeFeeds.discoverChanges().collect {
                delay(1_500)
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
                        // Clean 2-action Header (Swap is a dedicated bottom tab)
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
                                    fontFamily = Bricolage, fontWeight = FontWeight.Bold, fontSize = 22.sp, lineHeight = 24.sp,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis
                                )
                            }
                            CircleIconButton(
                                icon = AtcIcons.Trophy,
                                onClick = onNavigateToLeaderboard,
                                modifier = Modifier.testTag("home_leaderboard_button"),
                                contentDescription = "Leaderboard"
                            )
                            Spacer(Modifier.width(8.dp))
                            CircleIconButton(
                                icon = AtcIcons.Bell,
                                onClick = onNavigateToInbox,
                                badge = d.unreadNotifications > 0,
                                contentDescription = "Notifications"
                            )
                        }

                        Column(
                            Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp),
                            verticalArrangement = Arrangement.spacedBy(20.dp)
                        ) {
                            // Hero: user's active apps or clear onboarding step
                            val myApps = d.myApps.ifEmpty { listOfNotNull(d.myApp) }
                            if (myApps.isNotEmpty()) {
                                val safeIdx = selectedMyAppIndex.coerceIn(myApps.indices)
                                val app = myApps[safeIdx]
                                Column(
                                    Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(c.heroBg).padding(20.dp),
                                    verticalArrangement = Arrangement.spacedBy(14.dp)
                                ) {
                                    if (myApps.size > 1) {
                                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            myApps.forEachIndexed { idx, item ->
                                                val activeTab = idx == safeIdx
                                                Box(
                                                    Modifier
                                                        .clip(CircleShape)
                                                        .background(if (activeTab) c.heroAccent else c.heroSegOff)
                                                        .clickable { selectedMyAppIndex = idx }
                                                        .padding(horizontal = 10.dp, vertical = 5.dp)
                                                ) {
                                                    Text(
                                                        item.title,
                                                        color = if (activeTab) c.onAccent else c.heroInk,
                                                        fontWeight = FontWeight.Bold,
                                                        fontSize = 12.sp,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                }
                                            }
                                        }
                                    }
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
                                        Text("${app.joinedCount}", color = c.heroInk, fontFamily = Bricolage, fontWeight = FontWeight.ExtraBold, fontSize = 56.sp, lineHeight = 56.sp)
                                        Spacer(Modifier.width(8.dp))
                                        Text("of ${app.testersNeeded} testers", color = c.heroMuted, fontSize = 17.sp, modifier = Modifier.padding(bottom = 8.dp))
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
                            } else {
                                val canAddNow = d.canListApp
                                    ?: (d.activeTestsCount >= 1 || d.karma >= 1 || d.todayCheckins.isNotEmpty())
                                Column(
                                    Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(c.heroBg).padding(20.dp),
                                    verticalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    Text(
                                        if (canAddNow) "Ready to list your app" else "Test 1 app to unlock your queue",
                                        color = c.heroInk,
                                        fontFamily = Bricolage,
                                        fontWeight = FontWeight.ExtraBold,
                                        fontSize = 22.sp
                                    )
                                    Text(
                                        if (canAddNow) "Add your closed-testing app and watch real testers & daily check-ins live."
                                        else "Pick any app below or in Discover to join a 14-day test, then list your own app for 12+ testers.",
                                        color = c.heroMuted,
                                        fontSize = 13.sp,
                                        lineHeight = 19.sp
                                    )
                                    PillButton(
                                        text = if (canAddNow) "Add your app" else "Browse Discover",
                                        onClick = if (canAddNow) onNavigateToAddApp else onNavigateToDiscover,
                                        modifier = Modifier.fillMaxWidth(),
                                        height = 48.dp,
                                        container = if (c.isDark) c.heroInk else c.accent,
                                        content = if (c.isDark) c.accent else c.onAccent,
                                        trailingIcon = AtcIcons.Arrow
                                    )
                                }
                            }

                            // Contextual Swap alert banner when user has pending or active swaps
                            if (d.pendingSwapsCount > 0 || d.activeSwapsCount > 0) {
                                AtcCard(
                                    onClick = onNavigateToSwapHub,
                                    modifier = Modifier.testTag("home_swap_card")
                                ) {
                                    Row(
                                        Modifier
                                            .background(if (d.pendingSwapsCount > 0) Lime.copy(alpha = if (c.isDark) 0.14f else 0.28f) else Color.Transparent)
                                            .padding(horizontal = 14.dp, vertical = 12.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Box(
                                            Modifier.size(40.dp).clip(CircleShape).background(Lime),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            AtcIcon(AtcIcons.Swap, Color(0xFF121212), 20.dp)
                                        }
                                        Spacer(Modifier.width(12.dp))
                                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                            Text(
                                                if (d.pendingSwapsCount > 0) "Swap request waiting" else "Active 1-to-1 Swaps",
                                                color = c.ink,
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 15.sp
                                            )
                                            Text(
                                                text = if (d.pendingSwapsCount > 0) {
                                                    "${d.pendingSwapsCount} pending request · Accept to pair & earn +3 Karma"
                                                } else {
                                                    "${d.activeSwapsCount} active swap · Open Swap tab to track"
                                                },
                                                color = if (d.pendingSwapsCount > 0) (if (c.isDark) Lime else Color(0xFF15803D)) else c.muted,
                                                fontWeight = if (d.pendingSwapsCount > 0) FontWeight.SemiBold else FontWeight.Normal,
                                                fontSize = 12.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        Spacer(Modifier.width(8.dp))
                                        AtcIcon(AtcIcons.Chevron, c.ink, 20.dp)
                                    }
                                }
                            }

                            // Today's check-ins
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                val done = d.todayCheckins.count { it.checkedInToday }
                                val totalCheckins = d.todayCheckins.size
                                SectionHeader(
                                    "Today's check-ins",
                                    if (totalCheckins > 0) "$done / $totalCheckins done" else null
                                )
                                if (totalCheckins > 0) {
                                    ThinBar(done / totalCheckins.toFloat())
                                }
                                if (d.todayCheckins.isEmpty()) {
                                    AtcCard(onClick = onNavigateToDiscover) {
                                        Row(
                                            Modifier.padding(16.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                                        ) {
                                            Box(
                                                Modifier.size(40.dp).clip(CircleShape).background(c.surfaceAlt),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                AtcIcon(AtcIcons.Compass, c.ink, 20.dp)
                                            }
                                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                                Text("No active tests yet", color = c.ink, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                                                Text("Browse Discover to join an app and start your 14-day streak.", color = c.muted, fontSize = 13.sp, lineHeight = 18.sp)
                                            }
                                            AtcIcon(AtcIcons.Chevron, c.muted, 20.dp)
                                        }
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
                                                    "Day ${ci.daysDone}/${ci.requiredDays} · ${ci.streak}d streak",
                                                    color = c.muted, fontSize = 12.sp
                                                )
                                                Text(
                                                    text = if (isInstalled) "Installed ✓" else "Install required",
                                                    color = if (isInstalled) (if (c.isDark) Lime else Color(0xFF1B5E20)) else c.danger,
                                                    fontWeight = FontWeight.SemiBold,
                                                    fontSize = 12.sp
                                                )
                                            }
                                            Spacer(Modifier.width(8.dp))
                                            Box(
                                                Modifier
                                                    .heightIn(min = 48.dp)
                                                    .widthIn(min = 96.dp)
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
                                                        isDone -> "Done ✓"
                                                        busy -> "…"
                                                        !isInstalled -> "Install"
                                                        else -> "Check in"
                                                    },
                                                    color = when {
                                                        isDone -> c.onAccent
                                                        !isInstalled -> c.ink
                                                        else -> c.accent
                                                    },
                                                    fontWeight = FontWeight.Bold, fontSize = 13.sp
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
                                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                                Text(n.title, color = c.ink, fontWeight = FontWeight.Bold, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                Text(
                                                    "@${n.ownerName} · $joined/$target slots · ${n.spotsLeft} left",
                                                    color = c.muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
                                                )
                                                if (n.ownerIsOnline || n.ownerActiveToday || !n.ownerLastSeenAt.isNullOrBlank()) {
                                                    OnlineStatusBadge(
                                                        isOnline = n.ownerIsOnline,
                                                        lastSeenAt = n.ownerLastSeenAt,
                                                        activeToday = n.ownerActiveToday
                                                    )
                                                }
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
