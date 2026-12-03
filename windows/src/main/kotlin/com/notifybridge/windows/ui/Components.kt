package com.notifybridge.windows.ui

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Power
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.notifybridge.windows.core.ConnectionState
import com.notifybridge.windows.core.PhoneCall
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

// MARK: - Colors

object NbColors {
    val green = Color(0xFF34C759)
    val orange = Color(0xFFFF9500)
    val red = Color(0xFFFF3B30)
    val blue = Color(0xFF0A84FF)
}

val ConnectionState.tint: Color
    get() = when (this) {
        is ConnectionState.Connected -> NbColors.green
        ConnectionState.Starting, ConnectionState.WaitingForPhone, is ConnectionState.Handshaking -> NbColors.orange
        is ConnectionState.Failed -> NbColors.red
        ConnectionState.Idle -> Color.Gray
    }

// MARK: - Layout helpers

/** A screen: big title, a subtitle, then scrolling content. */
@Composable
fun Screen(
    title: String,
    subtitle: String? = null,
    actions: @Composable () -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(28.dp),
        verticalArrangement = Arrangement.spacedBy(22.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(title, style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
                if (subtitle != null) Text(subtitle, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            actions()
        }
        content()
    }
}

/** The rounded, lightly tinted box used for cards and lists. */
@Composable
fun Panel(modifier: Modifier = Modifier, padding: Int = 18, content: @Composable ColumnScope.() -> Unit) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
    ) {
        Column(Modifier.padding(padding.dp), content = content)
    }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(text, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = modifier)
}

@Composable
fun Secondary(text: String, modifier: Modifier = Modifier, small: Boolean = false, color: Color? = null, maxLines: Int = Int.MAX_VALUE) {
    Text(
        text,
        modifier = modifier,
        style = if (small) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyMedium,
        color = color ?: MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = maxLines,
    )
}

/** Large centred icon, title and description for empty screens. */
@Composable
fun EmptyState(icon: ImageVector, title: String, description: String, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null) {
    Column(
        modifier.fillMaxWidth().padding(vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(icon, null, Modifier.size(44.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Secondary(description)
        action?.invoke()
    }
}

// MARK: - Status

/** A small status dot that pulses while a connection attempt is in progress. */
@Composable
fun ConnectionDot(state: ConnectionState) {
    val alpha = if (state.isInProgress) {
        val transition = rememberInfiniteTransition()
        val value by transition.animateFloat(1f, 0.35f, infiniteRepeatable(tween(800), RepeatMode.Reverse))
        value
    } else 1f
    Box(Modifier.size(8.dp).alpha(alpha).clip(CircleShape).background(state.tint))
}

/**
 * A battery outline filled to `level`, with the percentage. A bolt when
 * charging; a plug when plugged in but not charging (full, or battery protection).
 */
@Composable
fun BatteryGauge(level: Int, charging: Boolean, plugged: Boolean) {
    val fill = when {
        charging -> NbColors.green
        level <= 15 -> NbColors.red
        level <= 25 -> NbColors.orange
        else -> NbColors.green
    }
    val outline = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("$level%", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Box(contentAlignment = Alignment.Center) {
            Canvas(Modifier.width(40.dp).height(18.dp)) {
                val body = Size(size.width - 4.dp.toPx(), size.height)
                drawRoundRect(outline, size = body, cornerRadius = CornerRadius(4.dp.toPx()), style = Stroke(1.5.dp.toPx()))
                val inset = 3.dp.toPx()
                val fullWidth = body.width - inset * 2
                drawRoundRect(
                    fill,
                    topLeft = Offset(inset, inset),
                    size = Size((fullWidth * level.coerceIn(0, 100) / 100f).coerceAtLeast(2f), body.height - inset * 2),
                    cornerRadius = CornerRadius(2.dp.toPx()),
                )
                // The terminal nub.
                drawRoundRect(
                    outline,
                    topLeft = Offset(body.width + 1.dp.toPx(), size.height / 2 - 3.dp.toPx()),
                    size = Size(2.5.dp.toPx(), 6.dp.toPx()),
                    cornerRadius = CornerRadius(1.dp.toPx()),
                )
            }
            if (charging || plugged) {
                Icon(
                    if (charging) Icons.Filled.Bolt else Icons.Filled.Power,
                    contentDescription = if (charging) "Charging" else "Plugged in, not charging",
                    tint = Color.White,
                    modifier = Modifier.size(13.dp).padding(end = 4.dp),
                )
            }
        }
    }
}

/** A capsule label, e.g. the phone's network ("5G"). */
@Composable
fun Badge(text: String) {
    Surface(shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.surfaceVariant) {
        Text(text, Modifier.padding(horizontal = 8.dp, vertical = 3.dp), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
    }
}

// MARK: - Images

/** Decodes PNG/JPEG bytes once. */
@Composable
fun rememberImage(bytes: ByteArray?): ImageBitmap? = remember(bytes) {
    bytes?.let { runCatching { org.jetbrains.skia.Image.makeFromEncoded(it).toComposeImageBitmap() }.getOrNull() }
}

fun loadResourceImage(name: String): ImageBitmap =
    org.jetbrains.skia.Image.makeFromEncoded(
        Thread.currentThread().contextClassLoader.getResourceAsStream(name)!!.use { it.readBytes() }
    ).toComposeImageBitmap()

@Composable
fun CallerAvatar(call: PhoneCall, photo: ByteArray?, size: Int) {
    val image = rememberImage(photo)
    Box(
        Modifier.size(size.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        when {
            image != null -> Image(image, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            !call.name.isNullOrEmpty() -> Text(call.name.first().uppercase(), fontSize = (size * 0.42).sp, fontWeight = FontWeight.Medium)
            else -> Icon(Icons.Filled.Person, null, Modifier.size((size * 0.5).dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Round green/red call button, with a spinner while the phone hasn't answered. */
@Composable
fun CallButton(icon: ImageVector, color: Color, description: String, busy: Boolean, size: Int = 40, onClick: () -> Unit) {
    Box(
        Modifier.size(size.dp).clip(CircleShape).background(color).clickable(enabled = !busy, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (busy) CircularProgressIndicator(Modifier.size(18.dp), color = Color.White, strokeWidth = 2.dp)
        else Icon(icon, description, tint = Color.White, modifier = Modifier.size(20.dp))
    }
}

// MARK: - Formatting

private val timeFormat = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)
private val dateFormat = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)

fun formatTime(epochMs: Long): String = Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()).format(timeFormat)
fun formatDate(epochMs: Long): String = Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()).format(dateFormat)

/** "just now", "5 min ago", "3 hr ago", or a date. */
fun relativeTime(epochMs: Long, now: Long = System.currentTimeMillis()): String {
    val seconds = (now - epochMs) / 1000
    return when {
        seconds < 60 -> "just now"
        seconds < 3600 -> "${seconds / 60} min ago"
        seconds < 86_400 -> "${seconds / 3600} hr ago"
        seconds < 7 * 86_400 -> "${seconds / 86_400} d ago"
        else -> formatDate(epochMs)
    }
}

fun formatDuration(seconds: Long): String = "%d:%02d".format(seconds / 60, seconds % 60)

@Composable
fun HSpacer(width: Int) = Spacer(Modifier.width(width.dp))
