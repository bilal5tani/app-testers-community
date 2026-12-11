package com.apptesters.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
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
import com.apptesters.data.dto.SwapCandidateDto
import com.apptesters.data.dto.SwapHubResponseDto
import com.apptesters.data.dto.SwapMyAppDto
import com.apptesters.data.dto.SwapRequestItemDto
import com.apptesters.data.repository.SwapRepository
import com.apptesters.domain.userMessage
import com.apptesters.ui.components.*
import com.apptesters.ui.theme.Atc
import com.apptesters.ui.theme.Bricolage
import com.apptesters.ui.theme.Lime
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val SWAP_CANDIDATES_PAGE = 20

private enum class SwapTab(val label: String) {
    FIND("Find"),
    REQUESTS("Requests"),
    ACTIVE("Active")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SwapHubScreen(
    initialTargetAppId: String? = null,
    onBack: (() -> Unit)? = null,
    onOpenApp: (String) -> Unit = {},
    onOpenProfile: (String) -> Unit = {},
    onNavigateToAddApp: () -> Unit = {},
    onPendingSwapsChanged: (Int) -> Unit = {}
) {
    val c = Atc.colors
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }

    var data by remember { mutableStateOf<SwapHubResponseDto?>(null) }
    var loading by remember { mutableStateOf(true) }
    var isRefreshing by remember { mutableStateOf(false) }
    var loadingMore by remember { mutableStateOf(false) }
    var candidatesHasMore by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    var onlineOnly by remember { mutableStateOf(false) }
    var testingYoursOnly by remember { mutableStateOf(false) }
    var tab by remember { mutableStateOf(SwapTab.FIND) }
    var selectedMyAppId by remember { mutableStateOf<String?>(null) }
    var requestDialogTarget by remember { mutableStateOf<SwapCandidateDto?>(null) }
    var initialHandled by remember { mutableStateOf(false) }

    suspend fun load(isPull: Boolean = false) {
        if (isPull) isRefreshing = true else if (data == null) loading = true
        val res = SwapRepository().getSwapHub(
            query = query.trim().ifEmpty { null },
            limit = SWAP_CANDIDATES_PAGE,
            offset = 0
        )
        res.onSuccess { hub ->
            data = hub
            onPendingSwapsChanged(hub.incoming.size)
            candidatesHasMore = hub.candidatesHasMore ?: (hub.candidates.size >= SWAP_CANDIDATES_PAGE)
            error = null
            if (selectedMyAppId == null || hub.myApps.none { it.id == selectedMyAppId }) {
                selectedMyAppId = hub.myApps.firstOrNull()?.id
            }
            if (!initialHandled && initialTargetAppId != null) {
                initialHandled = true
                val match = hub.candidates.firstOrNull { it.appId == initialTargetAppId }
                if (match != null && hub.myApps.isNotEmpty()) {
                    requestDialogTarget = match
                }
            }
        }
        res.onFailure {
            if (data == null) error = it.userMessage()
            else snackbar.showSnackbar(it.userMessage())
        }
        loading = false
        isRefreshing = false
    }

    suspend fun loadMoreCandidates() {
        val current = data ?: return
        if (loadingMore || !candidatesHasMore) return
        loadingMore = true
        val res = SwapRepository().getSwapHub(
            query = query.trim().ifEmpty { null },
            limit = SWAP_CANDIDATES_PAGE,
            offset = current.candidates.size
        )
        res.onSuccess { page ->
            val merged = (current.candidates + page.candidates).distinctBy { it.appId }
            data = page.copy(candidates = merged)
            candidatesHasMore = page.candidatesHasMore ?: (page.candidates.size >= SWAP_CANDIDATES_PAGE)
        }
        res.onFailure {
            snackbar.showSnackbar(it.userMessage())
        }
        loadingMore = false
    }

    LaunchedEffect(query) {
        if (query.isNotEmpty()) delay(300)
        load()
    }

    LaunchedEffect(Unit) {
        runCatching {
            RealtimeFeeds.swapChanges().collect {
                delay(800)
                load(isPull = false)
            }
        }
    }

