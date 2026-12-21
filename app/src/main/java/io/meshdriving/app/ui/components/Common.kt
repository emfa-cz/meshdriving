package io.meshdriving.app.ui.components

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.meshdriving.app.core.Fmt
import io.meshdriving.app.protocol.AdvType
import io.meshdriving.app.ui.theme.Pal
import io.meshdriving.app.ui.theme.T

fun snrColor(snr: Double?): Color = when {
    snr == null || snr.isNaN() -> Pal.Dim
    snr >= 5.0 -> Pal.Good
    snr >= -5.0 -> Pal.Accent
    else -> Pal.Poor
}

fun rssiColor(rssi: Int?): Color = when {
    rssi == null -> Pal.Dim
    rssi >= -90 -> Pal.Good
    rssi >= -105 -> Pal.Accent
    else -> Pal.Poor
}

fun typeColor(type: Int): Color = when (type) {
    AdvType.REPEATER -> Pal.Accent
    AdvType.ROOM -> Pal.Info
    AdvType.CHAT -> Pal.Good
    AdvType.SENSOR -> Pal.Violet
    else -> Pal.Dim
}

@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier, color: Color = Pal.Muted) {
    Text(text.uppercase(), modifier = modifier, style = T.Label, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
fun Panel(
    modifier: Modifier = Modifier,
    padding: Dp = 16.dp,
    onClick: (() -> Unit)? = null,
    color: Color = Pal.Surface,
    borderColor: Color = Pal.Outline,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(14.dp)
    Column(
        modifier = modifier
            .clip(shape)
            .background(color)
            .border(1.dp, borderColor, shape)
            .then(if (onClick != null) Modifier.clickable { onClick() } else Modifier)
            .padding(padding),
        content = content,
    )
}

@Composable
fun Pill(
    text: String,
    color: Color,
    modifier: Modifier = Modifier,
    filled: Boolean = false,
) {
    val shape = RoundedCornerShape(6.dp)
    Box(
        modifier = modifier
            .clip(shape)
            .background(if (filled) color else color.copy(alpha = 0.13f))
            .border(1.dp, if (filled) Color.Transparent else color.copy(alpha = 0.35f), shape)
            .padding(horizontal = 7.dp, vertical = 3.dp),
    ) {
        Text(
            text = text.uppercase(),
            style = T.Label.copy(fontSize = 10.sp, letterSpacing = 1.1.sp),
            color = if (filled) Pal.OnAccent else color,
            maxLines = 1,
        )
    }
}

@Composable
fun TypeBadge(type: Int, modifier: Modifier = Modifier) {
    Pill(AdvType.short(type), typeColor(type), modifier)
}

@Composable
fun SnrBadge(snr: Double?, modifier: Modifier = Modifier, prefix: String = "") {
    val c = snrColor(snr)
    val shape = RoundedCornerShape(6.dp)
    Box(
        modifier = modifier
            .clip(shape)
            .background(c.copy(alpha = 0.13f))
            .padding(horizontal = 7.dp, vertical = 3.dp),
    ) {
        Text(
            text = prefix + Fmt.snrShort(snr) + (if (snr != null) " dB" else ""),
            style = T.MonoSmall.copy(fontWeight = FontWeight.SemiBold, fontSize = 12.sp),
            color = c,
            maxLines = 1,
        )
    }
}

@Composable
fun MetricCell(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    valueColor: Color = Pal.Text,
    sub: String? = null,
    valueSize: TextUnit = 19.sp,
) {
    Column(modifier = modifier) {
        Text(
            label.uppercase(),
            style = T.Label.copy(fontSize = 10.sp, letterSpacing = 1.2.sp),
            color = Pal.Dim,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = value,
            style = T.MonoValue.copy(fontSize = valueSize, color = valueColor),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (sub != null) {
            Spacer(Modifier.height(2.dp))
            Text(sub, style = T.MonoSmall.copy(fontSize = 11.sp, color = Pal.Dim), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
fun ActionButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    loading: Boolean = false,
) {
    val shape = RoundedCornerShape(10.dp)
    val content: @Composable () -> Unit = {
        if (loading) {
            CircularProgressIndicator(
                modifier = Modifier.size(15.dp),
                strokeWidth = 2.dp,
                color = if (primary) Pal.OnAccent else Pal.Accent,
            )
            Spacer(Modifier.width(8.dp))
        } else if (icon != null) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(7.dp))
        }
        Text(text, style = T.Body.copy(fontWeight = FontWeight.SemiBold, fontSize = 13.sp), maxLines = 1)
    }
    val pad = PaddingValues(horizontal = 14.dp, vertical = 0.dp)
    val heightMod = modifier.height(42.dp)
    if (primary) {
        Button(
            onClick = onClick,
            modifier = heightMod,
            enabled = enabled && !loading,
            shape = shape,
            contentPadding = pad,
            colors = ButtonDefaults.buttonColors(
                containerColor = Pal.Accent,
                contentColor = Pal.OnAccent,
                disabledContainerColor = Pal.Elevated,
                disabledContentColor = Pal.Dim,
            ),
        ) { content() }
    } else {
        OutlinedButton(
            onClick = onClick,
            modifier = heightMod,
            enabled = enabled && !loading,
            shape = shape,
            contentPadding = pad,
            border = androidx.compose.foundation.BorderStroke(1.dp, if (enabled) Pal.Outline else Pal.OutlineSoft),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = Pal.Text, disabledContentColor = Pal.Dim),
        ) { content() }
    }
}

@Composable
fun EmptyState(
    icon: ImageVector,
    title: String,
    body: String,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 36.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(56.dp)
                .clip(CircleShape)
                .background(Pal.Elevated)
                .border(1.dp, Pal.Outline, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = Pal.Muted, modifier = Modifier.size(26.dp))
        }
        Spacer(Modifier.height(16.dp))
        Text(title, style = T.Heading, textAlign = TextAlign.Center)
        Spacer(Modifier.height(6.dp))
        Text(body, style = T.Caption, textAlign = TextAlign.Center, color = Pal.Muted)
    }
}

/** Pulsing indicator used for live / scanning states. */
@Composable
fun PulseDot(color: Color, active: Boolean, modifier: Modifier = Modifier, size: Dp = 8.dp) {
    val transition = rememberInfiniteTransition(label = "pulse")
    val alpha by transition.animateFloat(
        initialValue = 1f,
        targetValue = if (active) 0.25f else 1f,
        animationSpec = infiniteRepeatable(tween(750), RepeatMode.Reverse),
        label = "pulseAlpha",
    )
    Box(
        modifier = modifier
            .size(size)
            .alpha(if (active) alpha else 0.55f)
            .clip(CircleShape)
            .background(color),
    )
}

@Composable
fun LiveDot(active: Boolean, modifier: Modifier = Modifier) {
    PulseDot(color = if (active) Pal.Good else Pal.Dim, active = active, modifier = modifier)
}

@Composable
fun ConfirmDialog(
    title: String,
    text: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    destructive: Boolean = true,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Pal.Elevated,
        titleContentColor = Pal.Text,
        textContentColor = Pal.Muted,
        shape = RoundedCornerShape(16.dp),
        title = { Text(title, style = T.Heading) },
        text = { Text(text, style = T.Body.copy(color = Pal.Muted)) },
        confirmButton = {
            TextButton(onClick = { onConfirm(); onDismiss() }) {
                Text(confirmLabel, color = if (destructive) Pal.Poor else Pal.Accent, fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel", color = Pal.Muted) }
        },
    )
}

/** Thin horizontal progress/share bar. */
@Composable
fun ShareBar(fraction: Float, color: Color, modifier: Modifier = Modifier, height: Dp = 6.dp) {
    Box(
        modifier = modifier
            .height(height)
            .clip(RoundedCornerShape(height / 2))
            .background(Pal.Elevated),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(fraction.coerceIn(0.02f, 1f))
                .height(height)
                .clip(RoundedCornerShape(height / 2))
                .background(color),
        )
    }
}

@Composable
fun HSpace(w: Dp) = Spacer(Modifier.width(w))

@Composable
fun VSpace(h: Dp) = Spacer(Modifier.height(h))

/** Row with a label on the left and a value on the right. */
@Composable
fun KeyValueRow(key: String, value: String, mono: Boolean = false, valueColor: Color = Pal.Text, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier.fillMaxWidth().padding(vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(key, style = T.Caption, color = Pal.Muted, modifier = Modifier.weight(1f))
        Text(
            value,
            style = if (mono) T.MonoSmall.copy(color = valueColor, fontSize = 12.5.sp) else T.Body.copy(color = valueColor, fontSize = 13.sp, fontWeight = FontWeight.Medium),
            textAlign = TextAlign.End,
            modifier = Modifier.weight(1.3f),
        )
    }
}
