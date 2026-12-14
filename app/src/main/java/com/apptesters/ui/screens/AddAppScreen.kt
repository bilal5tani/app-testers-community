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
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.apptesters.data.repository.AppsRepository
import com.apptesters.data.repository.HomeRepository
import com.apptesters.domain.AppInstallVerifier
import com.apptesters.domain.userMessage
import com.apptesters.ui.components.*
import com.apptesters.ui.theme.Atc
import com.apptesters.ui.theme.Bricolage
import com.apptesters.ui.theme.Lime
import kotlinx.coroutines.launch

private val PACKAGE_REGEX = Regex("^[a-z][a-z0-9_]*(\\.[a-z][a-z0-9_]*)+$")
private val CATEGORY_OPTIONS = listOf("tools", "games", "education", "lifestyle", "other")

@Composable
fun AddAppScreen(
    onAppCreated: () -> Unit = {},
    onNavigateToDiscover: () -> Unit = {}
) {
    val c = Atc.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val groupConfig by rememberCommunityGroupConfig()
    var checkingEligibility by remember { mutableStateOf(true) }
    var canListApp by remember { mutableStateOf(true) }

    var title by remember { mutableStateOf("") }
    var packageName by remember { mutableStateOf("") }
    var optInUrl by remember { mutableStateOf("") }
    var useCommunityGroup by remember { mutableStateOf(true) }
    var customGroupUrl by remember { mutableStateOf("") }
    var copiedCommunityEmail by remember { mutableStateOf(false) }
    var description by remember { mutableStateOf("") }
    var testInstructions by remember { mutableStateOf("") }
    var testLoginHint by remember { mutableStateOf("") }
    var category by remember { mutableStateOf("tools") }
    var testersNeeded by remember { mutableIntStateOf(12) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        HomeRepository().getHome().onSuccess { home ->
            val eligible = home.canListApp
                ?: (home.activeTestsCount >= 1 || home.karma >= 1 || home.todayCheckins.isNotEmpty() || home.myApps.isNotEmpty())
            canListApp = eligible
        }
        checkingEligibility = false
    }

    val pkg = packageName.trim()
    val optIn = optInUrl.trim()
    val group = if (useCommunityGroup) groupConfig.groupUrl.trim() else customGroupUrl.trim()
    val pkgOk = pkg.isEmpty() || PACKAGE_REGEX.matches(pkg)
    val optOk = optIn.isEmpty() || optIn.startsWith("https://play.google.com/")
    val groupOk = if (useCommunityGroup) true else (group.isEmpty() || group.startsWith("https://groups.google.com/"))
    val instrOk = testInstructions.trim().length <= 500
    val loginHintOk = testLoginHint.trim().length <= 200
    val missing = buildList {
        if (title.isBlank()) add("App name")
        if (pkg.isEmpty() || !pkgOk) add("valid package name")
        if (optIn.isEmpty() || !optOk) add("Play Store opt-in link")
        if (group.isEmpty() || !groupOk) add("Google Group link")
        if (!instrOk) add("shorter test instructions (<=500)")
        if (!loginHintOk) add("shorter test login hint (<=200)")
    }
    val canSubmit = !loading && missing.isEmpty()

    Column(
        Modifier.fillMaxSize().background(c.bg).imePadding(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Column(
            Modifier.fillMaxWidth().widthIn(max = 640.dp).statusBarsPadding()
                .padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                "Add your app", color = c.ink, fontFamily = Bricolage, fontWeight = FontWeight.ExtraBold, fontSize = 30.sp, lineHeight = 32.sp
            )
            Text(
                "Set up your 14-day Play Console closed test", color = c.muted, fontSize = 13.sp
            )
        }

        if (checkingEligibility) {
            LoadingBox(Modifier.weight(1f))
        } else if (!canListApp) {
            Column(
                Modifier.weight(1f).fillMaxWidth().widthIn(max = 640.dp).padding(20.dp),
                verticalArrangement = Arrangement.Center
            ) {
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(c.heroBg).padding(24.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        AtcIcon(AtcIcons.ShieldCheck, c.heroAccent, 26.dp)
                        Text(
                            "Test 1 app first to unlock",
                            color = c.heroInk, fontFamily = Bricolage, fontWeight = FontWeight.ExtraBold, fontSize = 22.sp
                        )
                    }
                    Text(
                        "To make sure every developer gets 12+ real testers for 14 days, everyone joins and tests at least 1 community app before listing their own.",
                        color = c.heroMuted, fontSize = 14.sp, lineHeight = 20.sp
                    )
                    Text(
                        "Developers who check in daily also get priority placement at the top of Discover.",
                        color = c.heroAccent, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, lineHeight = 18.sp
                    )
                    Spacer(Modifier.height(4.dp))
                    PillButton(
                        "Browse apps to test",
                        onClick = onNavigateToDiscover,
                        modifier = Modifier.fillMaxWidth().testTag("unlock_discover_button"),
                        height = 52.dp,
                        container = if (c.isDark) c.heroInk else c.accent,
                        content = if (c.isDark) c.accent else c.onAccent,
                        trailingIcon = AtcIcons.Arrow
                    )
                }
            }
        } else {
            Column(
                Modifier.weight(1f).fillMaxWidth().widthIn(max = 640.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                // Step 1: App identity
                AtcCard {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        AddAppStepHeader(step = 1, title = "App details", subtitle = "Name, package ID, and category")
                        AtcTextField(
                            "App name", title, { title = it }, "e.g. Dastarkhwan",
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text, imeAction = ImeAction.Next)
                        )
                        AtcTextField(
                            "Package name", packageName, { packageName = it }, "com.yourname.app",
                            helper = if (!pkgOk) "Use lowercase letters, digits and dots, like com.example.app" else null,
                            error = !pkgOk,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Next)
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Category", color = c.ink, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(CATEGORY_OPTIONS) { opt -> AtcChip(opt.replaceFirstChar { it.uppercase() }, category == opt) { category = opt } }
                            }
                        }
                    }
                }

                // Step 2: Tester access
                AtcCard {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        AddAppStepHeader(step = 2, title = "Play Console access", subtitle = "Opt-in URL and tester Google Group")
                        AtcTextField(
                            "Play Store opt-in link", optInUrl, { optInUrl = it }, "https://play.google.com/apps/testing/…",
                            helper = if (!optOk) "Must start with https://play.google.com/" else "From Play Console > Closed testing > Testers",
                            error = !optOk,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next)
                        )

                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("Google Group for testers", color = c.ink, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                GroupChoiceCard(
                                    title = "Community Group",
                                    subtitle = "Shared · Recommended",
                                    selected = useCommunityGroup,
                                    modifier = Modifier.weight(1f).testTag("group_option_community"),
                                    onClick = { useCommunityGroup = true }
                                )
                                GroupChoiceCard(
                                    title = "Custom Group",
                                    subtitle = "Your own link",
                                    selected = !useCommunityGroup,
                                    modifier = Modifier.weight(1f).testTag("group_option_custom"),
                                    onClick = { useCommunityGroup = false }
                                )
                            }

                            if (useCommunityGroup) {
                                Column(
                                    Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(16.dp))
                                        .background(c.bg)
                                        .border(1.5.dp, Lime, RoundedCornerShape(16.dp))
                                        .padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        "Add this group email in Play Console → Closed testing → Testers → Google Groups:",
                                        color = c.muted,
                                        fontSize = 12.sp,
                                        lineHeight = 17.sp
                                    )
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
                                            text = if (copiedCommunityEmail) "Email copied ✓" else "Copy email",
                                            height = 44.dp,
                                            container = Lime,
                                            content = c.onAccent,
                                            modifier = Modifier.weight(1f).testTag("add_app_copy_community_email"),
                                            onClick = {
                                                copyTextToClipboard(context, "Community Google Group Email", groupConfig.groupEmail)
                                                copiedCommunityEmail = true
                                            }
                                        )
                                        PillButton(
                                            text = "Open group",
                                            height = 44.dp,
                                            outlined = true,
                                            content = c.ink,
                                            modifier = Modifier.weight(1f).testTag("add_app_open_community_group"),
                                            onClick = { AppInstallVerifier.openExternalUrl(context, groupConfig.groupUrl) }
                                        )
                                    }
                                }
                            } else {
                                AtcTextField(
                                    "Custom Google Group link",
                                    customGroupUrl,
                                    { customGroupUrl = it },
                                    "https://groups.google.com/g/…",
                                    helper = if (!groupOk) "Must start with https://groups.google.com/" else "Testers will join your custom Google Group before installing.",
                                    error = !groupOk,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next)
                                )
                            }
                        }
                    }
                }

                // Step 3: Targets & Notes
                AtcCard {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        AddAppStepHeader(step = 3, title = "Testing target & notes", subtitle = "Google requires 12+ testers for 14 days")
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Testers needed", color = c.ink, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf(12, 15, 20).forEach { n ->
                                    val sel = testersNeeded == n
                                    PillButton(
                                        "$n testers", { testersNeeded = n }, Modifier.weight(1f), 48.dp,
                                        container = if (sel) c.accent else c.bg, content = if (sel) c.onAccent else c.ink,
                                        outlined = !sel
                                    )
                                }
                            }
                        }
                        AtcTextField(
                            "What should testers look at?", description, { description = it },
                            "Short note on what to try and what feedback you want", singleLine = false, minLines = 3,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text, imeAction = ImeAction.Next)
                        )
                        AtcTextField(
                            "What to test (optional)",
                            testInstructions,
                            { testInstructions = it.take(500) },
                            "Key flows, screens, or bugs to check",
                            helper = "Shown to all testers · ${testInstructions.trim().length}/500",
                            error = !instrOk,
                            singleLine = false,
                            minLines = 3,
                            modifier = Modifier.testTag("add_app_test_instructions"),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text, imeAction = ImeAction.Next)
                        )
                        AtcTextField(
                            "Test login hint (optional)",
                            testLoginHint,
                            { testLoginHint = it.take(200) },
                            "e.g. demo@example.com / Test1234",
                            helper = "Visible only to you and joined testers · ${testLoginHint.trim().length}/200",
                            error = !loginHintOk,
                            singleLine = false,
                            minLines = 2,
                            modifier = Modifier.testTag("add_app_test_login_hint"),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text, imeAction = ImeAction.Done)
                        )
                    }
                }
                error?.let { Text(it, color = c.danger, fontSize = 14.sp) }
            }

            Column(
                Modifier.fillMaxWidth().widthIn(max = 640.dp).background(c.bg)
                    .padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (missing.isNotEmpty() && !loading) {
                    Text(
                        "Required: ${missing.joinToString(", ")}",
                        color = c.muted, fontSize = 12.sp, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth()
                    )
                }
                PillButton(
                    if (loading) "Adding…" else "Add to the testing queue",
                    onClick = {
                        scope.launch {
                            loading = true; error = null
                            val r = AppsRepository().createApp(
                                title = title.trim(),
                                packageName = pkg,
                                playStoreUrl = optIn,
                                googleGroupUrl = group,
                                category = category,
                                description = description.trim().ifEmpty { null },
                                testersNeeded = testersNeeded,
                                usesCommunityGroup = useCommunityGroup,
                                testInstructions = testInstructions.trim().ifEmpty { null },
                                testLoginHint = testLoginHint.trim().ifEmpty { null }
                            )
                            loading = false
                            if (r.isSuccess) onAppCreated() else error = r.exceptionOrNull()?.userMessage() ?: "Failed to create app."
                        }
                    },
                    modifier = Modifier.fillMaxWidth().testTag("submit_add_app_button"), height = 52.dp,
                    container = if (c.isDark) c.accent else c.ink, content = if (c.isDark) c.onAccent else c.accent,
                    enabled = canSubmit
                )
            }
        }
    }
}

