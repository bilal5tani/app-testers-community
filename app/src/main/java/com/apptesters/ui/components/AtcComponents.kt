package com.apptesters.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.Icon
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector.Builder
import com.apptesters.ui.theme.*

// ---------- Icons (24x24 stroke icons from the design) ----------
private fun strokeIcon(name: String, block: androidx.compose.ui.graphics.vector.PathBuilder.() -> Unit): ImageVector =
    Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
        path(
            fill = null, stroke = SolidColor(Color.Black), strokeLineWidth = 2f,
            strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round, pathBuilder = block
        )
    }.build()

object AtcIcons {
    val Home = strokeIcon("home") {
        moveTo(3f, 11f); lineTo(12f, 3f); lineTo(21f, 11f); verticalLineTo(20f)
        arcTo(1f, 1f, 0f, false, true, 20f, 21f); horizontalLineTo(15f); verticalLineTo(15f); horizontalLineTo(9f)
        verticalLineTo(21f); horizontalLineTo(4f); arcTo(1f, 1f, 0f, false, true, 3f, 20f); close()
    }
    val Compass = strokeIcon("compass") {
        moveTo(21f, 12f); arcTo(9f, 9f, 0f, true, true, 3f, 12f); arcTo(9f, 9f, 0f, true, true, 21f, 12f); close()
        moveTo(15.5f, 8.5f); lineTo(13.5f, 13.5f); lineTo(8.5f, 15.5f); lineTo(10.5f, 10.5f); close()
    }
    val Plus = strokeIcon("plus") { moveTo(12f, 5f); verticalLineTo(19f); moveTo(5f, 12f); horizontalLineTo(19f) }
    val Person = strokeIcon("person") {
        moveTo(16f, 8f); arcTo(4f, 4f, 0f, true, true, 8f, 8f); arcTo(4f, 4f, 0f, true, true, 16f, 8f); close()
        moveTo(4f, 21f); curveTo(4f, 17f, 8f, 15f, 12f, 15f); curveTo(16f, 15f, 20f, 17f, 20f, 21f)
    }
    val Bell = strokeIcon("bell") {
        moveTo(6f, 8f); arcTo(6f, 6f, 0f, false, true, 18f, 8f); curveTo(18f, 15f, 21f, 16f, 21f, 16f)
        horizontalLineTo(3f); curveTo(3f, 16f, 6f, 15f, 6f, 8f)
        moveTo(10.3f, 21f); arcTo(1.9f, 1.9f, 0f, false, false, 13.7f, 21f)
    }
    val Arrow = strokeIcon("arrow") {
        moveTo(5f, 12f); horizontalLineTo(19f); moveTo(13f, 6f); lineTo(19f, 12f); lineTo(13f, 18f)
    }
    val Chevron = strokeIcon("chevron") { moveTo(9f, 6f); lineTo(15f, 12f); lineTo(9f, 18f) }
    val Back = strokeIcon("back") { moveTo(15f, 6f); lineTo(9f, 12f); lineTo(15f, 18f) }
    val Search = strokeIcon("search") {
        moveTo(18f, 11f); arcTo(7f, 7f, 0f, true, true, 4f, 11f); arcTo(7f, 7f, 0f, true, true, 18f, 11f); close()
        moveTo(20f, 20f); lineTo(16f, 16f)
    }
    val More = strokeIcon("more") {
        moveTo(12f, 5f); lineTo(12f, 5.01f); moveTo(12f, 12f); lineTo(12f, 12.01f); moveTo(12f, 19f); lineTo(12f, 19.01f)
    }
    val Warn = strokeIcon("warn") { moveTo(12f, 7f); verticalLineTo(13f); moveTo(12f, 17f); lineTo(12f, 17.01f) }
    val Sliders = strokeIcon("sliders") {
        moveTo(4f, 6f); horizontalLineTo(12f); moveTo(16f, 6f); horizontalLineTo(20f)
        moveTo(4f, 12f); horizontalLineTo(6f); moveTo(10f, 12f); horizontalLineTo(20f)
        moveTo(4f, 18f); horizontalLineTo(14f); moveTo(18f, 18f); horizontalLineTo(20f)
        moveTo(14f, 6f); lineTo(14f, 6.01f); moveTo(8f, 12f); lineTo(8f, 12.01f); moveTo(16f, 18f); lineTo(16f, 18.01f)
    }
    val User = strokeIcon("user") {
        moveTo(4f, 21f); curveTo(4f, 17f, 8f, 15f, 12f, 15f); curveTo(16f, 15f, 20f, 17f, 20f, 21f)
        moveTo(16f, 8f); arcTo(4f, 4f, 0f, true, true, 8f, 8f); arcTo(4f, 4f, 0f, true, true, 16f, 8f); close()
    }
    val Lock = strokeIcon("lock") {
        moveTo(6f, 11f); horizontalLineTo(18f); verticalLineTo(20f); horizontalLineTo(6f); close()
        moveTo(8f, 11f); verticalLineTo(8f); arcTo(4f, 4f, 0f, false, true, 16f, 8f); verticalLineTo(11f)
    }
    val Sun = strokeIcon("sun") {
        moveTo(16f, 12f); arcTo(4f, 4f, 0f, true, true, 8f, 12f); arcTo(4f, 4f, 0f, true, true, 16f, 12f); close()
        moveTo(12f, 3f); verticalLineTo(5f); moveTo(12f, 19f); verticalLineTo(21f); moveTo(3f, 12f); horizontalLineTo(5f); moveTo(19f, 12f); horizontalLineTo(21f)
    }
    val Check = strokeIcon("check") { moveTo(5f, 12f); lineTo(10f, 17f); lineTo(19f, 7f) }
    val ExternalLink = strokeIcon("external_link") {
        moveTo(14f, 5f); horizontalLineTo(19f); verticalLineTo(10f)
        moveTo(10f, 14f); lineTo(19f, 5f)
        moveTo(19f, 14f); verticalLineTo(18f); arcTo(2f, 2f, 0f, false, true, 17f, 20f)
        horizontalLineTo(6f); arcTo(2f, 2f, 0f, false, true, 4f, 18f); verticalLineTo(7f)
        arcTo(2f, 2f, 0f, false, true, 6f, 5f); horizontalLineTo(10f)
    }
    val PlayStore = strokeIcon("play_store") {
        moveTo(7f, 4.8f); lineTo(18.5f, 11.4f); arcTo(0.7f, 0.7f, 0f, false, true, 18.5f, 12.6f)
        lineTo(7f, 19.2f); arcTo(0.8f, 0.8f, 0f, false, true, 5.8f, 18.5f)
        verticalLineTo(5.5f); arcTo(0.8f, 0.8f, 0f, false, true, 7f, 4.8f); close()
    }
    val Feedback = strokeIcon("feedback") {
        moveTo(4f, 6f); arcTo(2f, 2f, 0f, false, true, 6f, 4f); horizontalLineTo(18f)
        arcTo(2f, 2f, 0f, false, true, 20f, 6f); verticalLineTo(14f)
        arcTo(2f, 2f, 0f, false, true, 18f, 16f); horizontalLineTo(9f)
        lineTo(5f, 20f); verticalLineTo(16f); horizontalLineTo(6f)
        arcTo(2f, 2f, 0f, false, true, 4f, 14f); close()
        moveTo(8f, 9f); horizontalLineTo(16f)
        moveTo(8f, 12.5f); horizontalLineTo(13f)
    }
    val Leave = strokeIcon("leave") {
        moveTo(9f, 21f); horizontalLineTo(5f); arcTo(2f, 2f, 0f, false, true, 3f, 19f)
        verticalLineTo(5f); arcTo(2f, 2f, 0f, false, true, 5f, 3f); horizontalLineTo(9f)
        moveTo(16f, 17f); lineTo(21f, 12f); lineTo(16f, 7f)
        moveTo(21f, 12f); horizontalLineTo(9f)
    }
    val Group = strokeIcon("group") {
        moveTo(16f, 21f); verticalLineTo(19f); arcTo(4f, 4f, 0f, false, false, 12f, 15f)
        horizontalLineTo(6f); arcTo(4f, 4f, 0f, false, false, 2f, 19f); verticalLineTo(21f)
        moveTo(13f, 7f); arcTo(4f, 4f, 0f, true, true, 5f, 7f); arcTo(4f, 4f, 0f, true, true, 13f, 7f); close()
        moveTo(22f, 21f); verticalLineTo(19f); arcTo(4f, 4f, 0f, false, false, 19f, 15.13f)
        moveTo(16f, 3.13f); arcTo(4f, 4f, 0f, false, true, 16f, 10.87f)
    }
    val Close = strokeIcon("close") {
        moveTo(18f, 6f); lineTo(6f, 18f)
        moveTo(6f, 6f); lineTo(18f, 18f)
    }
    val Edit = strokeIcon("edit") {
        moveTo(12f, 20f); horizontalLineTo(21f)
        moveTo(16.5f, 3.5f); arcTo(2.12f, 2.12f, 0f, false, true, 19.5f, 6.5f)
        lineTo(7f, 19f); lineTo(3f, 20f); lineTo(4f, 16f); close()
    }
    val Pause = strokeIcon("pause") {
        moveTo(8f, 5f); verticalLineTo(19f)
        moveTo(16f, 5f); verticalLineTo(19f)
    }
    val Play = strokeIcon("play") {
        moveTo(7f, 5f); lineTo(19f, 12f); lineTo(7f, 19f); close()
    }
    val ShieldCheck = strokeIcon("shield_check") {
        moveTo(12f, 3f); lineTo(20f, 6.5f); verticalLineTo(12f)
        curveTo(20f, 16.5f, 16.5f, 19.8f, 12f, 21f)
        curveTo(7.5f, 19.8f, 4f, 16.5f, 4f, 12f)
        verticalLineTo(6.5f); close()
        moveTo(9f, 12f); lineTo(11.2f, 14.2f); lineTo(15.5f, 9.8f)
    }
    val Trophy = strokeIcon("trophy") {
        moveTo(8f, 4f); horizontalLineTo(16f); verticalLineTo(11f)
        curveTo(16f, 13.5f, 14.2f, 15.5f, 12f, 15.5f)
        curveTo(9.8f, 15.5f, 8f, 13.5f, 8f, 11f); close()
        moveTo(8f, 6f); horizontalLineTo(5f); verticalLineTo(8.5f)
        curveTo(5f, 10.2f, 6.3f, 11.5f, 8f, 11.5f)
        moveTo(16f, 6f); horizontalLineTo(19f); verticalLineTo(8.5f)
        curveTo(19f, 10.2f, 17.7f, 11.5f, 16f, 11.5f)
        moveTo(12f, 15.5f); verticalLineTo(20f)
        moveTo(8f, 20f); horizontalLineTo(16f)
    }
    val Flame = strokeIcon("flame") {
        moveTo(12f, 3f)
        curveTo(15.5f, 6.5f, 18f, 9.5f, 18f, 13.2f)
        curveTo(18f, 16.8f, 15.3f, 19.8f, 12f, 20f)
        curveTo(8.7f, 19.8f, 6f, 16.8f, 6f, 13.2f)
        curveTo(6f, 10.6f, 7.5f, 8.2f, 9.2f, 6.5f)
        curveTo(9.2f, 8.5f, 10.5f, 9.6f, 11.2f, 9.8f)
        curveTo(11f, 7.4f, 11.5f, 5f, 12f, 3f); close()
    }
    val Swap = strokeIcon("swap") {
        moveTo(4f, 8f); horizontalLineTo(20f)
        moveTo(16f, 4f); lineTo(20f, 8f); lineTo(16f, 12f)
        moveTo(20f, 16f); horizontalLineTo(4f)
        moveTo(8f, 12f); lineTo(4f, 16f); lineTo(8f, 20f)
    }
    val Share = strokeIcon("share") {
        moveTo(20.5f, 5f); arcTo(2.5f, 2.5f, 0f, true, true, 15.5f, 5f); arcTo(2.5f, 2.5f, 0f, true, true, 20.5f, 5f); close()
        moveTo(8.5f, 12f); arcTo(2.5f, 2.5f, 0f, true, true, 3.5f, 12f); arcTo(2.5f, 2.5f, 0f, true, true, 8.5f, 12f); close()
        moveTo(20.5f, 19f); arcTo(2.5f, 2.5f, 0f, true, true, 15.5f, 19f); arcTo(2.5f, 2.5f, 0f, true, true, 20.5f, 19f); close()
        moveTo(8.2f, 10.7f); lineTo(15.8f, 6.3f)
        moveTo(8.2f, 13.3f); lineTo(15.8f, 17.7f)
    }
    val Copy = strokeIcon("copy") {
        moveTo(9f, 11f); arcTo(2f, 2f, 0f, false, true, 11f, 9f); horizontalLineTo(18f)
        arcTo(2f, 2f, 0f, false, true, 20f, 11f); verticalLineTo(18f)
        arcTo(2f, 2f, 0f, false, true, 18f, 20f); horizontalLineTo(11f)
        arcTo(2f, 2f, 0f, false, true, 9f, 18f); close()
        moveTo(5f, 15f); arcTo(2f, 2f, 0f, false, true, 4f, 13f); verticalLineTo(6f)
        arcTo(2f, 2f, 0f, false, true, 6f, 4f); horizontalLineTo(13f)
        arcTo(2f, 2f, 0f, false, true, 15f, 5f)
    }
}

