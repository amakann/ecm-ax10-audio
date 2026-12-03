package com.amakann.ecmax10audio.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

// Field deck: ink stage + amber signal (no purple / cream-serif / newspaper defaults).
val SignalTeal = Color(0xFF5EEAD4)
val SignalTealDeep = Color(0xFF0D9488)
val AmberSignal = Color(0xFFE8A04A)
val AmberHot = Color(0xFFF59E0B)
val StageBlack = Color(0xFF07090D)
val StageElevated = Color(0xFF12161E)
val StagePanel = Color(0xFF181E28)
val StageLine = Color(0xFF2C3645)
val SoftPaper = Color(0xFFF3EFE6)
val SoftMuted = Color(0xFF8B97A8)
val ClipRed = Color(0xFFFF5A5F)
val MistBlue = Color(0xFF1A2740)

private val FieldColors = darkColorScheme(
    primary = AmberSignal,
    onPrimary = StageBlack,
    secondary = SignalTeal,
    onSecondary = StageBlack,
    tertiary = AmberHot,
    background = StageBlack,
    onBackground = SoftPaper,
    surface = StageElevated,
    onSurface = SoftPaper,
    surfaceVariant = StagePanel,
    onSurfaceVariant = SoftMuted,
    outline = StageLine,
    error = ClipRed,
)

private val AppTypography = Typography(
    displayLarge = TextStyle(
        fontFamily = FontFamily.Serif,
        fontWeight = FontWeight.Bold,
        fontSize = 40.sp,
        letterSpacing = (-1.2).sp,
        lineHeight = 44.sp,
    ),
    headlineMedium = TextStyle(
        fontFamily = FontFamily.Serif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 34.sp,
        letterSpacing = (-0.6).sp,
        lineHeight = 38.sp,
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 18.sp,
        letterSpacing = 0.15.sp,
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 15.sp,
        letterSpacing = 0.35.sp,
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
        fontSize = 12.sp,
        letterSpacing = 1.2.sp,
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        letterSpacing = 1.4.sp,
    ),
)

@Composable
fun EcmAx10Theme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = FieldColors,
        typography = AppTypography,
        content = content,
    )
}
