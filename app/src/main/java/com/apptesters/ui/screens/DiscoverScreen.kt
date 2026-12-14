package com.apptesters.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.apptesters.data.AuthRepository
import com.apptesters.data.RealtimeFeeds
import com.apptesters.data.dto.DiscoverAppDto
import com.apptesters.data.dto.TesterFaceDto
import com.apptesters.data.repository.AppsRepository
import com.apptesters.data.repository.PreferencesRepository
import com.apptesters.data.repository.ProfileRepository
import com.apptesters.domain.userMessage
import com.apptesters.ui.components.*
import com.apptesters.ui.theme.Atc
import com.apptesters.ui.theme.Bricolage
import com.apptesters.ui.theme.Lime
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.OffsetDateTime

private val CATEGORIES = listOf<Pair<String?, String>>(
    null to "All", "tools" to "Tools", "games" to "Games",
    "education" to "Education", "lifestyle" to "Lifestyle", "other" to "Other"
)
private const val PAGE = 20

object DiscoverBadge {
    private val _hasNew = MutableStateFlow(false)
    val hasNew: StateFlow<Boolean> = _hasNew.asStateFlow()

    private val _myAppIds = MutableStateFlow<Set<String>>(emptySet())
    val myAppIds: StateFlow<Set<String>> = _myAppIds.asStateFlow()

    private var baselineMs: Long? = null
    private var seenIds: Set<String> = emptySet()
    private var trackedApps: List<DiscoverAppDto> = emptyList()

    fun updateContext(baselineMs: Long?, seenIds: Set<String>) {
        this.baselineMs = baselineMs
        this.seenIds = seenIds
        recompute()
    }

    fun setMyAppIds(ids: Set<String>) {
        _myAppIds.value = ids
        recompute()
    }

    fun updateApps(apps: List<DiscoverAppDto>) {
        this.trackedApps = apps
        recompute()
    }

    fun markSeenLocally(appId: String) {
        if (appId.isBlank()) return
        seenIds = seenIds + appId
        recompute()
    }

    private fun recompute() {
        val base = baselineMs
        val mine = _myAppIds.value
        _hasNew.value = if (base == null) {
            false
        } else {
            trackedApps.any { isAppNew(it, base, seenIds, mine) }
        }
    }
}

private fun parseListedAtMillis(raw: String?): Long? {
    if (raw.isNullOrBlank()) return null
    return runCatching { OffsetDateTime.parse(raw).toInstant().toEpochMilli() }.getOrNull()
        ?: runCatching { Instant.parse(raw).toEpochMilli() }.getOrNull()
}