@Composable
fun AtcIcon(
    icon: ImageVector,
    tint: Color,
    size: Dp = 22.dp,
    modifier: Modifier = Modifier,
    contentDescription: String? = null
) {
    Icon(icon, contentDescription = contentDescription, tint = tint, modifier = modifier.size(size))
}

// ---------- Text helpers ----------
@Composable
fun SectionHeader(title: String, trailing: String? = null, onTrailingClick: (() -> Unit)? = null) {
    val c = Atc.colors
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        Text(
            title,
            style = androidx.compose.material3.MaterialTheme.typography.titleLarge,
            color = c.ink,
            maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false)
        )
        if (trailing != null) {
            Spacer(Modifier.width(8.dp))
            val m = if (onTrailingClick != null) {
                Modifier
                    .clip(CircleShape)
                    .clickable { onTrailingClick() }
                    .padding(horizontal = 8.dp, vertical = 6.dp)
            } else Modifier
            Text(
                trailing, modifier = m, color = if (onTrailingClick != null) c.ink else c.muted,
                fontSize = if (onTrailingClick != null) 14.sp else 13.sp,
                fontWeight = if (onTrailingClick != null) FontWeight.Bold else FontWeight.Medium,
                maxLines = 1
            )
        }
    }
}

// ---------- Cards / avatars ----------
@Composable
fun AtcCard(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    val c = Atc.colors
    val borderColor = if (c.isDark) c.line.copy(alpha = 0.65f) else c.divider
    val shape = RoundedCornerShape(22.dp)
    val base = modifier
        .fillMaxWidth()
        .clip(shape)
        .background(c.surface)
        .border(1.dp, borderColor, shape)
    Column(if (onClick != null) base.clickable { onClick() } else base, content = content)
}

