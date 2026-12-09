package com.apptesters.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.apptesters.data.RealtimeFeeds
import com.apptesters.data.dto.AppProgressResponseDto
import com.apptesters.data.dto.ProgressTesterDto
import com.apptesters.data.dto.TesterEmailDto
import com.apptesters.data.dto.TesterStatusDto
import com.apptesters.data.repository.ProgressRepository
import com.apptesters.domain.AppInstallVerifier
import com.apptesters.domain.InstallVerificationManager
import com.apptesters.domain.userMessage
import com.apptesters.ui.components.*
import com.apptesters.ui.theme.Atc
import com.apptesters.ui.theme.Bricolage
import com.apptesters.ui.theme.Lime
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private enum class TesterFilter(val label: String) {
    ALL("All"),
    INSTALLED("Installed"),
    NOT_INSTALLED("Not installed"),
    NEEDS_CHECKIN("Needs check-in")
}

/** Owner-only screen. Updates live through Supabase Realtime while it is open. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LiveProgressScreen(
    appId: String,
    onBack: () -> Unit = {},
    onOpenProfile: (String) -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val clipboard = LocalClipboardManager.current
    var data by remember { mutableStateOf<AppProgressResponseDto?>(null) }
    var statusMap by remember { mutableStateOf<Map<String, TesterStatusDto>>(emptyMap()) }
    var loading by remember { mutableStateOf(true) }
    var isRefreshing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var emails by remember { mutableStateOf<List<TesterEmailDto>?>(null) }
    var removeTarget by remember { mutableStateOf<ProgressTesterDto?>(null) }
    var filter by remember { mutableStateOf(TesterFilter.ALL) }

    suspend fun refresh(isPull: Boolean = false) {
        if (isPull) isRefreshing = true
        val r = ProgressRepository().getAppProgress(appId)
        InstallVerificationManager().fetchOwnerStatuses(appId).onSuccess { statusMap = it }
        r.onSuccess { data = it; error = null }
        r.onFailure {
            if (data == null) error = it.userMessage()
            else snackbar.showSnackbar(it.userMessage())
        }
        loading = false
        isRefreshing = false
    }

    LaunchedEffect(appId) {
        refresh()
        while (true) {
            delay(60_000) // safety net; realtime below does the live updates
            refresh()
        }
    }

    LaunchedEffect(appId) {
        runCatching { RealtimeFeeds.progressChanges(appId).collect { refresh() } }
    }

    emails?.let { list ->
        val groupUrl = data?.groupUrl
        AlertDialog(
            onDismissRequest = { emails = null },
            title = { Text("Tester emails (${list.size})") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        if (list.isEmpty()) "No tester emails saved yet."
                        else list.joinToString("\n") { "${it.displayName}: ${it.playEmail}" }
                    )
                    if (!groupUrl.isNullOrBlank()) {
                        TextButton(
                            onClick = {
                                if (!AppInstallVerifier.openExternalUrl(context, groupUrl)) {
                                    scope.launch { snackbar.showSnackbar("Could not open Google Group link.") }
                                }
                            }
                        ) {
                            Text("Open Google Group →")
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = list.isNotEmpty(),
                    onClick = {
                        clipboard.setText(AnnotatedString(list.joinToString(", ") { it.playEmail }))
                        emails = null
                        scope.launch { snackbar.showSnackbar("Emails copied. Paste them in your Google Group.") }
                    }
                ) { Text("Copy all") }
            },
            dismissButton = { TextButton(onClick = { emails = null }) { Text("Close") } }
        )
    }

    removeTarget?.let { t ->
        AlertDialog(
            onDismissRequest = { removeTarget = null },
            title = { Text("Remove ${t.displayName}?") },
            text = { Text("They will be taken off this test and notified.") },
            confirmButton = {
                TextButton(onClick = {
                    removeTarget = null
                    scope.launch {
                        val r = ProgressRepository().removeTester(appId, t.testerId)
                        if (r.isSuccess) { snackbar.showSnackbar("Removed ${t.displayName}."); refresh() }
                        else snackbar.showSnackbar(r.exceptionOrNull()?.userMessage() ?: "Failed.")
                    }
                }) { Text("Remove", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { removeTarget = null }) { Text("Cancel") } }
        )
    }

    val c = Atc.colors
    val d = data
    val heroBg = Color(0xFF121212)
    val heroInk = Color(0xFFF3F1EA)
    val heroMuted = Color(0xFFB9B6AA)
    val segOff = Color(0xFF3A3A36)
    val ink = if (c.isDark) Lime else Color(0xFF121212)

    Box(Modifier.fillMaxSize().background(c.bg)) {
        Column(Modifier.fillMaxSize()) {
            AtcTopBar(onBack = onBack) {
                Box(
                    Modifier
                        .heightIn(min = 48.dp)
                        .clip(CircleShape)
                        .clickable { scope.launch { refresh(isPull = true) } }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text("Refresh", color = c.ink, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                }
                Row(
                    Modifier.clip(CircleShape).background(Lime).border(1.5.dp, Color(0xFF121212), CircleShape).padding(horizontal = 12.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(Modifier.size(7.dp).clip(CircleShape).background(Color(0xFF121212)))
                    Spacer(Modifier.width(6.dp))
                    Text("Live", color = Color(0xFF121212), fontWeight = FontWeight.Bold, fontSize = 12.sp)
                }
                Spacer(Modifier.width(8.dp))
            }
            when {
                loading && d == null -> LoadingBox(Modifier.weight(1f))
                d == null -> ErrorBox(error ?: "Could not load.", onRetry = { loading = true; scope.launch { refresh() } }, modifier = Modifier.weight(1f))
                else -> PullToRefreshBox(
                    isRefreshing = isRefreshing,
                    onRefresh = { scope.launch { refresh(isPull = true) } },
                    modifier = Modifier.weight(1f).fillMaxWidth()
                ) {
                    Column(
                        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Column(Modifier.fillMaxWidth().widthIn(max = 640.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
                            Text("Live progress", color = c.ink, fontFamily = Bricolage, fontWeight = FontWeight.ExtraBold, fontSize = 32.sp, lineHeight = 34.sp)

                            // Hero
                            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(heroBg).padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    LetterAvatar(d.name, 40.dp, 12.dp, 18)
                                    Spacer(Modifier.width(12.dp))
                                    Column {
                                        Text(d.name, color = heroInk, fontWeight = FontWeight.Bold, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text("Closed testing · ${d.status.replaceFirstChar { it.uppercase() }}", color = heroMuted, fontSize = 13.sp)
                                    }
                                }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Box(Modifier.size(128.dp), contentAlignment = Alignment.Center) {
                                        val frac = (d.joinedCount / d.testersNeeded.coerceAtLeast(1).toFloat()).coerceIn(0f, 1f)
                                        Canvas(Modifier.fillMaxSize()) {
                                            val sw = 12.dp.toPx()
                                            val inset = sw / 2
                                            val s = Size(size.width - sw, size.height - sw)
                                            drawArc(segOff, 0f, 360f, false, Offset(inset, inset), s, style = Stroke(sw))
                                            drawArc(Lime, -90f, 360f * frac, false, Offset(inset, inset), s, style = Stroke(sw, cap = StrokeCap.Round))
                                        }
                                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                            Row(verticalAlignment = Alignment.Bottom) {
                                                Text("${d.joinedCount}", color = heroInk, fontFamily = Bricolage, fontWeight = FontWeight.ExtraBold, fontSize = 36.sp, lineHeight = 36.sp)
                                                Text("/${d.testersNeeded}", color = heroMuted, fontSize = 18.sp, modifier = Modifier.padding(bottom = 3.dp))
                                            }
                                            Text("testers", color = heroMuted, fontSize = 12.sp)
                                        }
                                    }
                                    Spacer(Modifier.width(20.dp))
                                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                        Column {
                                            Text("Testing period", color = heroMuted, fontSize = 13.sp)
                                            Text("Day ${d.qualifiedDays} / ${d.requiredDays}", color = Lime, fontFamily = Bricolage, fontWeight = FontWeight.ExtraBold, fontSize = 26.sp)
                                        }
                                        val need = (d.testersNeeded - d.joinedCount).coerceAtLeast(0)
                                        Text(
                                            if (need > 0) "Need $need more testers to reach ${d.testersNeeded} before you can apply for production."
                                            else "You have all ${d.testersNeeded} testers. Keep them checking in daily.",
                                            color = heroMuted, fontSize = 13.sp, lineHeight = 18.sp
                                        )
                                    }
                                }
                                SegmentBar(d.qualifiedDays, d.requiredDays.coerceAtLeast(1), Lime, segOff)
                            }

                            // Stats
                            fun resolveInstalled(t: ProgressTesterDto): Boolean {
                                val state = statusMap[t.testerId]?.installState ?: t.installState
                                return when (state) {
                                    "Installed" -> true
                                    "Not Installed" -> false
                                    else -> t.installedVerified
                                }
                            }
                            val installedTotal = d.testers.count { resolveInstalled(it) }
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                listOf(
                                    "${d.checkedInToday}" to "Checked today",
                                    "$installedTotal/${d.joinedCount}" to "Installed",
                                    "${(d.testersNeeded - d.joinedCount).coerceAtLeast(0)}" to "Spots open"
                                ).forEach { (value, label) ->
                                    Column(
                                        Modifier.weight(1f).clip(RoundedCornerShape(20.dp)).background(c.surface).padding(horizontal = 12.dp, vertical = 14.dp),
                                        verticalArrangement = Arrangement.spacedBy(2.dp)
                                    ) {
                                        Text(value, color = c.ink, fontFamily = Bricolage, fontWeight = FontWeight.ExtraBold, fontSize = 24.sp)
                                        Text(label, color = c.muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }

                            PillButton(
                                "Tester emails (for Google Group)",
                                onClick = {
                                    scope.launch {
                                        val r = ProgressRepository().getTesterEmails(appId)
                                        if (r.isSuccess) emails = r.getOrNull() ?: emptyList()
                                        else snackbar.showSnackbar(r.exceptionOrNull()?.userMessage() ?: "Failed.")
                                    }
                                },
                                modifier = Modifier.fillMaxWidth().testTag("tester_emails_button"),
                                height = 48.dp, outlined = true, content = c.ink,
                                leadingIcon = AtcIcons.Group
                            )

                            // Rejoin requests: testers who left and want to come back
                            if (d.rejoinRequests.isNotEmpty()) {
                                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                    SectionHeader("Rejoin requests", "${d.rejoinRequests.size} waiting")
                                    AtcCard {
                                        d.rejoinRequests.forEachIndexed { i, r ->
                                            if (i > 0) HorizontalDivider(color = c.divider)
                                            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                                Row(verticalAlignment = Alignment.CenterVertically) {
                                                    if (!r.avatarUrl.isNullOrBlank()) AppIcon(r.avatarUrl, r.displayName, 40.dp)
                                                    else Box(Modifier.size(40.dp).clip(CircleShape).background(tintFor(r.displayName)), contentAlignment = Alignment.Center) {
                                                        Text(r.displayName.trim().take(2).uppercase(), color = Color(0xFF121212), fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                                    }
                                                    Spacer(Modifier.width(12.dp))
                                                    Column(Modifier.weight(1f).clickable { onOpenProfile(r.testerId) }) {
                                                        Text(r.displayName, color = c.ink, fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1)
                                                        Text("Left earlier and wants to rejoin", color = c.muted, fontSize = 13.sp)
                                                    }
                                                }
                                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                    PillButton("Decline", {
                                                        scope.launch {
                                                            val res = ProgressRepository().decideRejoin(appId, r.testerId, false)
                                                            if (res.isSuccess) { snackbar.showSnackbar("Declined."); refresh() }
                                                            else snackbar.showSnackbar(res.exceptionOrNull()?.userMessage() ?: "Failed.")
                                                        }
                                                    }, Modifier.weight(1f), height = 48.dp, outlined = true, content = c.ink)
                                                    PillButton("Approve", {
                                                        scope.launch {
                                                            val res = ProgressRepository().decideRejoin(appId, r.testerId, true)
                                                            if (res.isSuccess) { snackbar.showSnackbar("${r.displayName} is back in."); refresh() }
                                                            else snackbar.showSnackbar(res.exceptionOrNull()?.userMessage() ?: "Failed.")
                                                        }
                                                    }, Modifier.weight(1f), height = 48.dp)
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            // Testers
                            fun isTesterInstalled(t: ProgressTesterDto): Boolean = resolveInstalled(t)

                            val visibleTesters = remember(d.testers, filter, statusMap) {
                                when (filter) {
                                    TesterFilter.ALL -> d.testers
                                    TesterFilter.INSTALLED -> d.testers.filter { isTesterInstalled(it) }
                                    TesterFilter.NOT_INSTALLED -> d.testers.filter { !isTesterInstalled(it) }
                                    TesterFilter.NEEDS_CHECKIN -> d.testers.filter { it.status == "joined" && !it.checkedInToday }
                                }
                            }
                            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                SectionHeader("Your testers", "${d.joinedCount} joined")
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    items(TesterFilter.entries) { f ->
                                        AtcChip(f.label, filter == f) { filter = f }
                                    }
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Legend(ink, null, "Checked in")
                                    Legend(c.surface, ink, "Missed")
                                    Legend(c.track, null, "Upcoming")
                                }
                                if (visibleTesters.isEmpty()) {
                                    AtcCard {
                                        Text(
                                            if (d.testers.isEmpty()) "Nobody has joined yet." else "No testers match '${filter.label}'.",
                                            color = c.muted, fontSize = 14.sp, modifier = Modifier.padding(16.dp)
                                        )
                                    }
                                } else AtcCard {
                                    visibleTesters.forEachIndexed { i, t ->
                                        if (i > 0) HorizontalDivider(color = c.divider)
                                        val ts = statusMap[t.testerId]
                                        val effectiveState = ts?.installState ?: t.installState
                                        val verifiedInstalled = isTesterInstalled(t)
                                        val wasPreviouslyInstalled = !verifiedInstalled && (t.installedAt != null || t.daysDone > 0)
                                        val versionName = ts?.installedVersionName ?: t.installedVersionName
                                        val installLabel = when {
                                            verifiedInstalled && !versionName.isNullOrBlank() -> "Installed · v$versionName ✓"
                                            verifiedInstalled -> "Installed ✓"
                                            wasPreviouslyInstalled && effectiveState == "Not Installed" -> "Uninstalled"
                                            effectiveState == "Not Installed" -> "Not Installed"
                                            else -> "Pending install"
                                        }
                                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                if (!t.avatarUrl.isNullOrBlank()) AppIcon(t.avatarUrl, t.displayName, 40.dp)
                                                else Box(Modifier.size(40.dp).clip(CircleShape).background(tintFor(t.displayName)), contentAlignment = Alignment.Center) {
                                                    Text(t.displayName.trim().take(2).uppercase(), color = Color(0xFF121212), fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                                }
                                                Spacer(Modifier.width(12.dp))
                                                Column(
                                                    Modifier.weight(1f).clickable { onOpenProfile(t.testerId) },
                                                    verticalArrangement = Arrangement.spacedBy(3.dp)
                                                ) {
                                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                        Text(
                                                            t.displayName, color = c.ink, fontWeight = FontWeight.Bold,
                                                            fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                                            modifier = Modifier.weight(1f, fill = false)
                                                        )
                                                        Box(
                                                            Modifier
                                                                .clip(CircleShape)
                                                                .background(
                                                                    if (verifiedInstalled) Lime.copy(alpha = 0.25f)
                                                                    else c.danger.copy(alpha = 0.12f)
                                                                )
                                                                .padding(horizontal = 8.dp, vertical = 2.dp)
                                                                .testTag("tester_install_badge_${t.testerId}")
                                                        ) {
                                                            Text(
                                                                text = installLabel,
                                                                color = if (verifiedInstalled) (if (c.isDark) Lime else Color(0xFF1B5E20)) else c.danger,
                                                                fontWeight = FontWeight.Bold,
                                                                fontSize = 11.sp,
                                                                maxLines = 1
                                                            )
                                                        }
                                                    }
                                                    Text(
                                                        when {
                                                            t.status != "joined" -> t.status.replaceFirstChar { it.uppercase() }
                                                            wasPreviouslyInstalled && effectiveState == "Not Installed" -> "Uninstalled app · needs reinstall to continue"
                                                            t.checkedInToday -> "Checked in today · ${t.streak} day streak"
                                                            !verifiedInstalled -> "Joined, waiting for Play Store install"
                                                            else -> "Missed today · streak at risk"
                                                        },
                                                        color = if (wasPreviouslyInstalled && effectiveState == "Not Installed" && t.status == "joined") c.danger else c.muted,
                                                        fontSize = 13.sp
                                                    )
                                                }
                                                if (t.status == "joined" && !t.checkedInToday) {
                                                    Spacer(Modifier.width(8.dp))
                                                    PillButton("Nudge", {
                                                        scope.launch {
                                                            val r = ProgressRepository().nudgeTester(appId, t.testerId)
                                                            snackbar.showSnackbar(if (r.isSuccess) "Nudged ${t.displayName}." else r.exceptionOrNull()?.userMessage() ?: "Failed to nudge.")
                                                        }
                                                    }, height = 48.dp, outlined = true, content = c.ink)
                                                }
                                            }
                                            Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                                                val total = d.requiredDays.coerceAtLeast(14)
                                                repeat(total) { k ->
                                                    val state = t.pattern.getOrNull(k)
                                                    val m = Modifier.weight(1f).height(10.dp).clip(RoundedCornerShape(3.dp))
                                                    when (state) {
                                                        true -> Box(m.background(ink))
                                                        false -> Box(m.background(c.surface).border(2.dp, ink, RoundedCornerShape(3.dp)))
                                                        null -> Box(m.background(c.track))
                                                    }
                                                }
                                            }
                                            if (t.status == "joined") {
                                                Box(
                                                    Modifier
                                                        .heightIn(min = 48.dp)
                                                        .clip(RoundedCornerShape(8.dp))
                                                        .clickable { removeTarget = t }
                                                        .padding(horizontal = 4.dp),
                                                    contentAlignment = Alignment.CenterStart
                                                ) {
                                                    Text("Remove tester", color = c.danger, fontWeight = FontWeight.Bold, fontSize = 13.sp)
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
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
    }
}

@Composable
private fun Legend(fill: Color, border: Color?, label: String) {
    val c = Atc.colors
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(width = 14.dp, height = 10.dp).clip(RoundedCornerShape(3.dp)).background(fill)
                .then(if (border != null) Modifier.border(2.dp, border, RoundedCornerShape(3.dp)) else Modifier)
        )
        Spacer(Modifier.width(6.dp))
        Text(label, color = c.muted, fontSize = 12.sp)
    }
}