@Composable
private fun AddAppStepHeader(step: Int, title: String, subtitle: String) {
    val c = Atc.colors
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(
            Modifier.size(28.dp).clip(CircleShape).background(Lime),
            contentAlignment = Alignment.Center
        ) {
            Text("$step", color = c.onAccent, fontWeight = FontWeight.ExtraBold, fontSize = 13.sp)
        }
        Column {
            Text(title, color = c.ink, fontFamily = Bricolage, fontWeight = FontWeight.Bold, fontSize = 17.sp)
            Text(subtitle, color = c.muted, fontSize = 12.sp)
        }
    }
}

@Composable
internal fun GroupChoiceCard(
    title: String,
    subtitle: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val c = Atc.colors
    Column(
        modifier
            .heightIn(min = 66.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(if (selected) Lime.copy(alpha = 0.2f) else c.surface)
            .border(if (selected) 2.dp else 1.5.dp, if (selected) Lime else c.line, RoundedCornerShape(16.dp))
            .clickable { onClick() }
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(
                Modifier
                    .size(16.dp)
                    .clip(CircleShape)
                    .background(if (selected) Lime else c.track)
                    .border(1.5.dp, if (selected) c.onAccent else c.line, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                if (selected) AtcIcon(AtcIcons.Check, c.onAccent, 10.dp)
            }
            Text(
                title,
                color = c.ink,
                fontWeight = FontWeight.Bold,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Text(
            subtitle,
            color = c.muted,
            fontSize = 11.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