private fun isAppNew(
    app: DiscoverAppDto,
    baselineMs: Long?,
    seenAppIds: Set<String>,
    myAppIds: Set<String>
): Boolean {
    if (baselineMs == null) return false
    if (app.id in seenAppIds) return false
    if (app.id in myAppIds) return false
    if (app.myStatus != null) return false
    val listedMs = parseListedAtMillis(app.createdAt) ?: return false
    return listedMs > baselineMs
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DiscoverScreen(
    onNavigateToAppDetail: (String) -> Unit = {},
    onNavigateToLeaderboard: () -> Unit = {},
    onNavigateToUserProfile: (String) -> Unit = {}
) {
    val c = Atc.colors
    val context = LocalContext.current
    val prefs = remember { PreferencesRepository(context.applicationContext) }
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val seenAppIds by prefs.seenAppIdsFlow.collectAsState(initial = emptySet())
    val myAppIds by DiscoverBadge.myAppIds.collectAsState()
    var baselineMs by remember { mutableStateOf<Long?>(null) }
    var query by remember { mutableStateOf("") }
    var category by remember { mutableStateOf<String?>(null) }
    var onlineOnly by remember { mutableStateOf(false) }
    var apps by remember { mutableStateOf<List<DiscoverAppDto>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var isRefreshing by remember { mutableStateOf(false) }
    var loadingMore by remember { mutableStateOf(false) }
    var endReached by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var myPlayEmail by remember { mutableStateOf<String?>(null) }
    var playEmailPromptAppId by remember { mutableStateOf<String?>(null) }
    var actionBusyAppId by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        baselineMs = prefs.getOrCreateDiscoverBaseline()
        myPlayEmail = ProfileRepository().getProfile().getOrNull()?.private?.playEmail
    }

    LaunchedEffect(baselineMs, seenAppIds) {
        DiscoverBadge.updateContext(baselineMs, seenAppIds)
    }

    LaunchedEffect(apps, query, category) {
        if (query.isBlank() && category == null) {
            DiscoverBadge.updateApps(apps)
        }
    }

    suspend fun fetchDiscover(isPullRefresh: Boolean = false) {
        if (isPullRefresh) isRefreshing = true else if (apps.isEmpty()) loading = true
        val r = AppsRepository().discover(query.trim().ifEmpty { null }, category, maxOf(PAGE, apps.size).coerceAtMost(50), 0)
        r.onSuccess {
            apps = it
            endReached = it.size < PAGE
            error = null
        }
        r.onFailure {
            if (apps.isEmpty()) error = it.userMessage()
            else snackbar.showSnackbar(it.userMessage())
        }
        loading = false
        isRefreshing = false
    }

    fun openAppDetail(appId: String) {
        DiscoverBadge.markSeenLocally(appId)
        scope.launch {
            prefs.markAppSeen(appId)
            onNavigateToAppDetail(appId)
        }
    }

    fun runCardAction(appId: String, okMessage: String, block: suspend () -> Result<Unit>) {
        if (actionBusyAppId != null) return
        scope.launch {
            actionBusyAppId = appId
            val r = block()
            actionBusyAppId = null
            if (r.isSuccess) {
                snackbar.showSnackbar(okMessage)
                fetchDiscover()
            } else {
                snackbar.showSnackbar(r.exceptionOrNull()?.userMessage() ?: "Something went wrong.")
            }
        }
    }

    if (playEmailPromptAppId != null) {
        val targetAppId = playEmailPromptAppId!!
        val defaultEmail = remember(myPlayEmail) {
            myPlayEmail?.takeIf { it.isNotBlank() }
                ?: AuthRepository(context).currentUser?.email.orEmpty()
        }
        PlayEmailJoinDialog(
            initialEmail = defaultEmail,
            busy = actionBusyAppId != null,
            onDismiss = { playEmailPromptAppId = null },
            onConfirm = { clean ->
                playEmailPromptAppId = null
                scope.launch {
                    actionBusyAppId = targetAppId
                    val profRes = ProfileRepository().updateProfile(playEmail = clean)
                    if (profRes.isSuccess) {
                        myPlayEmail = clean
                        val joinRes = AppsRepository().joinApp(targetAppId)
                        actionBusyAppId = null
                        if (joinRes.isSuccess) {
                            snackbar.showSnackbar("Joined! Your 14-day test starts today.")
                            fetchDiscover()
                        } else {
                            snackbar.showSnackbar(joinRes.exceptionOrNull()?.userMessage() ?: "Could not join.")
                        }
                    } else {
                        actionBusyAppId = null
                        snackbar.showSnackbar(profRes.exceptionOrNull()?.userMessage() ?: "Could not save email.")
                    }
                }
            }
        )
    }

    LaunchedEffect(query, category, reload) {
        if (query.isNotEmpty()) delay(350)
        loading = apps.isEmpty()
        error = null
        val r = AppsRepository().discover(query.trim().ifEmpty { null }, category, PAGE, 0)
        r.onSuccess {
            apps = it
            endReached = it.size < PAGE
            error = null
        }
        r.onFailure {
            if (apps.isEmpty()) error = it.userMessage()
            else snackbar.showSnackbar(it.userMessage())
        }
        loading = false
    }

    // Live app listing updates via Supabase Realtime (single persistent subscription, independent of search/category)
    val latestQuery by rememberUpdatedState(query)
    val latestCategory by rememberUpdatedState(category)
    val latestAppsSize by rememberUpdatedState(apps.size)
    LaunchedEffect(Unit) {
        runCatching {
            RealtimeFeeds.discoverChanges().collect {
                delay(1_500)
                val currentLimit = maxOf(PAGE, latestAppsSize).coerceAtMost(50)
                AppsRepository().discover(latestQuery.trim().ifEmpty { null }, latestCategory, currentLimit, 0)
                    .onSuccess { refreshed ->
                        apps = if (latestAppsSize > 50) {
                            (refreshed + apps.drop(refreshed.size)).distinctBy { it.id }
                        } else {
                            refreshed
                        }
                        if (latestAppsSize <= 50) {
                            endReached = refreshed.size < currentLimit
                        }
                    }
            }
        }
    }

    Box(Modifier.fillMaxSize().background(c.bg).statusBarsPadding()) {
        Column(
            Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Column(
                Modifier.fillMaxWidth().widthIn(max = 640.dp)
                    .padding(top = 12.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "Discover", color = c.ink, fontFamily = Bricolage,
                            fontWeight = FontWeight.ExtraBold, fontSize = 30.sp, lineHeight = 32.sp
                        )
                        Text(
                            "Join 14-day closed tests from active devs",
                            color = c.muted, fontSize = 13.sp
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Box(
                        Modifier
                            .heightIn(min = 48.dp)
                            .clip(CircleShape)
                            .clickable { onNavigateToLeaderboard() }
                            .testTag("discover_leaderboard_button"),
                        contentAlignment = Alignment.Center
                    ) {
                        Row(
                            Modifier
                                .clip(CircleShape)
                                .background(c.surface)
                                .border(1.dp, if (c.isDark) c.line else c.divider, CircleShape)
                                .padding(horizontal = 12.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            AtcIcon(AtcIcons.Trophy, c.ink, 15.dp)
                            Text("Ranks", color = c.ink, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        }
                    }
                }
                Box(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
                    SearchField(query, { query = it }, "Search apps or developers")
                }
                LazyRow(
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(CATEGORIES) { (value, label) -> AtcChip(label, category == value) { category = value } }
                }
            }

            PullToRefreshBox(
                isRefreshing = isRefreshing,
                onRefresh = { scope.launch { fetchDiscover(isPullRefresh = true) } },
                modifier = Modifier.weight(1f).fillMaxWidth()
            ) {
                when {
                    loading && apps.isEmpty() -> LoadingBox(Modifier.fillMaxSize())
                    error != null && apps.isEmpty() -> ErrorBox(error!!, onRetry = { reload++ }, modifier = Modifier.fillMaxSize())
                    apps.isEmpty() -> EmptyBox(
                        text = "No apps matched your search or category.",
                        title = "No apps found",
                        actionLabel = if (query.isNotEmpty() || category != null) "Clear filters" else null,
                        onAction = if (query.isNotEmpty() || category != null) {
                            { query = ""; category = null }
                        } else null,
                        modifier = Modifier.fillMaxSize()
                    )
                    else -> {
                        val visibleApps = if (onlineOnly) apps.filter { it.ownerIsOnline } else apps
                        val onlineCount = apps.count { it.ownerIsOnline }
                        LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        item(key = "discover_queue_header") {
                            Row(
                                Modifier.fillMaxWidth().widthIn(max = 640.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    if (onlineOnly) "${visibleApps.size} online developers" else "${visibleApps.size} apps in the community queue",
                                    color = c.muted, fontSize = 13.sp,
                                    modifier = Modifier.weight(1f)
                                )
                                Spacer(Modifier.width(8.dp))
                                OnlineFilterPill(
                                    label = "Online only ($onlineCount)",
                                    selected = onlineOnly,
                                    showOnlineDot = true,
                                    modifier = Modifier.testTag("discover_online_only_toggle"),
                                    onClick = { onlineOnly = !onlineOnly }
                                )
                            }
                        }
                        if (visibleApps.isEmpty()) {
                            item(key = "discover_online_empty") {
                                AtcCard(Modifier.widthIn(max = 640.dp)) {
                                    Column(
                                        Modifier.padding(18.dp),
                                        verticalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        Text(
                                            "No developers in this view are online right now.",
                                            color = c.muted, fontSize = 14.sp
                                        )
                                        PillButton(
                                            text = "Show all developers",
                                            onClick = { onlineOnly = false },
                                            height = 48.dp,
                                            outlined = true,
                                            content = c.ink,
                                            modifier = Modifier.fillMaxWidth().testTag("discover_reset_online_button")
                                        )
                                    }
                                }
                            }
                        }
                        items(visibleApps, key = { it.id }) { app ->
                            val isOwn = app.isOwner || app.id in myAppIds
                            val isNew = isAppNew(app, baselineMs, seenAppIds, myAppIds)
                            DiscoverAppCard(
                                app = app,
                                isOwn = isOwn,
                                isNew = isNew,
                                busy = actionBusyAppId == app.id,
                                onOpenDetail = { openAppDetail(app.id) },
                                onOpenProfile = onNavigateToUserProfile,
                                onJoin = {
                                    if (myPlayEmail.isNullOrBlank()) {
                                        playEmailPromptAppId = app.id
                                    } else {
                                        runCardAction(app.id, "Joined! Your 14-day session starts today.") {
                                            AppsRepository().joinApp(app.id)
                                        }
                                    }
                                },
                                onJoinWaitlist = {
                                    runCardAction(app.id, "Added to waitlist. We'll notify you when a spot opens.") {
                                        AppsRepository().joinWaitlist(app.id)
                                    }
                                },
                                onLeaveWaitlist = {
                                    runCardAction(app.id, "Removed from waitlist.") {
                                        AppsRepository().leaveWaitlist(app.id)
                                    }
                                },
                                onRequestRejoin = {
                                    runCardAction(app.id, "Request sent to the developer.") {
                                        AppsRepository().requestRejoin(app.id)
                                    }
                                }
                            )
                        }
                        if (!endReached) {
                            item(key = "discover_load_more") {
                                PillButton(
                                    if (loadingMore) "Loading..." else "Load more",
                                    onClick = {
                                        scope.launch {
                                            loadingMore = true
                                            val r = AppsRepository().discover(query.trim().ifEmpty { null }, category, PAGE, apps.size)
                                            r.onSuccess {
                                                apps = (apps + it).distinctBy { app -> app.id }
                                                endReached = it.size < PAGE
                                            }
                                            r.onFailure {
                                                snackbar.showSnackbar(it.userMessage())
                                            }
                                            loadingMore = false
                                        }
                                    },
                                    enabled = !loadingMore, outlined = true, content = c.ink, height = 48.dp,
                                    modifier = Modifier.fillMaxWidth().widthIn(max = 640.dp)
                                )
                            }
                        }
                    }
                    }
                }
            }
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
    }
}

@Composable
private fun DiscoverAppCard(
    app: DiscoverAppDto,
    isOwn: Boolean,
    isNew: Boolean,
    busy: Boolean,
    onOpenDetail: () -> Unit,
    onOpenProfile: (String) -> Unit,
    onJoin: () -> Unit,
    onJoinWaitlist: () -> Unit,
    onLeaveWaitlist: () -> Unit,
    onRequestRejoin: () -> Unit
) {
    val c = Atc.colors
    val target = app.testersNeeded.coerceAtLeast(1)
    val joined = app.joinedCount.coerceAtLeast((target - app.spotsLeft).coerceAtLeast(0))
    val isActiveStatus = app.status == "recruiting" || app.status == "testing"
    val isFull = app.spotsLeft <= 0

    val buttonState: Pair<String, () -> Unit>? = when {
        isOwn -> "Manage" to onOpenDetail
        app.myStatus == "joined" -> "Open" to onOpenDetail
        app.myStatus == "dropped" -> "Request rejoin" to onRequestRejoin
        app.myStatus == null && isActiveStatus && !isFull -> "Join" to onJoin
        app.myStatus == null && isActiveStatus && isFull ->
            if (app.myWaitlisted) "Waitlisted" to onLeaveWaitlist else "Join waitlist" to onJoinWaitlist
        else -> null
    }

    val isPrimaryCta = buttonState?.first == "Join"
    val isJoinedBtn = buttonState?.first == "Open" || buttonState?.first == "Manage"

    AtcCard(
        onClick = onOpenDetail,
        modifier = Modifier.widthIn(max = 640.dp).testTag("discover_app_card")
    ) {
        Box(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AppIcon(app.iconUrl, app.title, 52.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(
                            app.title, color = c.ink, fontWeight = FontWeight.Bold,
                            fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            "@${app.ownerName} · Karma ${app.ownerKarma}",
                            color = c.muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
                        )
                        if (app.ownerIsOnline || app.ownerActiveToday || !app.ownerLastSeenAt.isNullOrBlank()) {
                            OnlineStatusBadge(
                                isOnline = app.ownerIsOnline,
                                lastSeenAt = app.ownerLastSeenAt,
                                activeToday = app.ownerActiveToday
                            )
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                    TagPill(app.category.replaceFirstChar { it.uppercase() })
                }

                // Light seat row: min(testers_needed, 20) circles, first opted_in filled, up to 5 with avatars
                DiscoverSeatRow(
                    testersNeeded = target,
                    optedIn = joined,
                    faces = app.faces,
                    onAvatarClick = onOpenProfile
                )

                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = if (app.spotsLeft > 0) "$joined booked · ${app.spotsLeft} open" else "Full",
                                color = c.ink,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp
                            )
                            if (app.spotsLeft in 1..3) {
                                Text(
                                    text = "${app.spotsLeft} more needed",
                                    color = if (c.isDark) Lime else Color(0xFF15803D),
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 12.sp
                                )
                            } else if (isFull && app.qualifiedDays > 0) {
                                Text(
                                    text = "Day ${app.qualifiedDays}/${app.requiredDays}",
                                    color = if (c.isDark) Lime else c.ink,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 12.sp
                                )
                            }
                        }
                        ThinBar(joined / target.toFloat())
                    }

                    if (buttonState != null) {
                        Spacer(Modifier.width(12.dp))
                        val (label, action) = buttonState
                        val btnBg = when {
                            isPrimaryCta -> c.accent
                            isJoinedBtn -> c.track
                            else -> c.surfaceAlt
                        }
                        val btnFg = when {
                            isPrimaryCta -> c.onAccent
                            else -> c.ink
                        }
                        Box(
                            Modifier
                                .heightIn(min = 48.dp)
                                .clip(CircleShape)
                                .background(btnBg)
                                .then(
                                    if (!isPrimaryCta && !isJoinedBtn) Modifier.border(1.dp, c.line, CircleShape)
                                    else Modifier
                                )
                                .clickable(enabled = !busy) { action() }
                                .padding(horizontal = 16.dp)
                                .testTag("discover_card_action_${app.id}"),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = if (busy) "..." else label,
                                color = btnFg,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
            if (isNew) {
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 10.dp, end = 12.dp)
                        .size(9.dp)
                        .clip(CircleShape)
                        .background(c.danger)
                        .testTag("discover_new_dot_${app.id}")
                )
            }
        }
    }
}

@Composable
private fun DiscoverSeatRow(
    testersNeeded: Int,
    optedIn: Int,
    faces: List<TesterFaceDto>,
    onAvatarClick: (String) -> Unit
) {
    val c = Atc.colors
    val seatCount = testersNeeded.coerceIn(1, 20)
    val filledCount = optedIn.coerceIn(0, seatCount)
    val avatarFaces = faces.take(minOf(5, filledCount))
    val filledColor = if (c.isDark) Lime else c.ink

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        for (i in 0 until seatCount) {
            when {
                i < avatarFaces.size -> {
                    val face = avatarFaces[i]
                    Box(
                        modifier = Modifier
                            .size(20.dp)
                            .clip(CircleShape)
                            .border(1.5.dp, c.bg, CircleShape)
                            .background(tintFor(face.displayName))
                            .clickable { onAvatarClick(face.id) },
                        contentAlignment = Alignment.Center
                    ) {
                        if (!face.avatarUrl.isNullOrBlank()) {
                            AsyncImage(
                                model = face.avatarUrl,
                                contentDescription = "${face.displayName} profile",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        } else {
                            Text(
                                text = face.displayName.trim().take(1).uppercase().ifEmpty { "?" },
                                color = Color(0xFF121212),
                                fontWeight = FontWeight.Bold,
                                fontSize = 9.sp
                            )
                        }
                    }
                }
                i < filledCount -> {
                    Box(
                        Modifier
                            .size(9.dp)
                            .clip(CircleShape)
                            .background(filledColor)
                    )
                }
                else -> {
                    Box(
                        Modifier
                            .size(9.dp)
                            .clip(CircleShape)
                            .background(c.track)
                            .border(1.dp, c.line, CircleShape)
                    )
                }
            }
        }
    }
}