fun tintFor(key: String): Color = AvatarTints[(key.hashCode().and(0x7fffffff)) % AvatarTints.size]

@Composable
fun LetterAvatar(name: String, size: Dp = 44.dp, corner: Dp = 13.dp, fontSize: Int = 18) {
    Box(
        Modifier.size(size).clip(RoundedCornerShape(corner)).background(tintFor(name)),
        contentAlignment = Alignment.Center
    ) {
        Text(
            name.trim().take(1).uppercase(), color = Color(0xFF121212),
            fontFamily = Bricolage, fontWeight = FontWeight.ExtraBold, fontSize = fontSize.sp
        )
    }
}

@Composable
fun InitialsCircle(name: String, size: Dp = 44.dp) {
    val c = Atc.colors
    val initials = name.trim().split(" ", ".", "_").filter { it.isNotBlank() }.take(2).joinToString("") { it.take(1) }.uppercase().ifEmpty { "?" }
    Box(Modifier.size(size).clip(CircleShape).background(if (c.isDark) c.accent else Color(0xFF121212)), contentAlignment = Alignment.Center) {
        Text(initials, color = if (c.isDark) Color(0xFF121212) else Lime, fontFamily = Bricolage, fontWeight = FontWeight.ExtraBold, fontSize = (size.value * 0.36f).sp)
    }
}

