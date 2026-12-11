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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.apptesters.data.dto.LeaderboardEntryDto
import com.apptesters.data.dto.LeaderboardResponseDto
import com.apptesters.data.dto.TestBackAppDto
import com.apptesters.data.repository.LeaderboardRepository
import com.apptesters.domain.userMessage
import com.apptesters.ui.components.*
import com.apptesters.ui.theme.Atc
import com.apptesters.ui.theme.Bricolage
import com.apptesters.ui.theme.Lime
import kotlinx.coroutines.launch

private const val LEADERBOARD_PAGE = 25

private val FILTERS = listOf(
    "all" to "Top XP",
    "streaks" to "Reciprocity streaks",
    "test_backs" to "Test-backs"
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LeaderboardScreen(
    onBack: () -> Unit = {},
    onOpenProfile: (String) -> Unit = {},
    onOpenApp: (String) -> Unit = {},
) {
    val c = Atc.colors
    val scope = rememberCoroutineScope()
    var filter by remember { mutableStateOf("all") }
    var data by remember { mutableStateOf<LeaderboardResponseDto?>(null) }
    var loading by remember { mutableStateOf(true) }
    var isRefreshing by remember { mutableStateOf(false) }
    var loadingMore by remember { mutableStateOf(false) }
    var hasMore by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var rulesOpen by remember { mutableStateOf(false) }

    suspend fun load(isPull: Boolean = false) {
        if (isPull) isRefreshing = true
        else if (data == null) loading = true
        val res = LeaderboardRepository().getLeaderboard(filter = filter, limit = LEADERBOARD_PAGE, offset = 0)
        res.onSuccess { resp ->
            data = resp
            hasMore = resp.hasMore ?: (resp.entries.size >= LEADERBOARD_PAGE && resp.entries.size < resp.totalTesters)
            error = null
        }
        res.onFailure {
            if (data == null) error = it.userMessage()
        }
        loading = false
        isRefreshing = false
    }

    suspend fun loadMore() {
        val current = data ?: return
        if (loadingMore || !hasMore) return
        loadingMore = true
        val res = LeaderboardRepository().getLeaderboard(
            filter = filter,
            limit = LEADERBOARD_PAGE,
            offset = current.entries.size
        )
        res.onSuccess { page ->
            val merged = (current.entries + page.entries).distinctBy { it.userId }
            data = current.copy(
                totalTesters = page.totalTesters,
                hasMore = page.hasMore,
                entries = merged
            )
            hasMore = page.hasMore ?: (page.entries.size >= LEADERBOARD_PAGE && merged.size < page.totalTesters)
        }
        loadingMore = false
    }

    LaunchedEffect(filter) { load() }

    if (rulesOpen) {
        AlertDialog(
            onDismissRequest = { rulesOpen = false },
            title = { Text("How points & tiers work") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Every action that helps fellow developers earn their 14-day closed test counts toward your rank:")
                    Text("• Completed 14-day test: +100 XP")
                    Text("• Mutual test-back: +40 XP")
                    Text("• Community karma point: +25 XP")
                    Text("• Active streak day: +15 XP")
                    Text("• Daily check-in: +5 XP")
                    Spacer(Modifier.height(4.dp))
                    Text("Tiers: Starter → Supporter (250+ XP) → Champion (700+ XP or 7d streak) → Legend (1500+ XP or 14d streak).")
                }
            },
            confirmButton = {
                TextButton(onClick = { rulesOpen = false }) { Text("Got it") }
            }
        )
    }

    Column(
        Modifier.fillMaxSize().background(c.bg).navigationBarsPadding(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        AtcTopBar(onBack = onBack) {
            Box(
                Modifier
                    .heightIn(min = 48.dp)
                    .clip(CircleShape)
                    .clickable { rulesOpen = true }
                    .padding(horizontal = 14.dp)
                    .testTag("leaderboard_rules_button"),
                contentAlignment = Alignment.Center
            ) {
                Text("XP rules", color = c.ink, fontWeight = FontWeight.Bold, fontSize = 14.sp)
            }
        }

        Column(
            Modifier.fillMaxWidth().widthIn(max = 640.dp).padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column {
                    Text(
                        "Leaderboard",
                        color = c.ink,
                        fontFamily = Bricolage,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 30.sp,
                        lineHeight = 32.sp
                    )
                    data?.let {
                        Text(
                            "${it.totalTesters} active community testers",
                            color = c.muted,
                            fontSize = 13.sp
                        )
                    }
                }
                Row(
                    Modifier
                        .clip(CircleShape)
                        .background(Lime)
                        .border(1.5.dp, c.onAccent, CircleShape)
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    AtcIcon(AtcIcons.Trophy, c.onAccent, 14.dp)
                    Text("Live ranks", color = c.onAccent, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                }
            }

            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(FILTERS) { (key, label) ->
                    AtcChip(label = label, selected = filter == key) { filter = key }
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        PullToRefreshBox(
            isRefreshing = isRefreshing,
            onRefresh = { scope.launch { load(isPull = true) } },
            modifier = Modifier.weight(1f).fillMaxWidth()
        ) {
            val d = data
            when {
                loading && d == null -> LoadingBox(Modifier.fillMaxSize())
                error != null && d == null -> ErrorBox(
                    error!!,
                    onRetry = { scope.launch { loading = true; load() } },
                    modifier = Modifier.fillMaxSize()
                )
                d != null && d.entries.isEmpty() -> EmptyBox(
                    "No rankings yet. Check in on an app to claim #1!",
                    Modifier.fillMaxSize()
                )
                d != null -> {
                    val topThree = d.entries.take(3)
                    val rest = if (d.entries.size > 3) d.entries.drop(3) else emptyList()

                    LazyColumn(
                        modifier = Modifier.fillMaxSize().testTag("leaderboard_list"),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 28.dp),
                        verticalArrangement = Arrangement.spacedBy(18.dp)
                    ) {
                        d.me?.let { me ->
                            item(key = "me_card") {
                                Box(Modifier.fillMaxWidth().widthIn(max = 640.dp)) {
                                    MyRankHeroCard(me, filter)
                                }
                            }
                        }

                        if (d.testBackRecommendations.isNotEmpty()) {
                            item(key = "test_back_section") {
                                Box(Modifier.fillMaxWidth().widthIn(max = 640.dp)) {
                                    TestBackQueueCard(
                                        apps = d.testBackRecommendations,
                                        onOpenApp = onOpenApp
                                    )
                                }
                            }
                        }

                        if (topThree.isNotEmpty()) {
                            item(key = "podium") {
                                Box(Modifier.fillMaxWidth().widthIn(max = 640.dp)) {
                                    TopPodiumSection(
                                        entries = topThree,
                                        filter = filter,
                                        onOpenProfile = onOpenProfile
                                    )
                                }
                            }
                        }

                        if (rest.isNotEmpty()) {
                            item(key = "all_ranks_header") {
                                Box(Modifier.fillMaxWidth().widthIn(max = 640.dp)) {
                                    SectionHeader("Community rankings", "${d.entries.size} ranked")
                                }
                            }
                            item(key = "rest_card") {
                                Box(Modifier.fillMaxWidth().widthIn(max = 640.dp)) {
                                    AtcCard {
                                        rest.forEachIndexed { idx, entry ->
                                            if (idx > 0) HorizontalDivider(color = c.divider)
                                            LeaderboardRow(
                                                entry = entry,
                                                filter = filter,
                                                onClick = { onOpenProfile(entry.userId) }
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        if (hasMore) {
                            item(key = "leaderboard_load_more") {
                                PillButton(
                                    text = if (loadingMore) "Loading..." else "Load more",
                                    onClick = { scope.launch { loadMore() } },
                                    enabled = !loadingMore,
                                    outlined = true,
                                    content = c.ink,
                                    height = 48.dp,
                                    modifier = Modifier.fillMaxWidth().widthIn(max = 640.dp).testTag("leaderboard_load_more_button")
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MyRankHeroCard(me: LeaderboardEntryDto, filter: String) {
    val c = Atc.colors
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(28.dp))
            .background(c.heroBg)
            .padding(20.dp)
            .testTag("leaderboard_my_rank_card"),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            LeaderboardAvatar(me.displayName, me.avatarUrl, 50.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("Your standing", color = c.heroMuted, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                Text(
                    me.displayName,
                    color = c.heroInk,
                    fontWeight = FontWeight.Bold,
                    fontSize = 17.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            TierPill(me.tier, darkBg = true)
        }

        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Bottom
        ) {
            Text(
                "#${me.rank}",
                color = c.heroAccent,
                fontFamily = Bricolage,
                fontWeight = FontWeight.ExtraBold,
                fontSize = 48.sp,
                lineHeight = 48.sp
            )
            Spacer(Modifier.width(10.dp))
            Column(Modifier.padding(bottom = 4.dp)) {
                Text("${me.xp} XP", color = c.heroInk, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Text(
                    when {
                        me.rank <= 1 -> "Leading the community"
                        me.pointsToNextRank > 0 -> "${me.pointsToNextRank} XP to pass #${me.rank - 1}"
                        else -> "Keep checking in daily"
                    },
                    color = c.heroMuted,
                    fontSize = 12.sp
                )
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MiniStatPill("Streak", "${me.streak}d", Modifier.weight(1f), highlight = filter == "streaks", icon = AtcIcons.Flame)
            MiniStatPill("Test-backs", "${me.testBacks}", Modifier.weight(1f), highlight = filter == "test_backs")
            MiniStatPill("Karma", "${me.karma}", Modifier.weight(1f), highlight = false)
        }
    }
}

@Composable
private fun MiniStatPill(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    highlight: Boolean,
    icon: androidx.compose.ui.graphics.vector.ImageVector? = null
) {
    val c = Atc.colors
    Column(
        modifier
            .clip(RoundedCornerShape(16.dp))
            .background(if (highlight) c.heroAccent.copy(alpha = 0.2f) else c.heroSegOff)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            if (icon != null) AtcIcon(icon, if (highlight) c.heroAccent else c.heroInk, 15.dp)
            Text(value, color = if (highlight) c.heroAccent else c.heroInk, fontFamily = Bricolage, fontWeight = FontWeight.ExtraBold, fontSize = 18.sp)
        }
        Text(label, color = c.heroMuted, fontSize = 11.sp)
    }
}

@Composable
private fun TestBackQueueCard(
    apps: List<TestBackAppDto>,
    onOpenApp: (String) -> Unit
) {
    val c = Atc.colors
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionHeader("Test back for +40 XP", "${apps.size} waiting")
        AtcCard {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "These developers joined your test. Join theirs back to boost your reciprocity score:",
                    color = c.muted,
                    fontSize = 13.sp,
                    lineHeight = 18.sp
                )
                apps.forEachIndexed { idx, app ->
                    if (idx > 0) HorizontalDivider(color = c.divider)
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .clickable { onOpenApp(app.appId) }
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        AppIcon(app.iconUrl, app.appName, 42.dp)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(app.appName, color = c.ink, fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                "@${app.ownerName} tested yours · ${app.spotsLeft} slots left",
                                color = c.muted,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Box(
                            Modifier
                                .heightIn(min = 36.dp)
                                .clip(CircleShape)
                                .background(Lime)
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text("Test back", color = c.onAccent, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TopPodiumSection(
    entries: List<LeaderboardEntryDto>,
    filter: String,
    onOpenProfile: (String) -> Unit
) {
    val first = entries.getOrNull(0)
    val second = entries.getOrNull(1)
    val third = entries.getOrNull(2)

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionHeader("Top testers")
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.Bottom
        ) {
            if (second != null) {
                PodiumCard(second, filter, height = 168.dp, modifier = Modifier.weight(1f)) {
                    onOpenProfile(second.userId)
                }
            } else {
                Spacer(Modifier.weight(1f))
            }

            if (first != null) {
                PodiumCard(first, filter, height = 192.dp, isChampion = true, modifier = Modifier.weight(1.1f)) {
                    onOpenProfile(first.userId)
                }
            }

            if (third != null) {
                PodiumCard(third, filter, height = 156.dp, modifier = Modifier.weight(1f)) {
                    onOpenProfile(third.userId)
                }
            } else {
                Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun PodiumCard(
    entry: LeaderboardEntryDto,
    filter: String,
    height: Dp,
    isChampion: Boolean = false,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val c = Atc.colors
    val cardBg = if (isChampion) c.heroBg else c.surface
    val titleColor = if (isChampion) c.heroInk else c.ink
    val subColor = if (isChampion) c.heroMuted else c.muted
    val metricColor = if (isChampion) c.heroAccent else c.ink
    val badgeBg = when (entry.rank) {
        1 -> if (isChampion && c.isDark) c.heroInk else Lime
        2 -> Color(0xFFDCD6FF)
        else -> Color(0xFFFFD9B8)
    }
    val badgeFg = if (isChampion && c.isDark && entry.rank == 1) c.heroBg else c.onAccent

    Column(
        modifier
            .heightIn(min = height)
            .clip(RoundedCornerShape(22.dp))
            .background(cardBg)
            .then(
                if (entry.isMe) Modifier.border(2.dp, Lime, RoundedCornerShape(22.dp))
                else if (isChampion && !c.isDark) Modifier.border(1.5.dp, Lime, RoundedCornerShape(22.dp))
                else Modifier
            )
            .clickable { onClick() }
            .padding(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Box(
            Modifier
                .clip(CircleShape)
                .background(badgeBg)
                .padding(horizontal = 10.dp, vertical = 3.dp)
        ) {
            Text("#${entry.rank}", color = badgeFg, fontWeight = FontWeight.ExtraBold, fontSize = 12.sp)
        }

        LeaderboardAvatar(entry.displayName, entry.avatarUrl, if (isChampion) 54.dp else 44.dp)

        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                entry.displayName,
                color = titleColor,
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center
            )
            Text(
                primaryMetric(entry, filter),
                color = metricColor,
                fontFamily = Bricolage,
                fontWeight = FontWeight.ExtraBold,
                fontSize = 15.sp
            )
            Text(
                "${entry.streak}d streak · ${entry.testBacks} back",
                color = subColor,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun LeaderboardRow(
    entry: LeaderboardEntryDto,
    filter: String,
    onClick: () -> Unit
) {
    val c = Atc.colors
    Row(
        Modifier
            .fillMaxWidth()
            .then(if (entry.isMe) Modifier.background(Lime.copy(alpha = 0.14f)) else Modifier)
            .clickable { onClick() }
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            "#${entry.rank}",
            color = c.muted,
            fontFamily = Bricolage,
            fontWeight = FontWeight.ExtraBold,
            fontSize = 15.sp,
            modifier = Modifier.width(34.dp)
        )
        LeaderboardAvatar(entry.displayName, entry.avatarUrl, 44.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    entry.displayName,
                    color = c.ink,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (entry.isMe) {
                    Box(Modifier.clip(CircleShape).background(Lime).padding(horizontal = 7.dp, vertical = 2.dp)) {
                        Text("You", color = c.onAccent, fontWeight = FontWeight.Bold, fontSize = 10.sp)
                    }
                } else if (entry.isOnline || entry.activeToday) {
                    OnlineDot(isOnline = entry.isOnline, activeToday = entry.activeToday, size = 8.dp)
                }
            }
            Text(
                "${entry.streak}d streak · ${entry.testBacks} test-backs · ${entry.appsCompleted} completed",
                color = c.muted,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.width(8.dp))
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                primaryMetric(entry, filter),
                color = c.ink,
                fontFamily = Bricolage,
                fontWeight = FontWeight.ExtraBold,
                fontSize = 15.sp
            )
            TierPill(entry.tier, darkBg = false)
        }
    }
}

@Composable
private fun LeaderboardAvatar(name: String, avatarUrl: String?, size: Dp) {
    if (!avatarUrl.isNullOrBlank()) {
        AsyncImage(
            model = avatarUrl,
            contentDescription = name,
            modifier = Modifier.size(size).clip(CircleShape),
            contentScale = ContentScale.Crop
        )
    } else {
        InitialsCircle(name.ifBlank { "?" }, size)
    }
}

@Composable
private fun TierPill(tier: String, darkBg: Boolean) {
    val c = Atc.colors
    val bg = when (tier) {
        "Legend" -> Lime
        "Champion" -> Color(0xFFDCD6FF)
        "Supporter" -> Color(0xFFFFE9A8)
        else -> if (darkBg) c.heroSegOff else c.surfaceAlt
    }
    val fg = when (tier) {
        "Legend", "Champion", "Supporter" -> c.onAccent
        else -> if (darkBg) c.heroInk else c.muted
    }
    Box(Modifier.clip(CircleShape).background(bg).padding(horizontal = 8.dp, vertical = 2.dp)) {
        Text(tier, color = fg, fontWeight = FontWeight.Bold, fontSize = 10.sp)
    }
}

private fun primaryMetric(entry: LeaderboardEntryDto, filter: String): String = when (filter) {
    "streaks" -> "${entry.streak}d"
    "test_backs" -> "${entry.testBacks} back"
    else -> "${entry.xp} XP"
}
