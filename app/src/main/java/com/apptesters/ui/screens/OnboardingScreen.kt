package com.apptesters.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.apptesters.R
import com.apptesters.data.AppConfig
import com.apptesters.data.AuthRepository
import com.apptesters.data.GoogleSignInResult
import com.apptesters.domain.AppInstallVerifier
import com.apptesters.ui.components.AtcIcon
import com.apptesters.ui.components.AtcIcons
import com.apptesters.ui.components.PillButton
import com.apptesters.ui.theme.Bricolage
import com.apptesters.ui.theme.Lime
import kotlinx.coroutines.launch

private val Ink = Color(0xFF121212)
private val Paper = Color(0xFFF3F1EA)

private sealed interface AuthNotice {
    data class Info(val message: String) : AuthNotice
    data class Error(val message: String) : AuthNotice
}

/** Onboarding / sign-in. Always dark, like the design. */
@Composable
fun OnboardingScreen(onSignedIn: () -> Unit = {}) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val groupConfig by rememberCommunityGroupConfig()
    var loading by remember { mutableStateOf(false) }
    var copiedEmail by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<AuthNotice?>(null) }

    Box(
        Modifier.fillMaxSize().background(Ink).statusBarsPadding().navigationBarsPadding(),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            Modifier.fillMaxSize().widthIn(max = 640.dp)
                .verticalScroll(rememberScrollState()).padding(start = 24.dp, end = 24.dp, top = 24.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp)
        ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            androidx.compose.foundation.Image(painterResource(R.drawable.ic_logo), null, Modifier.size(40.dp))
            Spacer(Modifier.width(10.dp))
            Text("App Testers Community", color = Paper, fontFamily = Bricolage, fontWeight = FontWeight.Bold, fontSize = 18.sp)
        }

        Text(
            buildAnnotatedString {
                append("12 testers.\n14 days.\n")
                withStyle(SpanStyle(color = Lime)) { append("Your app on Play.") }
            },
            color = Paper, fontFamily = Bricolage, fontWeight = FontWeight.ExtraBold, fontSize = 48.sp, lineHeight = 50.sp
        )

        Text(
            "Test other developers' apps, and they test yours. Everyone's daily progress is shown live.",
            color = Color(0xFFCFCCC0), fontSize = 17.sp, lineHeight = 24.sp
        )

        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            listOf(
                "Create a profile & join the shared Community Google Group",
                "Check in on apps you test, once a day for 14 days",
                "Add the shared group email in Play Console & list your app"
            ).forEachIndexed { i, t ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(36.dp).border(1.5.dp, Lime, CircleShape), contentAlignment = Alignment.Center) {
                        Text("${i + 1}", color = Lime, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    }
                    Spacer(Modifier.width(14.dp))
                    Text(t, color = Paper, fontSize = 15.sp, lineHeight = 21.sp)
                }
            }
        }

        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(Color(0xFF1B1B18))
                .border(1.dp, Color(0xFF2F2F2A), RoundedCornerShape(20.dp))
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AtcIcon(AtcIcons.Group, Lime, 18.dp)
                Text("Common Community Google Group", color = Paper, fontWeight = FontWeight.Bold, fontSize = 14.sp)
            }
            Text(
                "Join once to install community apps, and paste ${groupConfig.groupEmail} into your Play Console closed testing group.",
                color = Color(0xFFB9B6AA),
                fontSize = 12.sp,
                lineHeight = 17.sp
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PillButton(
                    text = "Join group",
                    height = 42.dp,
                    container = Lime,
                    content = Ink,
                    modifier = Modifier.weight(1f).testTag("welcome_join_group_button"),
                    onClick = { AppInstallVerifier.openExternalUrl(context, groupConfig.groupUrl) }
                )
                PillButton(
                    text = if (copiedEmail) "Copied ✓" else "Copy email",
                    height = 42.dp,
                    outlined = true,
                    content = Paper,
                    modifier = Modifier.weight(1f).testTag("welcome_copy_group_email_button"),
                    onClick = {
                        copyTextToClipboard(context, "Community Google Group Email", groupConfig.groupEmail)
                        copiedEmail = true
                    }
                )
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            AnimatedVisibility(
                visible = notice != null,
                enter = fadeIn(tween(200)) + expandVertically(tween(220)),
                exit = fadeOut(tween(150)) + shrinkVertically(tween(180))
            ) {
                notice?.let { current ->
                    val isError = current is AuthNotice.Error
                    val bg = if (isError) Color(0x1FF2B8B5) else Color(0xFF1D1D1D)
                    val border = if (isError) Color(0x4DF2B8B5) else Color(0xFF333333)
                    val textColor = if (isError) Color(0xFFF2B8B5) else Color(0xFFCFCCC0)
                    val text = when (current) {
                        is AuthNotice.Info -> current.message
                        is AuthNotice.Error -> current.message
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(bg)
                            .border(1.dp, border, RoundedCornerShape(14.dp))
                            .padding(horizontal = 14.dp, vertical = 10.dp)
                            .testTag("auth_notice_banner")
                    ) {
                        Text(text = text, color = textColor, fontSize = 14.sp, lineHeight = 19.sp)
                    }
                }
            }
            PillButton(
                text = if (loading) "Signing in…" else "Continue with Google",
                enabled = !loading,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("continue_with_google_button"),
                onClick = {
                    scope.launch {
                        loading = true
                        notice = null
                        when (val res = AuthRepository(context).signInWithGoogleStatus(AppConfig.GOOGLE_WEB_CLIENT_ID)) {
                            GoogleSignInResult.Success -> onSignedIn()
                            GoogleSignInResult.Cancelled -> {
                                notice = AuthNotice.Info("Sign-in was cancelled. Tap Continue with Google to try again.")
                            }
                            is GoogleSignInResult.Failure -> {
                                notice = AuthNotice.Error(res.message)
                            }
                        }
                        loading = false
                    }
                }
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable { AppInstallVerifier.openExternalUrl(context, AppConfig.PRIVACY_POLICY_URL) }
                    .padding(horizontal = 8.dp, vertical = 6.dp)
                    .testTag("onboarding_privacy_policy_link"),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = buildAnnotatedString {
                        append("By continuing you agree to our ")
                        withStyle(
                            SpanStyle(
                                color = Lime,
                                fontWeight = FontWeight.SemiBold,
                                textDecoration = TextDecoration.Underline
                            )
                        ) {
                            append("Privacy Policy")
                        }
                        append(".")
                    },
                    color = Color(0xFF9C9889),
                    fontSize = 12.sp,
                    textAlign = TextAlign.Center
                )
            }
        }
        }
    }
}
