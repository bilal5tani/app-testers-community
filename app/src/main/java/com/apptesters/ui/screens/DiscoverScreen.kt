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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.apptesters.data.RealtimeFeeds
import com.apptesters.data.dto.DiscoverAppDto
import com.apptesters.data.repository.AppsRepository
import com.apptesters.domain.userMessage
import com.apptesters.ui.components.*
import com.apptesters.ui.theme.Atc
import com.apptesters.ui.theme.Bricolage
import com.apptesters.ui.theme.Lime
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val CATEGORIES = listOf<Pair<String?, String>>(
    null to "All", "tools" to "Tools", "games" to "Games",
    "education" to "Education", "lifestyle" to "Lifestyle", "other" to "Other"
)
private const val PAGE = 20

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DiscoverScreen(
    onNavigateToAppDetail: (String) -> Unit = {},
    onNavigateToLeaderboard: () -> Unit = {}
) {
    val c = Atc.colors
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var query by remember { mutableStateOf("") }
    var category by remember { mutableStateOf<String?>(null) }
    var apps by remember { mutableStateOf<List<DiscoverAppDto>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var isRefreshing by remember { mutableStateOf(false) }
    var loadingMore by remember { mutableStateOf(false) }
    var endReached by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }

    suspend fun fetchDiscover(isPullRefresh: Boolean = false) {
        if (isPullRefresh) isRefreshing = true else if (apps.isEmpty()) loading = true
        val currentLimit = maxOf(PAGE, apps.size)
        val r = AppsRepository().discover(query.trim().ifEmpty { null }, category, currentLimit, 0)
        r.onSuccess {
            apps = it
            endReached = it.size < currentLimit
            error = null
        }
        r.onFailure {
            if (apps.isEmpty()) error = it.userMessage()
            else snackbar.showSnackbar(it.userMessage())
        }
        loading = false
        isRefreshing = false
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

    // Live slot & session updates via Supabase Realtime
    LaunchedEffect(query, category) {
        runCatching {
            RealtimeFeeds.discoverChanges().collect {
                delay(400)
                val currentLimit = maxOf(PAGE, apps.size)
                AppsRepository().discover(query.trim().ifEmpty { null }, category, currentLimit, 0)
                    .onSuccess {
                        apps = it
                        endReached = it.size < currentLimit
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
                    .padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        "Discover", color = c.ink, fontFamily = Bricolage,
                        fontWeight = FontWeight.ExtraBold, fontSize = 32.sp, lineHeight = 34.sp
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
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
                                    .border(1.5.dp, c.line, CircleShape)
                                    .padding(horizontal = 10.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                AtcIcon(AtcIcons.Trophy, c.ink, 14.dp)
                                Text("Ranks", color = c.ink, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                            }
                        }
                        Row(
                            Modifier
                                .clip(CircleShape)
                                .background(Lime)
                                .border(1.5.dp, Color(0xFF121212), CircleShape)
                                .padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(Modifier.size(7.dp).clip(CircleShape).background(Color(0xFF121212)))
                            Spacer(Modifier.width(6.dp))
                            Text("Live slots", color = Color(0xFF121212), fontWeight = FontWeight.Bold, fontSize = 12.sp)
                        }
                    }
                }
                SearchField(query, { query = it }, "Search apps or developers")
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
                    apps.isEmpty() -> EmptyBox("No apps found. Try another search or category.", Modifier.fillMaxSize())
                    else -> LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        item {
                            Text(
                                "${apps.size} apps in the community queue",
                                color = c.muted, fontSize = 13.sp,
                                modifier = Modifier.fillMaxWidth().widthIn(max = 640.dp)
                            )
                        }
                        items(apps, key = { it.id }) { app ->
                            val target = app.testersNeeded.coerceAtLeast(1)
                            val joined = app.joinedCount.coerceAtLeast((target - app.spotsLeft).coerceAtLeast(0))
                            val testing = app.myStatus == "joined"
                            val sessionActive = app.status == "testing" || app.spotsLeft <= 0
                            AtcCard(
                                onClick = { onNavigateToAppDetail(app.id) },
                                modifier = Modifier.widthIn(max = 640.dp).testTag("discover_app_card")
                            ) {
                                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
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
                                            if (app.ownerActiveToday) {
                                                Box(
                                                    Modifier
                                                        .clip(CircleShape)
                                                        .background(Lime.copy(alpha = 0.25f))
                                                        .padding(horizontal = 8.dp, vertical = 2.dp)
                                                ) {
                                                    Text(
                                                        "Active tester today",
                                                        color = if (c.isDark) Lime else Color(0xFF121212),
                                                        fontWeight = FontWeight.Bold,
                                                        fontSize = 11.sp
                                                    )
                                                }
                                            }
                                        }
                                        Spacer(Modifier.width(8.dp))
                                        TagPill(app.category.replaceFirstChar { it.uppercase() })
                                    }

                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                            Row(
                                                Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text(
                                                    "$joined / $target slots",
                                                    color = c.ink, fontWeight = FontWeight.Bold, fontSize = 13.sp
                                                )
                                                Text(
                                                    text = when {
                                                        sessionActive && app.qualifiedDays > 0 ->
                                                            "14d session · Day ${app.qualifiedDays}/${app.requiredDays}"
                                                        sessionActive -> "Full · 14d session"
                                                        else -> "${app.spotsLeft} spots left"
                                                    },
                                                    color = if (sessionActive) (if (c.isDark) Lime else c.ink) else c.muted,
                                                    fontWeight = if (sessionActive) FontWeight.SemiBold else FontWeight.Normal,
                                                    fontSize = 12.sp
                                                )
                                            }
                                            ThinBar(joined / target.toFloat())
                                        }
                                        Spacer(Modifier.width(12.dp))
                                        val btnBg = when {
                                            testing -> c.track
                                            app.spotsLeft <= 0 -> c.surfaceAlt
                                            else -> c.accent
                                        }
                                        val btnFg = when {
                                            testing -> c.ink
                                            app.spotsLeft <= 0 -> c.muted
                                            else -> c.onAccent
                                        }
                                        Box(
                                            Modifier
                                                .heightIn(min = 48.dp)
                                                .clip(CircleShape)
                                                .background(btnBg)
                                                .padding(horizontal = 18.dp),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(
                                                text = when {
                                                    testing -> "Testing ✓"
                                                    app.spotsLeft <= 0 -> "Full"
                                                    else -> "Test"
                                                },
                                                color = btnFg, fontWeight = FontWeight.Bold, fontSize = 14.sp
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        if (!endReached) {
                            item {
                                PillButton(
                                    if (loadingMore) "Loading..." else "Load more",
                                    onClick = {
                                        scope.launch {
                                            loadingMore = true
                                            val r = AppsRepository().discover(query.trim().ifEmpty { null }, category, PAGE, apps.size)
                                            r.onSuccess {
                                                apps = apps + it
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
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
    }
}