// ---------- Buttons ----------
@Composable
fun PillButton(
    text: String, onClick: () -> Unit, modifier: Modifier = Modifier, height: Dp = 56.dp,
    container: Color = Atc.colors.accent, content: Color = Atc.colors.onAccent,
    enabled: Boolean = true, outlined: Boolean = false,
    leadingIcon: ImageVector? = null, trailingIcon: ImageVector? = null,
) {
    val c = Atc.colors
    val bg = if (outlined) Color.Transparent else if (enabled) container else c.track
    val fg = if (enabled) content else c.muted
    Row(
        modifier.heightIn(min = height).clip(CircleShape).background(bg)
            .then(if (outlined) Modifier.border(BorderStroke(1.5.dp, if (enabled) c.line else c.divider), CircleShape) else Modifier)
            .clickable(enabled = enabled) { onClick() }.padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center
    ) {
        if (leadingIcon != null) { AtcIcon(leadingIcon, fg, 18.dp); Spacer(Modifier.width(8.dp)) }
        Text(
            text,
            color = fg,
            fontWeight = FontWeight.Bold,
            fontSize = 15.sp,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
        )
        if (trailingIcon != null) { Spacer(Modifier.width(8.dp)); AtcIcon(trailingIcon, fg, 18.dp) }
    }
}

