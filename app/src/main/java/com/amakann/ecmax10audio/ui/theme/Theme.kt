package com.amakann.ecmax10audio.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

// Night-field recorder: graphite stage + signal teal (no purple Material defaults).
val SignalTeal = Color(0xFF2DD4BF)
val SignalTealDeep = Color(0xFF0F766E)
val StageBlack = Color(0xFF0B0D10)
val StageElevated = Color(0xFF151A21)
val StageLine = Color(0xFF2A3340)
val SoftPaper = Color(0xFFE7EEF4)
val SoftMuted = Color(0xFF9AA8B5)
val ClipRed = Color(0xFFE5484D)

private val LightColors = lightColorScheme(
    primary = SignalTealDeep,
    onPrimary = Color.White,
    secondary = StageBlack,
    onSecondary = SoftPaper,
    tertiary = SignalTealDeep,
    background = Color(0xFFDCE6EE),
    onBackground = StageBlack,
    surface = Color(0xFFF2F6FA),
    onSurface = StageBlack,
    surfaceVariant = Color(0xFFCDD8E2),
    onSurfaceVariant = Color(0xFF3A4654),
    outline = Color(0xFF8A9AAB),
    error = ClipRed,
)

private val DarkColors = darkColorScheme(
    primary = SignalTeal,
    onPrimary = StageBlack,
    secondary = SoftPaper,
    onSecondary = StageBlack,
    tertiary = SignalTeal,
    background = StageBlack,
    onBackground = SoftPaper,
    surface = StageElevated,
    onSurface = SoftPaper,
    surfaceVariant = Color(0xFF1E2630),
    onSurfaceVariant = SoftMuted,
    outline = StageLine,
    error = ClipRed,
)

private val AppTypography = Typography(
    displayLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 36.sp,
        letterSpacing = (-1).sp,
        lineHeight = 40.sp,
    ),
    headlineMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 28.sp,
        letterSpacing = (-0.4).sp,
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 18.sp,
        letterSpacing = 0.1.sp,
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 15.sp,
        letterSpacing = 0.4.sp,
    ),
    bodyLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 16.sp,
        lineHeight = 22.sp,
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    ),
    labelLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 13.sp,
        letterSpacing = 0.6.sp,
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        letterSpacing = 0.8.sp,
    ),
)

@Composable
fun EcmAx10Theme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        typography = AppTypography,
        content = content,
    )
}
