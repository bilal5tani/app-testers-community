package com.apptesters.ui.screens

import android.os.Build
import android.util.Patterns
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.apptesters.data.AuthRepository
import com.apptesters.data.repository.ProfileRepository
import com.apptesters.domain.userMessage
import com.apptesters.ui.components.*
import com.apptesters.ui.theme.Atc
import com.apptesters.ui.theme.Bricolage
import com.apptesters.ui.theme.Lime
import kotlinx.coroutines.launch

private val USERNAME_REGEX = Regex("^[a-z0-9._]{3,20}$")

/**
 * firstRun = true: shown right after the first sign-in. Username is required and
 * there is no back button; onSaved is called once the profile is saved.
 */
@Composable
fun EditProfileScreen(
    onBack: () -> Unit = {},
    firstRun: Boolean = false,
    onSaved: () -> Unit = {}
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    var username by remember { mutableStateOf("") }
    var displayName by remember { mutableStateOf("") }
    var bio by remember { mutableStateOf("") }
    var playEmail by remember { mutableStateOf("") }
    var deviceModel by remember { mutableStateOf("") }
    var androidVersion by remember { mutableStateOf("") }
    var isLoading by remember { mutableStateOf(false) }
    var loaded by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        val result = ProfileRepository().getProfile()
        result.getOrNull()?.let { data ->
            username = data.profile.username ?: ""
            displayName = data.profile.displayName
            bio = data.profile.bio ?: ""
            playEmail = data.private?.playEmail ?: ""
            deviceModel = data.private?.deviceModel ?: ""
            androidVersion = data.private?.androidVersion ?: ""
        }
        if (result.isFailure) errorMessage = result.exceptionOrNull()?.userMessage()
        if (playEmail.isBlank()) {
            playEmail = AuthRepository(context).currentUser?.email.orEmpty()
        }
        if (deviceModel.isBlank()) deviceModel = Build.MODEL ?: ""
        if (androidVersion.isBlank()) androidVersion = Build.VERSION.RELEASE ?: ""
        loaded = true
    }

    val usernameClean = username.trim().lowercase()
    val usernameValid = USERNAME_REGEX.matches(usernameClean)
    val emailClean = playEmail.trim()
    val emailValid = emailClean.isEmpty() || Patterns.EMAIL_ADDRESS.matcher(emailClean).matches()
    val missingHint = buildList {
        if (displayName.isBlank()) add("Display name")
        if (!usernameValid && (firstRun || usernameClean.isNotEmpty())) add("valid username (3-20 chars)")
        if (!emailValid) add("valid Play email")
    }
    val canSave = loaded && !isLoading && missingHint.isEmpty()

    val c = Atc.colors
    Column(
        Modifier.fillMaxSize().background(c.bg).imePadding(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        if (firstRun) Box(Modifier.statusBarsPadding().height(12.dp)) else AtcTopBar(onBack = onBack) {}
        Column(
            Modifier.weight(1f).fillMaxWidth().widthIn(max = 640.dp)
                .verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            if (firstRun) {
                Box(
                    Modifier.clip(CircleShape).background(Lime).padding(horizontal = 12.dp, vertical = 5.dp)
                ) {
                    Text("Step 1 of 2 · Your profile", color = c.onAccent, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                }
            }
            Text(
                if (firstRun) "Set up your profile" else "Edit profile", color = c.ink,
                fontFamily = Bricolage, fontWeight = FontWeight.ExtraBold, fontSize = 26.sp,
                modifier = Modifier.padding(start = if (firstRun) 0.dp else 4.dp)
            )
            if (firstRun) Text("Choose a username and confirm your Play Store Gmail. Next, you'll join the shared Community Google Group.", color = c.muted, fontSize = 14.sp)
            Row(verticalAlignment = Alignment.CenterVertically) {
                InitialsCircle(displayName.ifBlank { "?" }, 80.dp)
            }
            AtcTextField(
                "Display name", displayName, { if (it.length <= 40) displayName = it }, "Your name",
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text, imeAction = ImeAction.Next)
            )
            AtcTextField(
                "Username", username,
                { username = it.lowercase().filter { ch -> ch.isLetterOrDigit() || ch == '.' || ch == '_' }.take(20) },
                "username",
                helper = if (username.isNotEmpty() && !usernameValid) "3-20 characters: a-z, 0-9, dot, underscore" else "Shown to other testers and developers.",
                error = username.isNotEmpty() && !usernameValid,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Next)
            )
            AtcTextField(
                "Play account email", playEmail, { playEmail = it }, "your Gmail address",
                helper = if (!emailValid) "Enter a valid email address (used for Google Play closed test groups)."
                else "Used to add you to Google Groups for closed tests. Only shared when you join a test.",
                error = !emailValid,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next)
            )
            AtcTextField(
                "Test device", deviceModel, { deviceModel = it }, "your phone model",
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text, imeAction = ImeAction.Next)
            )
            AtcTextField(
                "Android version", androidVersion, { androidVersion = it }, "e.g. 14",
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text, imeAction = ImeAction.Next)
            )
            AtcTextField(
                "Bio", bio, { if (it.length <= 160) bio = it }, "What do you build?",
                helper = "${bio.length}/160", singleLine = false, minLines = 3,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text, imeAction = ImeAction.Done)
            )
            errorMessage?.let { Text(it, color = c.danger, fontSize = 14.sp) }
        }
        Column(
            Modifier.fillMaxWidth().widthIn(max = 640.dp).background(c.bg).navigationBarsPadding()
                .padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (loaded && missingHint.isNotEmpty() && !isLoading) {
                Text(
                    "Check: ${missingHint.joinToString(", ")}",
                    color = c.muted, fontSize = 12.sp, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth()
                )
            }
            PillButton(
                if (isLoading) "Saving…" else if (firstRun) "Continue" else "Save changes",
                onClick = {
                    coroutineScope.launch {
                        isLoading = true
                        errorMessage = null
                        val res = ProfileRepository().updateProfile(
                            username = usernameClean.ifEmpty { null },
                            displayName = displayName.trim(),
                            bio = bio.trim(),
                            playEmail = emailClean.ifEmpty { null },
                            deviceModel = deviceModel.trim().ifEmpty { null },
                            androidVersion = androidVersion.trim().ifEmpty { null }
                        )
                        isLoading = false
                        if (res.isSuccess) onSaved() else errorMessage = res.exceptionOrNull()?.userMessage() ?: "Update failed"
                    }
                },
                modifier = Modifier.fillMaxWidth(), height = 54.dp,
                container = if (c.isDark) c.accent else c.ink, content = if (c.isDark) c.onAccent else c.accent,
                enabled = canSave
            )
        }
    }
}