@Composable
fun CircleIconButton(
    icon: ImageVector,
    onClick: () -> Unit,
    badge: Boolean = false,
    modifier: Modifier = Modifier,
    contentDescription: String? = null
) {
    val c = Atc.colors
    Box(modifier, contentAlignment = Alignment.TopEnd) {
        Box(
            Modifier.size(48.dp).clip(CircleShape).background(if (c.isDark) c.surfaceAlt else c.surface)
                .border(1.dp, if (c.isDark) c.line else c.divider, CircleShape).clickable { onClick() },
            contentAlignment = Alignment.Center
        ) { AtcIcon(icon, c.ink, contentDescription = contentDescription) }
        if (badge) Box(Modifier.size(11.dp).clip(CircleShape).background(Lime).border(2.dp, c.bg, CircleShape))
    }
}

@Composable
fun DashedButton(text: String, icon: ImageVector? = null, onClick: () -> Unit) {
    val c = Atc.colors
    Row(
        Modifier.fillMaxWidth().height(56.dp).clip(RoundedCornerShape(22.dp)).clickable { onClick() }
            .drawBehind {
                drawRoundRect(
                    c.dashed, cornerRadius = CornerRadius(22.dp.toPx()),
                    style = Stroke(2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(14f, 10f)))
                )
            },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center
    ) {
        if (icon != null) { AtcIcon(icon, c.ink, 20.dp); Spacer(Modifier.width(8.dp)) }
        Text(text, color = c.ink, fontWeight = FontWeight.Bold, fontSize = 15.sp)
    }
}

// ---------- Progress ----------
/** N-segment bar (14 days). */
@Composable
fun SegmentBar(done: Int, total: Int = 14, on: Color, off: Color, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        repeat(total) { i ->
            Box(Modifier.weight(1f).height(10.dp).clip(RoundedCornerShape(5.dp)).background(if (i < done) on else off))
        }
    }
}

@Composable
fun ThinBar(fraction: Float, modifier: Modifier = Modifier) {
    val c = Atc.colors
    val fill = if (c.isDark) c.accent else Color(0xFF121212)
    Box(modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)).background(c.track)) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(fraction.coerceIn(0f, 1f)).clip(RoundedCornerShape(3.dp)).background(fill))
    }
}

// ---------- Bottom nav ----------
data class NavItem(
    val label: String,
    val icon: ImageVector,
    val badge: Boolean = false,
    val badgeColor: Color? = null
)

