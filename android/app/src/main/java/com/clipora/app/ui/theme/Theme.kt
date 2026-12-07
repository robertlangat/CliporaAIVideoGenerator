package com.clipora.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// Clipora brand palette. Pairings below were chosen to keep text at WCAG AA contrast or better.
val Ink = Color(0xFF14112B)
val InkSoft = Color(0xFF221D45)
val Violet = Color(0xFF6C4CF5)
val VioletLight = Color(0xFFB9A8FF)
val Coral = Color(0xFFFF5C7A)
val Sun = Color(0xFFFFC93C)
val Mint = Color(0xFF2BD4A4)
val Cloud = Color(0xFFF7F5FF)

private val DarkColors = darkColorScheme(
    primary = VioletLight, onPrimary = Ink,
    primaryContainer = Violet, onPrimaryContainer = Color.White,
    secondary = Coral, onSecondary = Ink,
    tertiary = Sun, onTertiary = Ink,
    background = Ink, onBackground = Cloud,
    surface = Ink, onSurface = Cloud,
    surfaceVariant = InkSoft, onSurfaceVariant = Color(0xFFD5D0F0),
    surfaceContainer = InkSoft, surfaceContainerHigh = Color(0xFF2C2655),
    error = Color(0xFFFFB4AB), onError = Color(0xFF690005),
    outline = Color(0xFF8F88B8),
)

private val LightColors = lightColorScheme(
    primary = Violet, onPrimary = Color.White,
    primaryContainer = Color(0xFFE6DFFF), onPrimaryContainer = Color(0xFF21005D),
    secondary = Color(0xFFC2185B), onSecondary = Color.White,
    tertiary = Color(0xFF7A5A00), onTertiary = Color.White,
    background = Cloud, onBackground = Ink,
    surface = Cloud, onSurface = Ink,
    surfaceVariant = Color(0xFFE8E4F7), onSurfaceVariant = Color(0xFF47426A),
    surfaceContainer = Color(0xFFEFEBFB), surfaceContainerHigh = Color(0xFFE6E1F7),
    outline = Color(0xFF79739A),
)

private val CliporaType = Typography(
    headlineLarge = TextStyle(fontWeight = FontWeight.Black, fontSize = 32.sp, lineHeight = 38.sp, letterSpacing = (-0.5).sp),
    headlineMedium = TextStyle(fontWeight = FontWeight.ExtraBold, fontSize = 26.sp, lineHeight = 32.sp),
    titleLarge = TextStyle(fontWeight = FontWeight.Bold, fontSize = 20.sp, lineHeight = 26.sp),
    titleMedium = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 16.sp, lineHeight = 22.sp),
    bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 24.sp),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp),
    labelLarge = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 14.sp),
    labelMedium = TextStyle(fontWeight = FontWeight.Medium, fontSize = 12.sp),
)

private val CliporaShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(24.dp),
)

@Composable
fun CliporaTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (dark) DarkColors else LightColors,
        typography = CliporaType,
        shapes = CliporaShapes,
        content = content,
    )
}
