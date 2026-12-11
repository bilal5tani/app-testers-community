package com.apptesters.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.apptesters.ui.components.AtcIcon
import com.apptesters.ui.components.AtcIcons
import com.apptesters.ui.components.LetterAvatar
import com.apptesters.ui.components.PillButton
import com.apptesters.ui.theme.Atc
import com.apptesters.ui.theme.Bricolage

@Composable
fun LoadingBox(modifier: Modifier = Modifier, message: String? = null) {
    val c = Atc.colors
    Column(
        modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        CircularProgressIndicator(color = if (c.isDark) c.accent else c.ink, strokeWidth = 3.dp)
        if (!message.isNullOrBlank()) {
            Spacer(Modifier.height(12.dp))
            Text(message, color = c.muted, fontSize = 13.sp, textAlign = TextAlign.Center)
        }
    }
}

@Composable
fun ErrorBox(message: String, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    val c = Atc.colors
    Column(
        modifier.fillMaxSize().padding(28.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            Modifier.size(56.dp).clip(CircleShape).background(c.danger.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center
        ) {
            AtcIcon(AtcIcons.Warn, c.danger, 26.dp)
        }
        Spacer(Modifier.height(14.dp))
        Text(
            "Could not load",
            color = c.ink,
            fontFamily = Bricolage,
            fontWeight = FontWeight.Bold,
            fontSize = 18.sp,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(6.dp))
        Text(
            message,
            textAlign = TextAlign.Center,
            color = c.muted,
            fontSize = 14.sp,
            lineHeight = 20.sp,
            modifier = Modifier.widthIn(max = 320.dp)
        )
        Spacer(Modifier.height(18.dp))
        PillButton(
            text = "Try again",
            onClick = onRetry,
            height = 48.dp,
            container = if (c.isDark) c.accent else c.ink,
            content = if (c.isDark) c.onAccent else c.accent
        )
    }
}

@Composable
fun EmptyBox(
    text: String,
    modifier: Modifier = Modifier,
    title: String = "Nothing here yet",
    icon: ImageVector = AtcIcons.Compass,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null
) {
    val c = Atc.colors
    Column(
        modifier.fillMaxSize().padding(28.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            Modifier.size(56.dp).clip(CircleShape).background(c.surfaceAlt),
            contentAlignment = Alignment.Center
        ) {
            AtcIcon(icon, c.muted, 26.dp)
        }
        Spacer(Modifier.height(14.dp))
        Text(
            title,
            color = c.ink,
            fontFamily = Bricolage,
            fontWeight = FontWeight.Bold,
            fontSize = 18.sp,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text,
            textAlign = TextAlign.Center,
            color = c.muted,
            fontSize = 14.sp,
            lineHeight = 20.sp,
            modifier = Modifier.widthIn(max = 320.dp)
        )
        if (actionLabel != null && onAction != null) {
            Spacer(Modifier.height(18.dp))
            PillButton(
                text = actionLabel,
                onClick = onAction,
                height = 48.dp,
                outlined = true,
                content = c.ink
            )
        }
    }
}

/** App icon from a URL, or a pastel letter tile when there is none. */
@Composable
fun AppIcon(url: String?, name: String, size: Dp = 48.dp) {
    if (!url.isNullOrBlank()) {
        AsyncImage(
            model = url, contentDescription = name, contentScale = ContentScale.Crop,
            modifier = Modifier.size(size).clip(RoundedCornerShape(size * 0.3f))
        )
    } else {
        LetterAvatar(name, size, size * 0.3f, (size.value * 0.42f).toInt())
    }
}

fun shortTime(iso: String): String = iso.take(16).replace('T', ' ')
