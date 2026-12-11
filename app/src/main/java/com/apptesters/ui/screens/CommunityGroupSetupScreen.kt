package com.apptesters.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.apptesters.data.dto.CommunityGroupConfigDto
import com.apptesters.data.repository.CommunityRepository
import com.apptesters.data.repository.PreferencesRepository
import com.apptesters.domain.AppInstallVerifier
import com.apptesters.ui.components.*
import com.apptesters.ui.theme.Atc
import com.apptesters.ui.theme.Bricolage
import com.apptesters.ui.theme.Lime
import kotlinx.coroutines.launch

fun copyTextToClipboard(context: Context, label: String, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
}

@Composable
fun rememberCommunityGroupConfig(): MutableState<CommunityGroupConfigDto> {
    val repo = remember { CommunityRepository() }
    val state = remember { mutableStateOf(repo.fallbackConfig()) }
    LaunchedEffect(Unit) {
        repo.getConfig().onSuccess { state.value = it }
    }
    return state
}

/** Post-sign-in onboarding step: join the shared Community Google Group and copy its email for Play Console. */
@Composable
fun CommunityGroupSetupScreen(
    onFinished: () -> Unit = {}
) {
    val c = Atc.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { PreferencesRepository(context.applicationContext) }
    val repo = remember { CommunityRepository() }
    val config by rememberCommunityGroupConfig()

    var openedGroup by remember { mutableStateOf(false) }
    var copiedEmail by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }

    Column(
        Modifier
            .fillMaxSize()
            .background(c.bg)
            .statusBarsPadding()
            .navigationBarsPadding(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Column(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .widthIn(max = 640.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            Row(
                Modifier
                    .clip(CircleShape)
                    .background(Lime)
                    .padding(horizontal = 12.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                AtcIcon(AtcIcons.Group, c.onAccent, 14.dp)
                Text("Step 2 of 2 · Shared group", color = c.onAccent, fontWeight = FontWeight.Bold, fontSize = 12.sp)
            }

            Text(
                "Join the Community Google Group",
                color = c.ink,
                fontFamily = Bricolage,
                fontWeight = FontWeight.ExtraBold,
                fontSize = 30.sp,
                lineHeight = 34.sp
            )

            Text(
                "One shared Google Group makes closed testing effortless for both testers and app developers.",
                color = c.muted,
                fontSize = 15.sp,
                lineHeight = 22.sp
            )

            // Dual-purpose guide card
            AtcCard {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Box(
                            Modifier.size(28.dp).clip(CircleShape).background(Lime),
                            contentAlignment = Alignment.Center
                        ) {
                            Text("1", color = c.onAccent, fontWeight = FontWeight.ExtraBold, fontSize = 13.sp)
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("For testing apps", color = c.ink, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                            Text(
                                "Join this group once so Google Play lets you install every app listed with the Community Group.",
                                color = c.muted,
                                fontSize = 13.sp,
                                lineHeight = 19.sp
                            )
                        }
                    }
                    Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Box(
                            Modifier.size(28.dp).clip(CircleShape).background(Lime),
                            contentAlignment = Alignment.Center
                        ) {
                            Text("2", color = c.onAccent, fontWeight = FontWeight.ExtraBold, fontSize = 13.sp)
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("For your own Play Console", color = c.ink, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                            Text(
                                "Add the group email in Play Console → Closed testing → Testers → Google Groups, then pick \"Community Group\" when adding your app.",
                                color = c.muted,
                                fontSize = 13.sp,
                                lineHeight = 19.sp
                            )
                        }
                    }
                }
            }

            // Group credentials & actions card
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(24.dp))
                    .background(c.heroBg)
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(config.groupName, color = c.heroInk, fontFamily = Bricolage, fontWeight = FontWeight.Bold, fontSize = 17.sp)

                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(c.heroSegOff)
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text("Play Console Google Group email", color = c.heroMuted, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                    Text(
                        config.groupEmail,
                        color = c.heroAccent,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        config.groupUrl,
                        color = c.heroMuted,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                PillButton(
                    text = if (openedGroup) "Open Community Group again" else "Open & Join Google Group",
                    onClick = {
                        openedGroup = true
                        notice = null
                        if (!AppInstallVerifier.openExternalUrl(context, config.groupUrl)) {
                            notice = "Could not open browser. Copy the group link or open Google Groups manually."
                        }
                    },
                    modifier = Modifier.fillMaxWidth().testTag("onboarding_open_community_group_button"),
                    height = 50.dp,
                    container = if (c.isDark) c.heroInk else c.accent,
                    content = if (c.isDark) c.accent else c.onAccent,
                    leadingIcon = AtcIcons.Group,
                    trailingIcon = AtcIcons.ExternalLink
                )

                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clip(CircleShape)
                        .border(1.5.dp, c.heroInk.copy(alpha = 0.25f), CircleShape)
                        .clickable {
                            copyTextToClipboard(context, "Community Google Group Email", config.groupEmail)
                            copiedEmail = true
                        }
                        .padding(horizontal = 16.dp)
                        .testTag("onboarding_copy_group_email_button"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    AtcIcon(if (copiedEmail) AtcIcons.Check else AtcIcons.Feedback, c.heroInk, 16.dp)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        if (copiedEmail) "Group email copied for Play Console ✓" else "Copy group email for Play Console",
                        color = c.heroInk,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp
                    )
                }
            }

            notice?.let {
                Text(it, color = c.danger, fontSize = 13.sp)
            }
        }

        Column(
            Modifier
                .fillMaxWidth()
                .widthIn(max = 640.dp)
                .background(c.bg)
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            PillButton(
                text = if (saving) "Saving…" else "I've joined — Enter app",
                enabled = !saving,
                modifier = Modifier.fillMaxWidth().testTag("confirm_community_group_button"),
                height = 54.dp,
                container = if (c.isDark) c.accent else c.ink,
                content = if (c.isDark) c.onAccent else c.accent,
                onClick = {
                    scope.launch {
                        saving = true
                        prefs.setCommunityGroupJoined(true)
                        repo.setGroupJoined(true)
                        saving = false
                        onFinished()
                    }
                }
            )
            TextButton(
                enabled = !saving,
                onClick = {
                    scope.launch {
                        prefs.setCommunityGroupPromptSeen(true)
                        onFinished()
                    }
                },
                modifier = Modifier.testTag("skip_community_group_button")
            ) {
                Text("I'll join later from Profile", color = c.muted, fontSize = 13.sp, textAlign = TextAlign.Center)
            }
        }
    }
}