@Composable
fun AtcBottomBar(items: List<NavItem>, selectedIndex: Int, onSelect: (Int) -> Unit) {
    val c = Atc.colors
    Column(Modifier.background(c.navBg).navigationBarsPadding()) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(c.navBorder))
        Row(
            Modifier
                .fillMaxWidth()
                .height(68.dp)
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            items.forEachIndexed { i, item ->
                val sel = i == selectedIndex
                Column(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(16.dp))
                        .clickable { onSelect(i) },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Box(contentAlignment = Alignment.TopEnd) {
                        Box(
                            Modifier
                                .width(50.dp)
                                .height(28.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(if (sel) c.navPillBg else Color.Transparent),
                            contentAlignment = Alignment.Center
                        ) {
                            AtcIcon(
                                icon = item.icon,
                                tint = if (sel) c.navPillIcon else c.muted,
                                size = 21.dp,
                                contentDescription = item.label
                            )
                        }
                        if (item.badge) {
                            Box(
                                Modifier
                                    .padding(top = 1.dp, end = 6.dp)
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(item.badgeColor ?: Lime)
                                    .border(1.5.dp, c.navBg, CircleShape)
                            )
                        }
                    }
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = item.label,
                        fontSize = 11.sp,
                        fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium,
                        color = if (sel) c.ink else c.muted,
                        maxLines = 1,
                        softWrap = false,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

// ---------- Online presence status ----------
fun formatLastSeen(lastSeenAt: String?, isOnline: Boolean, activeToday: Boolean = false): String {
    if (isOnline) return "Online now"
    if (!lastSeenAt.isNullOrBlank()) {
        val instant = runCatching { java.time.OffsetDateTime.parse(lastSeenAt).toInstant() }.getOrNull()
            ?: runCatching { java.time.Instant.parse(lastSeenAt) }.getOrNull()
        if (instant != null) {
            val now = java.time.Instant.now()
            val mins = java.time.Duration.between(instant, now).toMinutes().coerceAtLeast(0)
            val zone = java.time.ZoneId.systemDefault()
            val zonedThen = instant.atZone(zone)
            val zonedNow = now.atZone(zone)
            val localDateThen = zonedThen.toLocalDate()
            val localDateNow = zonedNow.toLocalDate()
            val timeStr = zonedThen.format(java.time.format.DateTimeFormatter.ofPattern("h:mm a"))
            return when {
                mins < 5 -> "Online now"
                mins < 60 -> "Last active ${mins}m ago"
                localDateThen == localDateNow -> "Last active ${mins / 60}h ago · $timeStr"
                localDateThen == localDateNow.minusDays(1) -> "Last active Yesterday · $timeStr"
                else -> {
                    val dateStr = zonedThen.format(java.time.format.DateTimeFormatter.ofPattern("MMM d, h:mm a"))
                    "Last active $dateStr"
                }
            }
        }
    }
    return if (activeToday) "Active today" else "Not active recently"
}

@Composable
fun OnlineDot(isOnline: Boolean, activeToday: Boolean = false, size: Dp = 8.dp, modifier: Modifier = Modifier) {
    val c = Atc.colors
    val dotColor = when {
        isOnline -> Color(0xFF22C55E)
        activeToday -> if (c.isDark) Lime else Color(0xFFCA8A04)
        else -> c.muted.copy(alpha = 0.5f)
    }
    Box(modifier.size(size).clip(CircleShape).background(dotColor))
}

@Composable
fun OnlineStatusBadge(
    isOnline: Boolean,
    lastSeenAt: String?,
    activeToday: Boolean = false,
    modifier: Modifier = Modifier
) {
    val c = Atc.colors
    val label = formatLastSeen(lastSeenAt, isOnline, activeToday)
    val onlineNow = isOnline || label == "Online now"
    val recent = !onlineNow && (activeToday || label.contains("m ago") || label.contains("h ago") || label.contains("Yesterday"))
    val bg = when {
        onlineNow -> if (c.isDark) Color(0xFF22C55E).copy(alpha = 0.2f) else Color(0xFFDCFCE7)
        recent -> if (c.isDark) Lime.copy(alpha = 0.16f) else Color(0xFFFEF9C3)
        else -> c.surfaceAlt
    }
    val fg = when {
        onlineNow -> if (c.isDark) Color(0xFF4ADE80) else Color(0xFF15803D)
        recent -> if (c.isDark) Lime else Color(0xFF854D0E)
        else -> c.muted
    }
    Row(
        modifier
            .clip(CircleShape)
            .background(bg)
            .padding(horizontal = 8.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        OnlineDot(isOnline = onlineNow, activeToday = recent, size = 7.dp)
        Text(
            label,
            color = fg,
            fontWeight = FontWeight.Bold,
            fontSize = 11.sp,
            maxLines = 1,
            softWrap = false,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
        )
    }
}

@Composable
fun OnlineFilterPill(
    label: String,
    selected: Boolean,
    showOnlineDot: Boolean = true,
    leadingIcon: ImageVector? = null,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val c = Atc.colors
    val bg = if (selected) (if (c.isDark) c.accent else c.ink) else c.surface
    val fg = if (selected) (if (c.isDark) c.onAccent else c.accent) else c.ink
    val border = if (selected) bg else c.line
    Row(
        modifier
            .heightIn(min = 48.dp)
            .clip(CircleShape)
            .background(bg)
            .border(1.5.dp, border, CircleShape)
            .clickable { onClick() }
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        if (showOnlineDot) {
            Box(
                Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(Color(0xFF22C55E))
            )
        } else if (leadingIcon != null) {
            AtcIcon(leadingIcon, fg, 15.dp)
        }
        Text(
            label,
            color = fg,
            fontWeight = FontWeight.Bold,
            fontSize = 13.sp,
            maxLines = 1,
            softWrap = false
        )
    }
}

