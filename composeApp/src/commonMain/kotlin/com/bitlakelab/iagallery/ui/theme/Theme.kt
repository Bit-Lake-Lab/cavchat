package com.bitlakelab.iagallery.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bitlakelab.iagallery.settings.ThemeMode

// A calm, neutral palette: near-white and near-black surfaces with cool greys, one steel-blue accent.
private val Light = lightColorScheme(
    primary = Color(0xFF2D5F86),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD9E7F3),
    onPrimaryContainer = Color(0xFF0E2E47),
    secondary = Color(0xFF59616C),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE6E8EC),
    onSecondaryContainer = Color(0xFF1E242B),
    tertiary = Color(0xFF6A5A92),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFEDE7F7),
    onTertiaryContainer = Color(0xFF2A1F45),
    background = Color(0xFFFFFFFF),
    onBackground = Color(0xFF1B1C1E),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF1B1C1E),
    surfaceVariant = Color(0xFFECEDF0),
    onSurfaceVariant = Color(0xFF5D6067),
    surfaceTint = Color(0xFF2D5F86),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF8F8F9),
    surfaceContainer = Color(0xFFF3F3F5),
    surfaceContainerHigh = Color(0xFFEEEEF1),
    surfaceContainerHighest = Color(0xFFE7E7EB),
    surfaceBright = Color(0xFFFFFFFF),
    surfaceDim = Color(0xFFE2E2E6),
    outline = Color(0xFF8B8E95),
    outlineVariant = Color(0xFFE1E2E6),
    inverseSurface = Color(0xFF2E3033),
    inverseOnSurface = Color(0xFFF1F1F3),
    inversePrimary = Color(0xFF9CC8EA),
    error = Color(0xFFB3261E),
    onError = Color.White,
    errorContainer = Color(0xFFFBE3E1),
    onErrorContainer = Color(0xFF5C1410),
    scrim = Color(0xFF000000),
)

private val Dark = darkColorScheme(
    primary = Color(0xFF9CC8EA),
    onPrimary = Color(0xFF0B2F4A),
    primaryContainer = Color(0xFF214766),
    onPrimaryContainer = Color(0xFFD9E7F3),
    secondary = Color(0xFFB8C0CB),
    onSecondary = Color(0xFF232A31),
    secondaryContainer = Color(0xFF30353C),
    onSecondaryContainer = Color(0xFFDDE2E8),
    tertiary = Color(0xFFCABDEE),
    onTertiary = Color(0xFF33295A),
    tertiaryContainer = Color(0xFF453B66),
    onTertiaryContainer = Color(0xFFEDE7F7),
    background = Color(0xFF17181A),
    onBackground = Color(0xFFE5E6E9),
    surface = Color(0xFF17181A),
    onSurface = Color(0xFFE5E6E9),
    surfaceVariant = Color(0xFF2B2C31),
    onSurfaceVariant = Color(0xFFA4A7AE),
    surfaceTint = Color(0xFF9CC8EA),
    surfaceContainerLowest = Color(0xFF121315),
    surfaceContainerLow = Color(0xFF1C1D20),
    surfaceContainer = Color(0xFF212226),
    surfaceContainerHigh = Color(0xFF2A2B30),
    surfaceContainerHighest = Color(0xFF33353A),
    surfaceBright = Color(0xFF3A3C41),
    surfaceDim = Color(0xFF17181A),
    outline = Color(0xFF777A81),
    outlineVariant = Color(0xFF34363C),
    inverseSurface = Color(0xFFE5E6E9),
    inverseOnSurface = Color(0xFF2E3033),
    inversePrimary = Color(0xFF2D5F86),
    error = Color(0xFFF2B8B5),
    onError = Color(0xFF601410),
    errorContainer = Color(0xFF5C1C18),
    onErrorContainer = Color(0xFFF9DEDC),
    scrim = Color(0xFF000000),
)

private val base = Typography()

/** Material's type scale, a little tighter in the titles and roomier in reading text. */
private val AppTypography = Typography(
    displaySmall = base.displaySmall.copy(fontWeight = FontWeight.Medium),
    headlineLarge = base.headlineLarge.copy(fontWeight = FontWeight.Medium, letterSpacing = (-0.25).sp),
    headlineMedium = base.headlineMedium.copy(fontWeight = FontWeight.Medium, letterSpacing = (-0.25).sp),
    headlineSmall = base.headlineSmall.copy(fontWeight = FontWeight.Medium),
    titleLarge = base.titleLarge.copy(fontWeight = FontWeight.SemiBold, fontSize = 20.sp),
    titleMedium = base.titleMedium.copy(fontWeight = FontWeight.SemiBold),
    titleSmall = base.titleSmall.copy(fontWeight = FontWeight.SemiBold),
    bodyLarge = base.bodyLarge.copy(lineHeight = 26.sp, letterSpacing = 0.1.sp),
    bodyMedium = base.bodyMedium.copy(lineHeight = 21.sp),
    bodySmall = base.bodySmall,
    labelLarge = base.labelLarge.copy(fontWeight = FontWeight.Medium),
    labelMedium = base.labelMedium,
    labelSmall = base.labelSmall,
)

private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

/** Monospace text for code. */
val CodeStyle = TextStyle(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, fontSize = 13.5.sp, lineHeight = 20.sp)

@Composable
fun IaGalleryTheme(mode: ThemeMode, content: @Composable () -> Unit) {
    val dark = when (mode) {
        ThemeMode.System -> isSystemInDarkTheme()
        ThemeMode.Light -> false
        ThemeMode.Dark -> true
    }
    MaterialTheme(colorScheme = if (dark) Dark else Light, typography = AppTypography, shapes = AppShapes, content = content)
}
