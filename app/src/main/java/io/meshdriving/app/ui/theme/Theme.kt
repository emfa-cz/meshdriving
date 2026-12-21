package io.meshdriving.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/** Field-instrument palette: deep blue-black panels, blue signal accents. */
object Pal {
    val Bg = Color(0xFF0B1014)
    val Surface = Color(0xFF131A21)
    val Elevated = Color(0xFF1B242D)
    val High = Color(0xFF232F3A)
    val Outline = Color(0xFF2B3742)
    val OutlineSoft = Color(0xFF1E2933)
    val Text = Color(0xFFE6EDF3)
    val Muted = Color(0xFF9FB0BC)
    val Dim = Color(0xFF6B7D8B)
    val Accent = Color(0xFF4C8DFF)
    val Good = Color(0xFF5FE3A1)
    val Poor = Color(0xFFFF6B57)
    val Info = Color(0xFF58D6E6)
    val Violet = Color(0xFFB69CFF)
    val OnAccent = Color(0xFF05122B)
}

val Mono: FontFamily = FontFamily.Monospace

/** Shared text styles so screens stay visually consistent. */
object T {
    val Label = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 11.sp,
        letterSpacing = 1.6.sp,
        color = Pal.Muted,
    )
    val LabelAccent = Label.copy(color = Pal.Accent)
    val MonoValue = TextStyle(
        fontFamily = Mono,
        fontWeight = FontWeight.SemiBold,
        fontSize = 20.sp,
        letterSpacing = -0.2.sp,
        color = Pal.Text,
    )
    val MonoSmall = TextStyle(
        fontFamily = Mono,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        letterSpacing = 0.sp,
        color = Pal.Muted,
    )
    val Title = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 26.sp,
        letterSpacing = -0.5.sp,
        color = Pal.Text,
    )
    val Heading = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 17.sp,
        letterSpacing = -0.2.sp,
        color = Pal.Text,
    )
    val Body = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        color = Pal.Text,
    )
    val Caption = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 17.sp,
        color = Pal.Muted,
    )
}

private val Scheme = darkColorScheme(
    primary = Pal.Accent,
    onPrimary = Pal.OnAccent,
    primaryContainer = Pal.Accent,
    onPrimaryContainer = Pal.OnAccent,
    secondary = Pal.Good,
    onSecondary = Color(0xFF062014),
    tertiary = Pal.Info,
    onTertiary = Color(0xFF041A24),
    background = Pal.Bg,
    onBackground = Pal.Text,
    surface = Pal.Surface,
    onSurface = Pal.Text,
    surfaceVariant = Pal.Elevated,
    onSurfaceVariant = Pal.Muted,
    outline = Pal.Outline,
    outlineVariant = Pal.OutlineSoft,
    error = Pal.Poor,
    onError = Color(0xFF2A0803),
    surfaceContainer = Pal.Surface,
    surfaceContainerHigh = Pal.Elevated,
    surfaceContainerHighest = Pal.High,
    surfaceContainerLow = Pal.Bg,
    surfaceContainerLowest = Pal.Bg,
    scrim = Color(0xCC000000),
)

@Composable
fun MeshDrivingTheme(content: @Composable () -> Unit) {
    // The instrument is always dark, regardless of the system theme.
    @Suppress("UNUSED_VARIABLE") val dark = isSystemInDarkTheme()
    MaterialTheme(
        colorScheme = Scheme,
        typography = Typography(),
        content = content,
    )
}
