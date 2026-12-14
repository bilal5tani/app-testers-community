package com.apptesters.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import coil.compose.AsyncImage
import com.apptesters.data.AppConfig
import com.apptesters.data.AuthRepository
import com.apptesters.data.dto.AppDetailResponseDto
import com.apptesters.data.dto.AppInfoDto
import com.apptesters.data.repository.AppsRepository
import com.apptesters.data.repository.HomeRepository
import com.apptesters.data.repository.ProfileRepository
import com.apptesters.data.repository.SettingsRepository
import com.apptesters.domain.AppInstallVerifier
import com.apptesters.domain.InstallVerificationManager
import com.apptesters.domain.userMessage
import com.apptesters.ui.components.*
import com.apptesters.ui.theme.Atc
import com.apptesters.ui.theme.Bricolage
import com.apptesters.ui.theme.Lime
import kotlinx.coroutines.launch

private val EDIT_CATEGORIES = listOf("tools", "games", "education", "lifestyle", "other")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppDetailScreen(
    appId: String,
    onBack: () -> Unit = {},
    onNavigateToLiveProgress: (String) -> Unit = {},
    onNavigateToSwap: (String) -> Unit = {}
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var detail by remember { mutableStateOf<AppDetailResponseDto?>(null) }
    var loading by remember { mutableStateOf(true) }
    var isRefreshing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var confirmLeave by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var editOpen by remember { mutableStateOf(false) }
    var installRequiredPrompt by remember { mutableStateOf(false) }
    var playEmailPromptOpen by remember { mutableStateOf(false) }
    var myPlayEmail by remember { mutableStateOf<String?>(null) }
    var menuOpen by remember { mutableStateOf(false) }
    var dialog by remember { mutableStateOf<String?>(null) } // report_app | report_dev | block_dev | feedback
    var resumeTick by remember { mutableIntStateOf(0) }

    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) resumeTick++
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }

    suspend fun refresh(isPull: Boolean = false) {
        if (isPull) isRefreshing = true
        val r = AppsRepository().getAppDetail(appId)
        r.onSuccess { detail = it; error = null }
        r.onFailure {
            if (detail == null) error = it.userMessage()
            else snackbar.showSnackbar(it.userMessage())
        }
        loading = false
        isRefreshing = false
    }

    fun act(ok: String, block: suspend () -> Result<*>) {
        scope.launch {
            busy = true
            val r = block()
            busy = false
            if (r.isSuccess) {
                snackbar.showSnackbar(ok)
                refresh()
            } else {
                snackbar.showSnackbar(r.exceptionOrNull()?.userMessage() ?: "Something went wrong.")
            }
        }
    }

    fun open(url: String) {
        if (!AppInstallVerifier.openExternalUrl(context, url)) {
            scope.launch { snackbar.showSnackbar("Could not open link on this device.") }
        }
    }

    LaunchedEffect(appId) {
        refresh()
        myPlayEmail = ProfileRepository().getProfile().getOrNull()?.private?.playEmail
    }

    val current = detail
    val installedPkgInfo = remember(current?.app?.packageName, resumeTick) {
        current?.app?.packageName?.let { AppInstallVerifier.verifyPackage(context, it) }
    }
    val installedLocally = installedPkgInfo?.isInstalled == true

    // Auto-sync verified install & uninstall status to Supabase `tester_status` when enrolled tester returns
    LaunchedEffect(current?.app?.id, current?.myEnrollment?.status, current?.myEnrollment?.installedVerified, installedLocally) {
        val enr = current?.myEnrollment
        val pkg = current?.app?.packageName ?: return@LaunchedEffect
        if (enr != null && enr.status == "joined" && installedLocally != enr.installedVerified) {
            InstallVerificationManager().verifyAndSync(context, appId, pkg)
            refresh()
        }
    }

    if (confirmLeave) {
        AlertDialog(
            onDismissRequest = { confirmLeave = false },
            title = { Text("Leave this test?") },
            text = { Text("Your streak for this app will stop counting.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmLeave = false
                    act("You left the test.") { AppsRepository().leaveApp(appId) }
                }) { Text("Leave") }
            },
            dismissButton = { TextButton(onClick = { confirmLeave = false }) { Text("Cancel") } }
        )
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete this app?") },
            text = { Text("The app and all its progress will be removed. Testers who joined are told it was deleted and are freed to test other apps. This cannot be undone.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    scope.launch {
                        busy = true
                        val r = AppsRepository().deleteApp(appId)
                        busy = false
                        if (r.isSuccess) onBack()
                        else snackbar.showSnackbar(r.exceptionOrNull()?.userMessage() ?: "Could not delete.")
                    }
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } }
        )
    }

    if (installRequiredPrompt && current != null) {
        AlertDialog(
            onDismissRequest = { installRequiredPrompt = false },
            title = { Text("Install ${current.app.title} first") },
            text = {
                Text("Daily check-in verifies that ${current.app.title} (${current.app.packageName}) is installed on your phone. Join the Google Group, opt in on Play Store, install the app, and then tap Check in.")
            },
            confirmButton = {
                TextButton(onClick = {
                    installRequiredPrompt = false
                    open(current.app.playStoreUrl)
                }) { Text("Open Play Store invite") }
            },
            dismissButton = {
                TextButton(onClick = { installRequiredPrompt = false }) { Text("Close") }
            }
        )
    }

    if (playEmailPromptOpen && current != null) {
        val defaultEmail = remember {
            myPlayEmail?.takeIf { it.isNotBlank() }
                ?: AuthRepository(context).currentUser?.email.orEmpty()
        }
        PlayEmailJoinDialog(
            initialEmail = defaultEmail,
            busy = busy,
            onDismiss = { playEmailPromptOpen = false },
            onConfirm = { clean ->
                playEmailPromptOpen = false
                scope.launch {
                    busy = true
                    val profRes = ProfileRepository().updateProfile(playEmail = clean)
                    if (profRes.isSuccess) {
                        myPlayEmail = clean
                        val joinRes = AppsRepository().joinApp(appId)
                        busy = false
                        if (joinRes.isSuccess) {
                            snackbar.showSnackbar("Joined! Your 14-day test starts today.")
                            refresh()
                        } else {
                            snackbar.showSnackbar(joinRes.exceptionOrNull()?.userMessage() ?: "Could not join.")
                        }
                    } else {
                        busy = false
                        snackbar.showSnackbar(profRes.exceptionOrNull()?.userMessage() ?: "Could not save email.")
                    }
                }
            }
        )
    }

    if (editOpen && current != null) {
        EditAppDialog(
            app = current.app,
            busy = busy,
            onDismiss = { editOpen = false },
            onSave = { fields ->
                editOpen = false
                act("App details updated.") { AppsRepository().updateApp(appId, fields) }
            }
        )
    }

    when (dialog) {
        "report_app" -> ReasonDialog(
            title = "Report this app", label = "What is wrong?", submitLabel = "Report",
            onDismiss = { dialog = null },
            onSubmit = { reason ->
                dialog = null
                act("Thanks, we will review it.") { SettingsRepository().report("app", appId, reason) }
            }
        )
        "report_dev" -> ReasonDialog(
            title = "Report developer", label = "What is wrong?", submitLabel = "Report",
            onDismiss = { dialog = null },
            onSubmit = { reason ->
                dialog = null
                val ownerId = current?.owner?.id
                if (ownerId != null) act("Thanks, we will review it.") { SettingsRepository().report("user", ownerId, reason) }
            }
        )
        "block_dev" -> AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text("Block this developer?") },
            text = { Text("You will no longer see each other's apps.") },
            confirmButton = {
                TextButton(onClick = {
                    dialog = null
                    val ownerId = current?.owner?.id
                    if (ownerId != null) scope.launch {
                        val r = SettingsRepository().blockUser(ownerId)
                        if (r.isSuccess) onBack()
                        else snackbar.showSnackbar(r.exceptionOrNull()?.userMessage() ?: "Failed.")
                    }
                }) { Text("Block", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { dialog = null }) { Text("Cancel") } }
        )
        "feedback" -> FeedbackDialog(
            onDismiss = { dialog = null },
            onSubmit = { kind, body ->
                dialog = null
                act("Feedback sent to the developer.") { SettingsRepository().sendFeedback(appId, kind, body) }
            }
        )
    }

    val c = Atc.colors
    val d = detail
    Box(Modifier.fillMaxSize().background(c.bg)) {
        Column(Modifier.fillMaxSize()) {
            AtcTopBar(onBack = onBack) {
                if (d != null) {
                    Box(
                        Modifier.size(48.dp).clip(CircleShape).clickable {
                            shareText(
                                context,
                                "Test ${d.app.title} in App Testers Community: ${AppConfig.APP_INVITE_URL}",
                                "Share ${d.app.title}"
                            )
                        }.testTag("detail_share_button"),
                        contentAlignment = Alignment.Center
                    ) {
                        AtcIcon(AtcIcons.Share, c.ink, 22.dp, contentDescription = "Share")
                    }
                }
                if (d?.isOwner == true) {
                    val isPaused = d.app.status == "paused"
                    val isCompleted = d.app.status == "completed"
                    Box {
                        Box(
                            Modifier.size(48.dp).clip(CircleShape).clickable { menuOpen = true }
                                .testTag("owner_menu_button"),
                            contentAlignment = Alignment.Center
                        ) {
                            AtcIcon(AtcIcons.More, c.ink, 22.dp)
                        }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            if (!isCompleted) {
                                DropdownMenuItem(
                                    text = { Text("Edit app details") },
                                    leadingIcon = { AtcIcon(AtcIcons.Edit, c.ink, 18.dp) },
                                    onClick = { menuOpen = false; editOpen = true }
                                )
                                DropdownMenuItem(
                                    text = { Text(if (isPaused) "Resume testing" else "Pause testing") },
                                    leadingIcon = { AtcIcon(if (isPaused) AtcIcons.Play else AtcIcons.Pause, c.ink, 18.dp) },
                                    onClick = {
                                        menuOpen = false
                                        val next = if (isPaused) "active" else "paused"
                                        act(if (isPaused) "Testing resumed." else "App paused.") {
                                            AppsRepository().updateApp(appId, mapOf("status" to next))
                                        }
                                    }
                                )
                                HorizontalDivider(color = c.divider)
                            }
                            DropdownMenuItem(
                                text = { Text("Delete app", color = MaterialTheme.colorScheme.error) },
                                onClick = { menuOpen = false; confirmDelete = true }
                            )
                        }
                    }
                }
                if (d?.isOwner == false) {
                    Box {
                        Box(Modifier.size(48.dp).clip(CircleShape).clickable { menuOpen = true }, contentAlignment = Alignment.Center) {
                            AtcIcon(AtcIcons.More, c.ink, 22.dp)
                        }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            DropdownMenuItem(text = { Text("Report this app") }, onClick = { menuOpen = false; dialog = "report_app" })
                            DropdownMenuItem(text = { Text("Report developer") }, onClick = { menuOpen = false; dialog = "report_dev" })
                            DropdownMenuItem(text = { Text("Block developer") }, onClick = { menuOpen = false; dialog = "block_dev" })
                        }
                    }
                }
            }
            when {
                loading -> LoadingBox(Modifier.weight(1f))
                d == null -> ErrorBox(error ?: "Could not load.", onRetry = { loading = true; scope.launch { refresh() } }, modifier = Modifier.weight(1f))
                else -> {
                    val app = d.app
                    val enr = d.myEnrollment
                    val isInstalled = installedLocally
                    PullToRefreshBox(
                        isRefreshing = isRefreshing,
                        onRefresh = { scope.launch { refresh(isPull = true) } },
                        modifier = Modifier.weight(1f).fillMaxWidth()
                    ) {
                        Column(
                            Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                                .padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Column(
                                Modifier.fillMaxWidth().widthIn(max = 640.dp),
                                verticalArrangement = Arrangement.spacedBy(22.dp)
                            ) {
                                // Title
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    AppIcon(app.iconUrl, app.title, 80.dp)
                                    Spacer(Modifier.width(16.dp))
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Text(app.title, color = c.ink, fontFamily = Bricolage, fontWeight = FontWeight.ExtraBold, fontSize = 28.sp, lineHeight = 30.sp)
                                        Text("by ${d.owner.displayName} · ${app.category.replaceFirstChar { it.uppercase() }}", color = c.muted, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        OnlineStatusBadge(
                                            isOnline = d.owner.isOnline,
                                            lastSeenAt = d.owner.lastSeenAt,
                                            activeToday = d.owner.activeToday
                                        )
                                        Text(app.packageName, color = c.muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }

                                // Hero
                                Column(
                                    Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(c.heroBg).padding(18.dp),
                                    verticalArrangement = Arrangement.spacedBy(14.dp)
                                ) {
                                    Row(verticalAlignment = Alignment.Bottom) {
                                        Text("${app.joinedCount}", color = c.heroInk, fontFamily = Bricolage, fontWeight = FontWeight.ExtraBold, fontSize = 44.sp, lineHeight = 44.sp)
                                        Spacer(Modifier.width(8.dp))
                                        Text("of ${app.testersNeeded} testers joined", color = c.heroMuted, fontSize = 16.sp, modifier = Modifier.padding(bottom = 4.dp))
                                        Spacer(Modifier.weight(1f))
                                        Text("Day ${app.qualifiedDays} / ${app.requiredDays}", color = c.heroAccent, fontWeight = FontWeight.Bold, fontSize = 14.sp, modifier = Modifier.padding(bottom = 4.dp))
                                    }
                                    SegmentBar(app.qualifiedDays, app.requiredDays.coerceAtLeast(1), c.heroSegOn, c.heroSegOff)
                                    Text(
                                        when {
                                            app.status == "paused" -> "Testing is paused by the developer right now."
                                            app.status == "completed" -> "14-day closed testing complete! Ready to apply for Play Store Production."
                                            app.spotsLeft > 0 -> "${app.spotsLeft} spots left. Once all ${app.testersNeeded} seats fill, Google's ${app.requiredDays}-day closed test counter runs continuously."
                                            else -> "All ${app.testersNeeded} tester spots are filled. Daily check-ins keep the ${app.requiredDays}-day run qualified."
                                        },
                                        color = c.heroMuted, fontSize = 13.sp, lineHeight = 18.sp
                                    )
                                }

                                if (d.isOwner && app.status == "completed") {
                                    AtcCard(modifier = Modifier.testTag("completion_guide_card")) {
                                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                AtcIcon(AtcIcons.ShieldCheck, if (c.isDark) Lime else Color(0xFF1B5E20), 20.dp)
                                                Text("Apply for Production", color = c.ink, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                                            }
                                            Text(
                                                "1. Open Google Play Console\n" +
                                                    "2. Open your app's Dashboard\n" +
                                                    "3. Click \"Apply for production\"\n" +
                                                    "4. Answer the closed-test questions\n" +
                                                    "5. Submit your application",
                                                color = c.muted, fontSize = 13.sp, lineHeight = 20.sp
                                            )
                                            DetailActionButton(
                                                label = "Copy summary",
                                                leadingIcon = AtcIcons.Copy,
                                                onClick = {
                                                    val summary = buildString {
                                                        appendLine("${app.title} (${app.packageName}) — Closed Test Summary")
                                                        appendLine("Opted-in testers: ${app.joinedCount}/${app.testersNeeded}")
                                                        appendLine("Qualified duration: ${app.qualifiedDays}/${app.requiredDays} days")
                                                        appendLine("Google Group: ${app.googleGroupUrl}")
                                                        append("Play opt-in link: ${app.playStoreUrl}")
                                                    }
                                                    copyTextToClipboard(context, "Closed test summary", summary)
                                                    scope.launch { snackbar.showSnackbar("Closed test summary copied.") }
                                                },
                                                modifier = Modifier.fillMaxWidth().testTag("copy_completion_summary_button")
                                            )
                                        }
                                    }
                                }

                                if (!app.description.isNullOrBlank()) {
                                    Text(app.description, color = c.ink, fontSize = 14.sp, lineHeight = 20.sp)
                                }

                                if (!app.testInstructions.isNullOrBlank()) {
                                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        SectionHeader("What to test")
                                        AtcCard(modifier = Modifier.testTag("what_to_test_card")) {
                                            Text(
                                                app.testInstructions,
                                                color = c.ink,
                                                fontSize = 14.sp,
                                                lineHeight = 20.sp,
                                                modifier = Modifier.padding(16.dp)
                                            )
                                        }
                                    }
                                }

                                if (!app.testLoginHint.isNullOrBlank()) {
                                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        SectionHeader("Test login")
                                        AtcCard(modifier = Modifier.testTag("test_login_card")) {
                                            Row(
                                                Modifier.fillMaxWidth().padding(16.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                                            ) {
                                                Text(
                                                    app.testLoginHint,
                                                    color = c.ink,
                                                    fontSize = 14.sp,
                                                    lineHeight = 20.sp,
                                                    modifier = Modifier.weight(1f)
                                                )
                                                DetailActionButton(
                                                    label = "Copy",
                                                    leadingIcon = AtcIcons.Copy,
                                                    onClick = {
                                                        copyTextToClipboard(context, "Test login", app.testLoginHint)
                                                        scope.launch { snackbar.showSnackbar("Test login copied.") }
                                                    },
                                                    modifier = Modifier.testTag("copy_test_login_button")
                                                )
                                            }
                                        }
                                    }
                                }

                                // Your testing (joined)
                                if (enr != null && enr.status == "joined") {
                                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                        SectionHeader("Your testing", "Streak ${enr.streak}d")
                                        AtcCard {
                                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                                                Row(
                                                    Modifier.fillMaxWidth(),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.SpaceBetween
                                                ) {
                                                    Text("Day ${enr.daysDone} of ${app.requiredDays}", color = c.ink, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                                                    Box(
                                                        Modifier
                                                            .clip(CircleShape)
                                                            .background(c.surfaceAlt)
                                                            .padding(horizontal = 10.dp, vertical = 4.dp)
                                                    ) {
                                                        Text(
                                                            "${((enr.daysDone / app.requiredDays.coerceAtLeast(1).toFloat()) * 100).toInt().coerceIn(0, 100)}% complete",
                                                            color = c.muted,
                                                            fontWeight = FontWeight.SemiBold,
                                                            fontSize = 12.sp
                                                        )
                                                    }
                                                }
                                                ThinBar(enr.daysDone / app.requiredDays.coerceAtLeast(1).toFloat())

                                                // Readiness pills
                                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                    ReadinessPill(
                                                        label = if (!myPlayEmail.isNullOrBlank()) "Email ✓" else "Add email",
                                                        ok = !myPlayEmail.isNullOrBlank(),
                                                        modifier = Modifier.weight(1f)
                                                    )
                                                    ReadinessPill(
                                                        label = if (isInstalled) "Installed ✓" else "Not installed",
                                                        ok = isInstalled,
                                                        modifier = Modifier.weight(1f)
                                                    )
                                                    ReadinessPill(
                                                        label = if (enr.checkedToday) "Today ✓" else "Check-in due",
                                                        ok = enr.checkedToday,
                                                        modifier = Modifier.weight(1f)
                                                    )
                                                }

                                                HorizontalDivider(color = c.divider)

                                                if (installedLocally) {
                                                    DetailActionButton(
                                                        label = "Open installed app",
                                                        leadingIcon = AtcIcons.Play,
                                                        onClick = {
                                                            if (AppInstallVerifier.launchApp(context, app.packageName)) {
                                                                scope.launch {
                                                                    InstallVerificationManager().verifyAndSync(context, appId, app.packageName, opened = true)
                                                                    refresh()
                                                                }
                                                            } else {
                                                                scope.launch { snackbar.showSnackbar("Could not launch ${app.title}.") }
                                                            }
                                                        },
                                                        modifier = Modifier.fillMaxWidth().testTag("open_installed_app_button")
                                                    )
                                                }

                                                BoxWithConstraints(Modifier.fillMaxWidth()) {
                                                    val sideBySide = maxWidth >= 320.dp
                                                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                                        if (sideBySide) {
                                                            Row(
                                                                Modifier.fillMaxWidth(),
                                                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                                                            ) {
                                                                DetailActionButton(
                                                                    label = "Play Store",
                                                                    leadingIcon = AtcIcons.PlayStore,
                                                                    trailingIcon = AtcIcons.ExternalLink,
                                                                    onClick = { open(app.playStoreUrl) },
                                                                    modifier = Modifier.weight(1f).testTag("play_store_button")
                                                                )
                                                                DetailActionButton(
                                                                    label = "Feedback",
                                                                    leadingIcon = AtcIcons.Feedback,
                                                                    onClick = { dialog = "feedback" },
                                                                    modifier = Modifier.weight(1f).testTag("feedback_button")
                                                                )
                                                            }
                                                        } else {
                                                            DetailActionButton(
                                                                label = "Play Store page",
                                                                leadingIcon = AtcIcons.PlayStore,
                                                                trailingIcon = AtcIcons.ExternalLink,
                                                                onClick = { open(app.playStoreUrl) },
                                                                modifier = Modifier.fillMaxWidth().testTag("play_store_button")
                                                            )
                                                            DetailActionButton(
                                                                label = "Feedback",
                                                                leadingIcon = AtcIcons.Feedback,
                                                                onClick = { dialog = "feedback" },
                                                                modifier = Modifier.fillMaxWidth().testTag("feedback_button")
                                                            )
                                                        }
                                                        DetailActionButton(
                                                            label = "Leave test",
                                                            leadingIcon = AtcIcons.Leave,
                                                            onClick = { confirmLeave = true },
                                                            enabled = !busy,
                                                            isDanger = true,
                                                            modifier = Modifier.fillMaxWidth().testTag("leave_test_button")
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }

                                // How testing works (step-by-step timeline)
                                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                    SectionHeader("How testing works", "4 steps")
                                    AtcCard {
                                        Column(Modifier.padding(16.dp)) {
                                            val isCommonGroup = app.usesCommunityGroup || app.googleGroupUrl.trim() == com.apptesters.data.AppConfig.COMMUNITY_GROUP_URL
                                            TestingStepRow(
                                                stepNumber = 1,
                                                title = if (isCommonGroup) "Join the Community Google Group" else "Join the Google Group",
                                                description = if (isCommonGroup) {
                                                    "This app uses the shared Community Google Group. If you joined during onboarding, you already have access."
                                                } else {
                                                    "The developer shares a group link. Joining it gives your Google account access to the test."
                                                },
                                                isLast = false
                                            ) {
                                                if (!d.isOwner) {
                                                    DetailActionButton(
                                                        label = if (isCommonGroup) "Open Community Group" else "Open Google Group",
                                                        leadingIcon = AtcIcons.Group,
                                                        trailingIcon = AtcIcons.ExternalLink,
                                                        onClick = { open(app.googleGroupUrl) },
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .testTag("open_google_group_button")
                                                    )
                                                }
                                            }
                                            TestingStepRow(
                                                stepNumber = 2,
                                                title = "Accept the testing invite",
                                                description = "Open the Play Store opt-in link and tap Become a tester.",
                                                isLast = false
                                            ) {
                                                if (!d.isOwner) {
                                                    DetailActionButton(
                                                        label = "Open Play Store invite",
                                                        leadingIcon = AtcIcons.PlayStore,
                                                        trailingIcon = AtcIcons.ExternalLink,
                                                        onClick = { open(app.playStoreUrl) },
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .testTag("open_play_invite_button")
                                                    )
                                                }
                                            }
                                            TestingStepRow(
                                                stepNumber = 3,
                                                title = if (isInstalled) "Installed on this device ✓" else "Install and open the app",
                                                description = if (isInstalled) "Verified on this phone. Your install status is visible to the app owner."
                                                else "Download it from Google Play on your Android phone to unlock daily check-ins.",
                                                isLast = false
                                            )
                                            TestingStepRow(
                                                stepNumber = 4,
                                                title = "Check in every day",
                                                description = "Open the app once a day for 14 days and tap Check in here. Leave feedback whenever you find a bug.",
                                                isLast = true
                                            )
                                        }
                                    }
                                }

                                // Testers so far
                                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                    SectionHeader("Testers so far")
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        if (d.testerFaces.isNotEmpty()) {
                                            Row {
                                                d.testerFaces.take(6).forEachIndexed { i, f ->
                                                    val m = Modifier.offset(x = (-10 * i).dp)
                                                    Box(m.size(40.dp).clip(CircleShape).border(2.dp, c.bg, CircleShape).background(tintFor(f.displayName)), contentAlignment = Alignment.Center) {
                                                        if (!f.avatarUrl.isNullOrBlank()) AsyncImage(f.avatarUrl, f.displayName, Modifier.fillMaxSize())
                                                        else Text(f.displayName.trim().take(2).uppercase(), color = Color(0xFF121212), fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                                    }
                                                }
                                            }
                                            Spacer(Modifier.width(12.dp))
                                        }
                                        Text(
                                            if (d.testerFaces.isEmpty()) "No testers yet. Be the first." else "Progress and install status are shared live with the developer.",
                                            color = c.muted, fontSize = 13.sp
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Sticky CTA
                    HorizontalDivider(color = c.navBorder, modifier = Modifier.fillMaxWidth())
                    Column(
                        Modifier.fillMaxWidth().background(c.bg).navigationBarsPadding()
                            .padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Column(
                            Modifier.fillMaxWidth().widthIn(max = 640.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            val ctaBg = if (c.isDark) c.accent else c.ink
                            val ctaFg = if (c.isDark) c.onAccent else c.accent
                            when {
                                d.isOwner -> PillButton("View live progress", { onNavigateToLiveProgress(app.id) }, Modifier.fillMaxWidth(), 54.dp, ctaBg, ctaFg)
                                enr != null && enr.status == "joined" -> {
                                    PillButton(
                                        text = when {
                                            enr.checkedToday -> "Checked in today ✓"
                                            !installedLocally -> "Install app to check in"
                                            else -> "Check in for today"
                                        },
                                        onClick = {
                                            if (!installedLocally) {
                                                installRequiredPrompt = true
                                            } else {
                                                act("Checked in for today.") {
                                                    InstallVerificationManager().verifyAndSync(context, app.id, app.packageName)
                                                    HomeRepository().checkIn(app.id)
                                                }
                                            }
                                        },
                                        modifier = Modifier.fillMaxWidth().testTag("detail_checkin_button"),
                                        height = 54.dp, container = ctaBg, content = ctaFg,
                                        enabled = !busy && !enr.checkedToday
                                    )
                                    Text(
                                        if (installedLocally) "App installed ✓ · Streak ${enr.streak} days."
                                        else "Install ${app.title} from Play Store to verify today's check-in.",
                                        color = c.muted, fontSize = 12.sp, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth()
                                    )
                                }
                                enr != null && enr.status == "dropped" -> {
                                    when (d.myRejoin) {
                                        "pending" -> {
                                            PillButton("Request sent", {}, Modifier.fillMaxWidth(), 54.dp, ctaBg, ctaFg, enabled = false)
                                            Text("Waiting for the developer to approve.", color = c.muted, fontSize = 12.sp, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
                                        }
                                        "denied" -> Text("The developer declined your request to rejoin.", color = c.muted, fontSize = 14.sp, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
                                        else -> {
                                            PillButton(
                                                "Request to rejoin",
                                                { act("Request sent to the developer.") { AppsRepository().requestRejoin(app.id) } },
                                                Modifier.fillMaxWidth(), 54.dp, ctaBg, ctaFg, enabled = !busy
                                            )
                                            Text("You left this test, so the developer has to approve your return.", color = c.muted, fontSize = 12.sp, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
                                        }
                                    }
                                }
                                enr != null -> Text("Your status for this app: ${enr.status}", color = c.muted, fontSize = 14.sp, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
                                else -> {
                                    if (app.spotsLeft <= 0 && app.status != "completed" && app.status != "paused") {
                                        PillButton(
                                            text = if (d.myWaitlisted) "Leave waitlist" else "Join waitlist",
                                            onClick = {
                                                if (d.myWaitlisted) {
                                                    act("Removed from waitlist.") { AppsRepository().leaveWaitlist(app.id) }
                                                } else {
                                                    act("Added to waitlist. We'll notify you when a spot opens.") { AppsRepository().joinWaitlist(app.id) }
                                                }
                                            },
                                            modifier = Modifier.fillMaxWidth().testTag("waitlist_toggle_button"),
                                            height = 54.dp,
                                            container = if (d.myWaitlisted) c.surfaceAlt else ctaBg,
                                            content = if (d.myWaitlisted) c.ink else ctaFg,
                                            outlined = d.myWaitlisted,
                                            enabled = !busy
                                        )
                                        Text(
                                            "${d.waitlistCount} waiting",
                                            color = c.muted,
                                            fontSize = 12.sp,
                                            textAlign = TextAlign.Center,
                                            modifier = Modifier.fillMaxWidth().testTag("waitlist_count_text")
                                        )
                                    } else {
                                        PillButton(
                                            if (app.spotsLeft > 0) "Start 14-day test" else "No spots left",
                                            {
                                                if (myPlayEmail.isNullOrBlank()) {
                                                    playEmailPromptOpen = true
                                                } else {
                                                    act("Joined! Your 14-day session starts today.") { AppsRepository().joinApp(app.id) }
                                                }
                                            },
                                            Modifier.fillMaxWidth().testTag("start_testing_button"), 54.dp, ctaBg, ctaFg,
                                            enabled = !busy && app.spotsLeft > 0 && app.status != "completed" && app.status != "paused"
                                        )
                                        if (app.spotsLeft > 0 && app.status != "completed" && app.status != "paused") {
                                            PillButton(
                                                text = "Or request 1-to-1 Swap Test (+3 Karma)",
                                                onClick = { onNavigateToSwap(app.id) },
                                                modifier = Modifier.fillMaxWidth().testTag("detail_request_swap_button"),
                                                height = 48.dp,
                                                outlined = true,
                                                content = c.ink,
                                                leadingIcon = AtcIcons.Swap
                                            )
                                        }
                                        Text("Free. Starts your Day 1 of ${app.requiredDays} session right away.", color = c.muted, fontSize = 12.sp, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(bottom = 96.dp))
    }
}

@Composable
private fun ReadinessPill(label: String, ok: Boolean, modifier: Modifier = Modifier) {
    val c = Atc.colors
    val bg = if (ok) Lime.copy(alpha = 0.22f) else c.surfaceAlt
    val fg = if (ok) (if (c.isDark) Lime else Color(0xFF1B5E20)) else c.muted
    Box(
        modifier
            .clip(CircleShape)
            .background(bg)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(label, color = fg, fontWeight = FontWeight.Bold, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun EditAppDialog(
    app: AppInfoDto,
    busy: Boolean,
    onDismiss: () -> Unit,
    onSave: (Map<String, String?>) -> Unit
) {
    val c = Atc.colors
    val groupConfig by rememberCommunityGroupConfig()
    var title by remember { mutableStateOf(app.title) }
    var category by remember { mutableStateOf(app.category) }
    var optInUrl by remember { mutableStateOf(app.playStoreUrl) }
    var useCommunityGroup by remember(app.id, groupConfig.groupUrl) {
        mutableStateOf(app.usesCommunityGroup || app.googleGroupUrl.trim() == groupConfig.groupUrl.trim())
    }
    var customGroupUrl by remember {
        mutableStateOf(
            if (app.usesCommunityGroup || app.googleGroupUrl.trim() == com.apptesters.data.AppConfig.COMMUNITY_GROUP_URL) ""
            else app.googleGroupUrl
        )
    }
    var description by remember { mutableStateOf(app.description.orEmpty()) }
    var testInstructions by remember { mutableStateOf(app.testInstructions.orEmpty()) }
    var testLoginHint by remember { mutableStateOf(app.testLoginHint.orEmpty()) }
    var testersNeeded by remember { mutableIntStateOf(app.testersNeeded) }

    val resolvedGroupUrl = if (useCommunityGroup) groupConfig.groupUrl.trim() else customGroupUrl.trim()
    val optOk = optInUrl.trim().startsWith("https://play.google.com/")
    val grpOk = if (useCommunityGroup) true else resolvedGroupUrl.startsWith("https://groups.google.com/")
    val instrOk = testInstructions.trim().length <= 500
    val loginHintOk = testLoginHint.trim().length <= 200
    val valid = title.isNotBlank() && optOk && grpOk && testersNeeded >= app.joinedCount && instrOk && loginHintOk

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edit app details") },
        text = {
            Column(
                Modifier.fillMaxWidth().heightIn(max = 440.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                AtcTextField("App name", title, { title = it }, "App name")
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Category", color = c.ink, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(EDIT_CATEGORIES) { cat ->
                            AtcChip(cat.replaceFirstChar { it.uppercase() }, category == cat) { category = cat }
                        }
                    }
                }
                AtcTextField(
                    "Play Store opt-in link", optInUrl, { optInUrl = it }, "https://play.google.com/apps/testing/...",
                    helper = if (!optOk) "Must start with https://play.google.com/" else null,
                    error = !optOk,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next)
                )
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Google Group", color = c.ink, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        GroupChoiceCard(
                            title = "Community",
                            subtitle = "Shared group",
                            selected = useCommunityGroup,
                            modifier = Modifier.weight(1f),
                            onClick = { useCommunityGroup = true }
                        )
                        GroupChoiceCard(
                            title = "Custom",
                            subtitle = "Your own link",
                            selected = !useCommunityGroup,
                            modifier = Modifier.weight(1f),
                            onClick = { useCommunityGroup = false }
                        )
                    }
                    if (useCommunityGroup) {
                        Text(
                            "Play Console email: ${groupConfig.groupEmail}",
                            color = c.muted,
                            fontSize = 12.sp
                        )
                    } else {
                        AtcTextField(
                            "Google Group link", customGroupUrl, { customGroupUrl = it }, "https://groups.google.com/g/...",
                            helper = if (!grpOk) "Must start with https://groups.google.com/" else null,
                            error = !grpOk,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next)
                        )
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Tester target (joined: ${app.joinedCount})", color = c.ink, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(12, 15, 20).forEach { n ->
                            val enabledOption = n >= app.joinedCount
                            val sel = testersNeeded == n
                            PillButton(
                                "$n", { testersNeeded = n }, Modifier.weight(1f), 48.dp,
                                container = if (sel) c.accent else c.surface,
                                content = if (sel) c.onAccent else c.ink,
                                outlined = !sel, enabled = enabledOption
                            )
                        }
                    }
                }
                AtcTextField(
                    "Testing notes", description, { description = it }, "What should testers look at?",
                    singleLine = false, minLines = 2
                )
                AtcTextField(
                    "What to test (optional)",
                    testInstructions,
                    { testInstructions = it.take(500) },
                    "Key flows, screens, or bugs to check",
                    helper = "${testInstructions.trim().length}/500",
                    error = !instrOk,
                    singleLine = false,
                    minLines = 2
                )
                AtcTextField(
                    "Test login hint (optional)",
                    testLoginHint,
                    { testLoginHint = it.take(200) },
                    "e.g. demo@example.com / Test1234",
                    helper = "Owner & joined testers only · ${testLoginHint.trim().length}/200",
                    error = !loginHintOk,
                    singleLine = false,
                    minLines = 2
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = valid && !busy,
                onClick = {
                    onSave(
                        mapOf(
                            "name" to title.trim(),
                            "category" to category,
                            "opt_in_url" to optInUrl.trim(),
                            "group_url" to resolvedGroupUrl,
                            "description" to description.trim(),
                            "testers_needed" to testersNeeded.toString(),
                            "test_instructions" to testInstructions.trim().ifEmpty { null },
                            "test_login_hint" to testLoginHint.trim().ifEmpty { null }
                        )
                    )
                }
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun DetailActionButton(
    label: String,
    leadingIcon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    trailingIcon: ImageVector? = null,
    enabled: Boolean = true,
    isDanger: Boolean = false
) {
    val c = Atc.colors
    val bg = when {
        !enabled -> c.track
        isDanger -> c.danger.copy(alpha = 0.08f)
        else -> c.surfaceAlt
    }
    val border = when {
        !enabled -> c.line
        isDanger -> c.danger.copy(alpha = 0.25f)
        else -> c.line
    }
    val fg = when {
        !enabled -> c.muted
        isDanger -> c.danger
        else -> c.ink
    }
    Row(
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(14.dp))
            .clickable(enabled = enabled) { onClick() }
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        AtcIcon(leadingIcon, fg, 18.dp)
        Spacer(Modifier.width(8.dp))
        Text(
            text = label,
            color = fg,
            fontWeight = FontWeight.SemiBold,
            fontSize = 14.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        if (trailingIcon != null) {
            Spacer(Modifier.width(6.dp))
            AtcIcon(trailingIcon, fg.copy(alpha = 0.72f), 15.dp)
        }
    }
}

@Composable
private fun TestingStepRow(
    stepNumber: Int,
    title: String,
    description: String,
    isLast: Boolean,
    action: (@Composable () -> Unit)? = null
) {
    val c = Atc.colors
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.width(32.dp).fillMaxHeight()
        ) {
            Box(
                Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(c.accent),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    "$stepNumber",
                    color = c.onAccent,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp
                )
            }
            if (!isLast) {
                Box(
                    Modifier
                        .width(2.dp)
                        .weight(1f)
                        .padding(vertical = 4.dp)
                        .clip(CircleShape)
                        .background(c.line)
                )
            }
        }
        Spacer(Modifier.width(14.dp))
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(bottom = if (isLast) 0.dp else 20.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = "STEP $stepNumber",
                color = c.muted,
                fontWeight = FontWeight.Bold,
                fontSize = 11.sp,
                letterSpacing = 0.8.sp
            )
            Text(
                text = title,
                color = c.ink,
                fontWeight = FontWeight.Bold,
                fontSize = 15.sp
            )
            Text(
                text = description,
                color = c.muted,
                fontSize = 13.sp,
                lineHeight = 19.sp
            )
            if (action != null) {
                Spacer(Modifier.height(6.dp))
                action()
            }
        }
    }
}