    requestDialogTarget?.let { target ->
        val myApp = data?.myApps?.firstOrNull { it.id == selectedMyAppId } ?: data?.myApps?.firstOrNull()
        if (myApp != null) {
            SwapRequestConfirmDialog(
                myApp = myApp,
                target = target,
                busy = busy,
                onDismiss = { requestDialogTarget = null },
                onConfirm = { note ->
                    requestDialogTarget = null
                    scope.launch {
                        busy = true
                        val r = SwapRepository().requestSwap(
                            requesterAppId = myApp.id,
                            targetAppId = target.appId,
                            note = note.trim().ifEmpty { null }
                        )
                        busy = false
                        if (r.isSuccess) {
                            snackbar.showSnackbar("Swap request sent to ${target.ownerName}!")
                            load()
                        } else {
                            snackbar.showSnackbar(r.exceptionOrNull()?.userMessage() ?: "Could not send request.")
                        }
                    }
                }
            )
        } else {
            requestDialogTarget = null
        }
    }

    val isSubScreen = onBack != null
    Box(
        Modifier
            .fillMaxSize()
            .background(c.bg)
            .then(if (isSubScreen) Modifier.navigationBarsPadding() else Modifier)
    ) {
        Column(
            Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            if (isSubScreen) {
                AtcTopBar(onBack = onBack, title = "Swap Test") {
                    data?.let { hub -> KarmaChip(hub.myKarma) }
                }
            } else {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .widthIn(max = 640.dp)
                        .statusBarsPadding()
                        .padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "Swap Test",
                            color = c.ink,
                            fontFamily = Bricolage,
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 30.sp,
                            lineHeight = 32.sp
                        )
                        Text("1-to-1 mutual app testing", color = c.muted, fontSize = 13.sp)
                    }
                    data?.let { hub ->
                        Spacer(Modifier.width(8.dp))
                        KarmaChip(hub.myKarma)
                    }
                }
            }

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
                    d != null -> {
                        val requestsCount = d.incoming.size + d.outgoing.size
                        val activeDoneCount = d.active.size + d.completed.size

                        LazyColumn(
                            modifier = Modifier.fillMaxSize().testTag("swap_hub_list"),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 28.dp),
                            verticalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            item(key = "hero") {
                                Box(Modifier.fillMaxWidth().widthIn(max = 640.dp)) {
                                    SwapHeroCard(
                                        onlineCount = d.candidates.count { it.isOnline },
                                        activeCount = d.active.size,
                                        pendingCount = d.incoming.size,
                                        completedCount = d.completedSwapsCount
                                    )
                                }
                            }

                            item(key = "tabs") {
                                Box(Modifier.fillMaxWidth().widthIn(max = 640.dp)) {
                                    Row(
                                        Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        SwapTabChip(
                                            label = SwapTab.FIND.label,
                                            count = d.candidates.size,
                                            selected = tab == SwapTab.FIND,
                                            modifier = Modifier.weight(1f).testTag("swap_tab_find")
                                        ) { tab = SwapTab.FIND }
                                        SwapTabChip(
                                            label = SwapTab.REQUESTS.label,
                                            count = requestsCount,
                                            highlightBadge = d.incoming.isNotEmpty(),
                                            selected = tab == SwapTab.REQUESTS,
                                            modifier = Modifier.weight(1f).testTag("swap_tab_requests")
                                        ) { tab = SwapTab.REQUESTS }
                                        SwapTabChip(
                                            label = SwapTab.ACTIVE.label,
                                            count = activeDoneCount,
                                            selected = tab == SwapTab.ACTIVE,
                                            modifier = Modifier.weight(1f).testTag("swap_tab_active")
                                        ) { tab = SwapTab.ACTIVE }
                                    }
                                }
                            }

                            when (tab) {
                                SwapTab.FIND -> {
                                    if (d.incoming.isNotEmpty()) {
                                        item(key = "incoming_banner") {
                                            Box(Modifier.fillMaxWidth().widthIn(max = 640.dp)) {
                                                AtcCard(onClick = { tab = SwapTab.REQUESTS }) {
                                                    Row(
                                                        Modifier
                                                            .fillMaxWidth()
                                                            .background(Lime.copy(alpha = if (c.isDark) 0.16f else 0.35f))
                                                            .padding(horizontal = 14.dp, vertical = 12.dp),
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                                    ) {
                                                        AtcIcon(AtcIcons.Swap, c.ink, 20.dp)
                                                        Text(
                                                            "${d.incoming.size} incoming swap request${if (d.incoming.size > 1) "s" else ""} waiting",
                                                            color = c.ink,
                                                            fontWeight = FontWeight.Bold,
                                                            fontSize = 14.sp,
                                                            modifier = Modifier.weight(1f)
                                                        )
                                                        Text(
                                                            "Review",
                                                            color = c.ink,
                                                            fontWeight = FontWeight.ExtraBold,
                                                            fontSize = 13.sp
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                    item(key = "my_app_selector") {
                                        Box(Modifier.fillMaxWidth().widthIn(max = 640.dp)) {
                                            if (d.myApps.isEmpty()) {
                                                AtcCard {
                                                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                                        Text(
                                                            "List an app to start swapping",
                                                            color = c.ink, fontWeight = FontWeight.Bold, fontSize = 16.sp
                                                        )
                                                        Text(
                                                            "Once you have an active app in the queue, you can request 1-to-1 swaps with online developers and earn +3 Karma when both finish.",
                                                            color = c.muted, fontSize = 13.sp, lineHeight = 18.sp
                                                        )
                                                        PillButton(
                                                            "Add your app",
                                                            onNavigateToAddApp,
                                                            Modifier.fillMaxWidth().testTag("swap_add_app_button"),
                                                            height = 48.dp,
                                                            container = if (c.isDark) c.accent else c.ink,
                                                            content = if (c.isDark) c.onAccent else c.accent,
                                                            leadingIcon = AtcIcons.Plus
                                                        )
                                                    }
                                                }
                                            } else {
                                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                                    Text(
                                                        "YOUR APP TO SWAP",
                                                        color = c.muted,
                                                        fontWeight = FontWeight.Bold,
                                                        fontSize = 12.sp,
                                                        letterSpacing = 0.8.sp
                                                    )
                                                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                        items(d.myApps, key = { it.id }) { myApp ->
                                                            AtcChip(
                                                                label = "${myApp.name} (${myApp.spotsLeft} left)",
                                                                selected = selectedMyAppId == myApp.id
                                                            ) { selectedMyAppId = myApp.id }
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }

                                    item(key = "search_bar") {
                                        Box(Modifier.fillMaxWidth().widthIn(max = 640.dp)) {
                                            SearchField(
                                                value = query,
                                                onChange = { query = it },
                                                placeholder = "Search developers or apps to swap"
                                            )
                                        }
                                    }

                                    item(key = "filter_toggles") {
                                        val onlineNow = d.candidates.count { it.isOnline }
                                        val testingMineCount = d.candidates.count { it.ownerTestingMine }
                                        Box(Modifier.fillMaxWidth().widthIn(max = 640.dp)) {
                                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                item(key = "online_filter") {
                                                    OnlineFilterPill(
                                                        label = "Online now ($onlineNow)",
                                                        selected = onlineOnly,
                                                        showOnlineDot = true,
                                                        modifier = Modifier.testTag("swap_filter_online_only"),
                                                        onClick = { onlineOnly = !onlineOnly }
                                                    )
                                                }
                                                item(key = "instant_filter") {
                                                    OnlineFilterPill(
                                                        label = "Instant swap ($testingMineCount)",
                                                        selected = testingYoursOnly,
                                                        showOnlineDot = false,
                                                        leadingIcon = AtcIcons.Swap,
                                                        modifier = Modifier.testTag("swap_filter_instant_only"),
                                                        onClick = { testingYoursOnly = !testingYoursOnly }
                                                    )
                                                }
                                            }
                                        }
                                    }

                                    val filteredCandidates = d.candidates.filter { candidate ->
                                        (!onlineOnly || candidate.isOnline) && (!testingYoursOnly || candidate.ownerTestingMine)
                                    }

                                    item(key = "find_header") {
                                        val onlineNow = d.candidates.count { it.isOnline }
                                        Box(Modifier.fillMaxWidth().widthIn(max = 640.dp)) {
                                            SectionHeader(
                                                title = "Developers to swap with",
                                                trailing = when {
                                                    onlineOnly || testingYoursOnly -> "${filteredCandidates.size} matching"
                                                    onlineNow > 0 -> "$onlineNow online first"
                                                    else -> "${d.candidates.size} open"
                                                }
                                            )
                                        }
                                    }

                                    if (filteredCandidates.isEmpty()) {
                                        item(key = "empty_candidates") {
                                            AtcCard(Modifier.widthIn(max = 640.dp)) {
                                                Column(
                                                    Modifier.padding(18.dp),
                                                    verticalArrangement = Arrangement.spacedBy(12.dp)
                                                ) {
                                                    Text(
                                                        text = when {
                                                            onlineOnly && testingYoursOnly -> "No online developers who are also testing your app right now."
                                                            onlineOnly -> "No developers are online right now. Turn off Online now to see recently active developers."
                                                            testingYoursOnly -> "None of the open candidates are currently testing your app yet."
                                                            else -> "No eligible apps available for swap right now. Check back soon or clear your search."
                                                        },
                                                        color = c.muted,
                                                        fontSize = 14.sp,
                                                        lineHeight = 20.sp
                                                    )
                                                    if (onlineOnly || testingYoursOnly || query.isNotEmpty()) {
                                                        PillButton(
                                                            text = "Show all developers",
                                                            onClick = {
                                                                onlineOnly = false
                                                                testingYoursOnly = false
                                                                query = ""
                                                            },
                                                            height = 48.dp,
                                                            outlined = true,
                                                            content = c.ink,
                                                            modifier = Modifier.fillMaxWidth().testTag("swap_reset_filters_button")
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    } else {
                                        items(filteredCandidates, key = { it.appId }) { candidate ->
                                            Box(Modifier.fillMaxWidth().widthIn(max = 640.dp)) {
                                                SwapCandidateCard(
                                                    candidate = candidate,
                                                    canRequest = d.myApps.isNotEmpty() && !busy,
                                                    onOpenApp = { onOpenApp(candidate.appId) },
                                                    onOpenProfile = { onOpenProfile(candidate.ownerId) },
                                                    onRequestSwap = { requestDialogTarget = candidate }
                                                )
                                            }
                                        }
                                        if (candidatesHasMore) {
                                            item(key = "swap_load_more") {
                                                PillButton(
                                                    text = if (loadingMore) "Loading..." else "Load more",
                                                    onClick = { scope.launch { loadMoreCandidates() } },
                                                    enabled = !loadingMore,
                                                    outlined = true,
                                                    content = c.ink,
                                                    height = 48.dp,
                                                    modifier = Modifier.fillMaxWidth().widthIn(max = 640.dp).testTag("swap_load_more_button")
                                                )
                                            }
                                        }
                                    }
                                }

                                SwapTab.REQUESTS -> {
                                    if (d.incoming.isEmpty() && d.outgoing.isEmpty()) {
                                        item(key = "empty_requests") {
                                            AtcCard(Modifier.widthIn(max = 640.dp)) {
                                                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                                    Text("No pending swap requests", color = c.ink, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                                                    Text(
                                                        "Send a swap request from Find Swap to pair with online developers for mutual 14-day testing.",
                                                        color = c.muted, fontSize = 13.sp, lineHeight = 18.sp
                                                    )
                                                }
                                            }
                                        }
                                    }

                                    if (d.incoming.isNotEmpty()) {
                                        item(key = "incoming_header") {
                                            Box(Modifier.fillMaxWidth().widthIn(max = 640.dp)) {
                                                SectionHeader("Incoming requests", "${d.incoming.size}")
                                            }
                                        }
                                        items(d.incoming, key = { "in_${it.id}" }) { item ->
                                            Box(Modifier.fillMaxWidth().widthIn(max = 640.dp)) {
                                                IncomingSwapCard(
                                                    item = item,
                                                    busy = busy,
                                                    onOpenProfile = { onOpenProfile(item.partnerId) },
                                                    onOpenPartnerApp = { onOpenApp(item.partnerAppId) },
                                                    onAccept = {
                                                        scope.launch {
                                                            busy = true
                                                            val r = SwapRepository().respondSwap(item.id, "accept")
                                                            busy = false
                                                            if (r.isSuccess) {
                                                                snackbar.showSnackbar("Swap started! Both apps joined automatically.")
                                                                tab = SwapTab.ACTIVE
                                                                load()
                                                            } else {
                                                                snackbar.showSnackbar(r.exceptionOrNull()?.userMessage() ?: "Could not accept swap.")
                                                            }
                                                        }
                                                    },
                                                    onDecline = {
                                                        scope.launch {
                                                            busy = true
                                                            val r = SwapRepository().respondSwap(item.id, "decline")
                                                            busy = false
                                                            if (r.isSuccess) {
                                                                snackbar.showSnackbar("Request declined.")
                                                                load()
                                                            } else {
                                                                snackbar.showSnackbar(r.exceptionOrNull()?.userMessage() ?: "Could not decline.")
                                                            }
                                                        }
                                                    }
                                                )
                                            }
                                        }
                                    }

                                    if (d.outgoing.isNotEmpty()) {
                                        item(key = "outgoing_header") {
                                            Box(Modifier.fillMaxWidth().widthIn(max = 640.dp)) {
                                                SectionHeader("Sent requests", "${d.outgoing.size}")
                                            }
                                        }
                                        items(d.outgoing, key = { "out_${it.id}" }) { item ->
                                            Box(Modifier.fillMaxWidth().widthIn(max = 640.dp)) {
                                                OutgoingSwapCard(
                                                    item = item,
                                                    busy = busy,
                                                    onOpenProfile = { onOpenProfile(item.partnerId) },
                                                    onCancel = {
                                                        scope.launch {
                                                            busy = true
                                                            val r = SwapRepository().respondSwap(item.id, "cancel")
                                                            busy = false
                                                            if (r.isSuccess) {
                                                                snackbar.showSnackbar("Swap request cancelled.")
                                                                load()
                                                            } else {
                                                                snackbar.showSnackbar(r.exceptionOrNull()?.userMessage() ?: "Could not cancel.")
                                                            }
                                                        }
                                                    }
                                                )
                                            }
                                        }
                                    }
                                }

                                SwapTab.ACTIVE -> {
                                    if (d.active.isEmpty() && d.completed.isEmpty()) {
                                        item(key = "empty_active") {
                                            AtcCard(Modifier.widthIn(max = 640.dp)) {
                                                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                                    Text("No active swaps yet", color = c.ink, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                                                    Text(
                                                        "Accept or send a swap request. When both developers complete their 14-day test, both earn +3 Karma automatically.",
                                                        color = c.muted, fontSize = 13.sp, lineHeight = 18.sp
                                                    )
                                                }
                                            }
                                        }
                                    }

                                    if (d.active.isNotEmpty()) {
                                        item(key = "active_header") {
                                            Box(Modifier.fillMaxWidth().widthIn(max = 640.dp)) {
                                                SectionHeader("Active 1-to-1 swaps", "${d.active.size}")
                                            }
                                        }
                                        items(d.active, key = { "act_${it.id}" }) { item ->
                                            Box(Modifier.fillMaxWidth().widthIn(max = 640.dp)) {
                                                ActiveSwapCard(
                                                    item = item,
                                                    onOpenPartnerApp = { onOpenApp(item.partnerAppId) },
                                                    onOpenProfile = { onOpenProfile(item.partnerId) }
                                                )
                                            }
                                        }
                                    }

                                    if (d.completed.isNotEmpty()) {
                                        item(key = "completed_header") {
                                            Box(Modifier.fillMaxWidth().widthIn(max = 640.dp)) {
                                                SectionHeader("Completed swaps", "${d.completed.size}")
                                            }
                                        }
                                        items(d.completed, key = { "done_${it.id}" }) { item ->
                                            Box(Modifier.fillMaxWidth().widthIn(max = 640.dp)) {
                                                CompletedSwapCard(
                                                    item = item,
                                                    onOpenProfile = { onOpenProfile(item.partnerId) }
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
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
    }
}

@Composable
private fun KarmaChip(karma: Int) {
    Row(
        Modifier
            .clip(CircleShape)
            .background(Lime)
            .border(1.5.dp, Color(0xFF121212), CircleShape)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        AtcIcon(AtcIcons.Trophy, Color(0xFF121212), 14.dp)
        Text(
            "Karma $karma",
            color = Color(0xFF121212),
            fontWeight = FontWeight.Bold,
            fontSize = 12.sp,
            maxLines = 1,
            softWrap = false
        )
    }
}

@Composable
private fun SwapHeroCard(
    onlineCount: Int,
    activeCount: Int,
    pendingCount: Int,
    completedCount: Int
) {
    val c = Atc.colors
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(26.dp))
            .background(c.heroBg)
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "1-to-1 Swap Test",
                color = c.heroInk,
                fontFamily = Bricolage,
                fontWeight = FontWeight.ExtraBold,
                fontSize = 21.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(10.dp))
            Row(
                Modifier
                    .clip(CircleShape)
                    .background(if (c.isDark) c.heroInk else Lime)
                    .padding(horizontal = 11.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                AtcIcon(AtcIcons.Trophy, if (c.isDark) c.heroBg else Color(0xFF121212), 13.dp)
                Text(
                    "+3 Karma",
                    color = if (c.isDark) c.heroBg else Color(0xFF121212),
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 12.sp,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
        Text(
            "Pair with active developers to test each other's apps for 14 days and earn +3 Karma per completed swap.",
            color = c.heroMuted,
            fontSize = 13.sp,
            lineHeight = 18.sp
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SwapStatTile("$onlineCount", "Online", Modifier.weight(1f))
            SwapStatTile("$pendingCount", "Incoming", Modifier.weight(1f))
            SwapStatTile("$activeCount", "Active", Modifier.weight(1f))
            SwapStatTile("$completedCount", "Done", Modifier.weight(1f))
        }
    }
}

@Composable
private fun SwapStatTile(value: String, label: String, modifier: Modifier = Modifier) {
    val c = Atc.colors
    Column(
        modifier
            .clip(RoundedCornerShape(14.dp))
            .background(c.heroSegOff)
            .padding(horizontal = 6.dp, vertical = 9.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(value, color = c.heroAccent, fontFamily = Bricolage, fontWeight = FontWeight.ExtraBold, fontSize = 18.sp, maxLines = 1)
        Text(label, color = c.heroMuted, fontSize = 11.sp, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun SwapTabChip(
    label: String,
    count: Int,
    selected: Boolean,
    highlightBadge: Boolean = false,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val c = Atc.colors
    val bg = if (selected) (if (c.isDark) c.accent else c.ink) else c.surface
    val fg = if (selected) (if (c.isDark) c.onAccent else c.accent) else c.ink
    Row(
        modifier
            .heightIn(min = 48.dp)
            .clip(CircleShape)
            .background(bg)
            .border(1.5.dp, if (selected) bg else c.line, CircleShape)
            .clickable { onClick() }
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        Text(label, color = fg, fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 1)
        if (count > 0) {
            Spacer(Modifier.width(5.dp))
            Box(
                Modifier
                    .clip(CircleShape)
                    .background(
                        when {
                            highlightBadge && !selected -> Lime
                            selected -> fg.copy(alpha = 0.18f)
                            else -> c.surfaceAlt
                        }
                    )
                    .padding(horizontal = 6.dp, vertical = 1.dp)
            ) {
                Text(
                    "$count",
                    color = if (highlightBadge && !selected) Color(0xFF121212) else fg,
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 11.sp
                )
            }
        }
    }
}

@Composable
private fun SwapCandidateCard(
    candidate: SwapCandidateDto,
    canRequest: Boolean,
    onOpenApp: () -> Unit,
    onOpenProfile: () -> Unit,
    onRequestSwap: () -> Unit
) {
    val c = Atc.colors
    AtcCard(modifier = Modifier.testTag("swap_candidate_card")) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AppIcon(candidate.iconUrl, candidate.appName, 50.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            candidate.appName,
                            color = c.ink,
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        TagPill(candidate.category.replaceFirstChar { it.uppercase() })
                    }
                    Text(
                        "@${candidate.ownerName} · Karma ${candidate.ownerKarma}",
                        color = c.muted,
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.clickable { onOpenProfile() }
                    )
                    OnlineStatusBadge(
                        isOnline = candidate.isOnline,
                        lastSeenAt = candidate.lastSeenAt,
                        activeToday = candidate.activeToday
                    )
                }
            }

            if (candidate.ownerTestingMine) {
                Box(
                    Modifier
                        .clip(CircleShape)
                        .background(Lime.copy(alpha = 0.25f))
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Text(
                        "Testing your app ✓ · Fast mutual swap",
                        color = if (c.isDark) Lime else Color(0xFF121212),
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp
                    )
                }
            }

            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(
                    onClick = onOpenApp,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    shape = CircleShape,
                    border = BorderStroke(1.5.dp, c.line)
                ) {
                    Text("View (${candidate.spotsLeft} left)", color = c.ink, fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 1)
                }
                PillButton(
                    text = "Request Swap",
                    onClick = onRequestSwap,
                    enabled = canRequest,
                    height = 48.dp,
                    leadingIcon = AtcIcons.Swap,
                    modifier = Modifier.weight(1.25f).testTag("request_swap_button")
                )
            }
        }
    }
}

@Composable
private fun IncomingSwapCard(
    item: SwapRequestItemDto,
    busy: Boolean,
    onOpenProfile: () -> Unit,
    onOpenPartnerApp: () -> Unit,
    onAccept: () -> Unit,
    onDecline: () -> Unit
) {
    val c = Atc.colors
    AtcCard(modifier = Modifier.testTag("incoming_swap_card")) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(
                Modifier.fillMaxWidth().clickable { onOpenProfile() },
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Text(item.partnerName, color = c.ink, fontWeight = FontWeight.Bold, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("Karma ${item.partnerKarma} · Wants to swap test", color = c.muted, fontSize = 12.sp)
                OnlineStatusBadge(isOnline = item.partnerIsOnline, lastSeenAt = item.partnerLastSeenAt)
            }

            SwapPairBanner(item = item, onClickPartnerApp = onOpenPartnerApp)

            if (!item.note.isNullOrBlank()) {
                Text("\"${item.note}\"", color = c.ink, fontSize = 13.sp, lineHeight = 18.sp)
            }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(
                    onClick = onDecline,
                    enabled = !busy,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("decline_swap_button"),
                    shape = CircleShape,
                    border = BorderStroke(1.5.dp, c.line)
                ) {
                    Text("Decline", color = c.danger, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                }
                PillButton(
                    text = "Accept & Join",
                    onClick = onAccept,
                    enabled = !busy,
                    height = 48.dp,
                    leadingIcon = AtcIcons.Check,
                    modifier = Modifier.weight(1.3f).testTag("accept_swap_button")
                )
            }
        }
    }
}

@Composable
private fun OutgoingSwapCard(
    item: SwapRequestItemDto,
    busy: Boolean,
    onOpenProfile: () -> Unit,
    onCancel: () -> Unit
) {
    val c = Atc.colors
    AtcCard(modifier = Modifier.testTag("outgoing_swap_card")) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(
                Modifier.fillMaxWidth().clickable { onOpenProfile() },
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Text(item.partnerName, color = c.ink, fontWeight = FontWeight.Bold, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("Waiting for response · +${item.karmaReward} Karma", color = c.muted, fontSize = 12.sp)
                OnlineStatusBadge(isOnline = item.partnerIsOnline, lastSeenAt = item.partnerLastSeenAt)
            }

            SwapPairBanner(item = item)

            if (!item.note.isNullOrBlank()) {
                Text("Note: ${item.note}", color = c.muted, fontSize = 13.sp)
            }

            OutlinedButton(
                onClick = onCancel,
                enabled = !busy,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("cancel_swap_button"),
                shape = CircleShape,
                border = BorderStroke(1.5.dp, c.line)
            ) {
                Text("Cancel request", color = c.ink, fontWeight = FontWeight.Bold, fontSize = 14.sp)
            }
        }
    }
}

@Composable
private fun ActiveSwapCard(
    item: SwapRequestItemDto,
    onOpenPartnerApp: () -> Unit,
    onOpenProfile: () -> Unit
) {
    val c = Atc.colors
    val req = item.requiredDays.coerceAtLeast(1)
    AtcCard(modifier = Modifier.testTag("active_swap_card")) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(
                Modifier.fillMaxWidth().clickable { onOpenProfile() },
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Text("Swap with ${item.partnerName}", color = c.ink, fontWeight = FontWeight.Bold, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("+${item.karmaReward} Karma when both complete", color = if (c.isDark) Lime else Color(0xFF15803D), fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                OnlineStatusBadge(isOnline = item.partnerIsOnline, lastSeenAt = item.partnerLastSeenAt)
            }

            SwapPairBanner(item = item, onClickPartnerApp = onOpenPartnerApp)

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SwapProgressRow(
                    title = "You → ${item.partnerAppName}",
                    daysDone = item.myDaysDone,
                    requiredDays = req,
                    installed = item.myInstalled,
                    checkedToday = item.myCheckedToday
                )
                SwapProgressRow(
                    title = "${item.partnerName} → ${item.myAppName}",
                    daysDone = item.partnerDaysDone,
                    requiredDays = req,
                    installed = item.partnerInstalled,
                    checkedToday = item.partnerCheckedToday
                )
            }

            PillButton(
                text = "Open ${item.partnerAppName}",
                onClick = onOpenPartnerApp,
                height = 48.dp,
                container = if (c.isDark) c.accent else c.ink,
                content = if (c.isDark) c.onAccent else c.accent,
                trailingIcon = AtcIcons.Arrow,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
private fun SwapProgressRow(
    title: String,
    daysDone: Int,
    requiredDays: Int,
    installed: Boolean,
    checkedToday: Boolean
) {
    val c = Atc.colors
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(title, color = c.ink, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(8.dp))
            Text(
                "$daysDone/${requiredDays}d · ${if (checkedToday) "Today ✓" else if (installed) "Installed" else "Install needed"}",
                color = if (daysDone >= requiredDays) (if (c.isDark) Lime else Color(0xFF15803D)) else c.muted,
                fontWeight = FontWeight.Bold,
                fontSize = 12.sp
            )
        }
        ThinBar(daysDone / requiredDays.toFloat())
    }
}

@Composable
private fun CompletedSwapCard(
    item: SwapRequestItemDto,
    onOpenProfile: () -> Unit
) {
    val c = Atc.colors
    AtcCard(modifier = Modifier.testTag("completed_swap_card")) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                Modifier.fillMaxWidth().clickable { onOpenProfile() },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(Modifier.weight(1f)) {
                    Text(item.partnerName, color = c.ink, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    Text("${item.myAppName} ↔ ${item.partnerAppName}", color = c.muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Box(
                    Modifier
                        .clip(CircleShape)
                        .background(if (c.isDark) Color(0xFF22C55E).copy(alpha = 0.2f) else Color(0xFFDCFCE7))
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Text(
                        "+${item.karmaReward} Karma ✓",
                        color = if (c.isDark) Color(0xFF4ADE80) else Color(0xFF15803D),
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp
                    )
                }
            }
        }
    }
}

@Composable
private fun SwapPairBanner(
    item: SwapRequestItemDto,
    onClickPartnerApp: (() -> Unit)? = null
) {
    val c = Atc.colors
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(c.bg)
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AppIcon(item.myAppIcon, item.myAppName, 34.dp)
            Column(Modifier.weight(1f)) {
                Text("Yours", color = c.muted, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                Text(item.myAppName, color = c.ink, fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        AtcIcon(AtcIcons.Swap, c.muted, 18.dp)
        Row(
            Modifier
                .weight(1f)
                .then(if (onClickPartnerApp != null) Modifier.clickable { onClickPartnerApp() } else Modifier),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            AppIcon(item.partnerAppIcon, item.partnerAppName, 34.dp)
            Column(Modifier.weight(1f)) {
                Text("Theirs", color = c.muted, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                Text(item.partnerAppName, color = c.ink, fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun SwapRequestConfirmDialog(
    myApp: SwapMyAppDto,
    target: SwapCandidateDto,
    busy: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var note by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Request Swap Test") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "Swap ${myApp.name} ↔ ${target.appName} with @${target.ownerName}. When accepted, both of you auto-join each other's 14-day test and earn +3 Karma on completion."
                )
                OnlineStatusBadge(
                    isOnline = target.isOnline,
                    lastSeenAt = target.lastSeenAt,
                    activeToday = target.activeToday
                )
                AtcTextField(
                    label = "Optional message",
                    value = note,
                    onChange = { if (it.length <= 200) note = it },
                    placeholder = "Hi! Let's test each other's app daily."
                )
            }
        },
        confirmButton = {
            TextButton(enabled = !busy, onClick = { onConfirm(note) }) {
                Text("Send Swap Request")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}
