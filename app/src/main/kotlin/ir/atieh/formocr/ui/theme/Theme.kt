package ir.atieh.formocr.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ir.atieh.formocr.R

/**
 * Persian-first theme, third revision.
 *
 * The app is used by an Iranian accountant reviewing a Persian form, so the
 * typography is chosen for Persian legibility first.  Shabnam is a geometric
 * sans with correct contextual forms, a calm x-height and Persian digits that
 * stay aligned with Latin file names on the diagnostics screen.
 *
 * The palette is a warm paper/sage background with a deep teal accent: the
 * teal carries every primary action, the lime is reserved for the one action
 * that sits on the dark hero card, and the amber/blue/green set is the review
 * vocabulary (uncertain / corrected / confident).
 */
val FormOcrFont = FontFamily(
    Font(R.font.shabnam_light, FontWeight.Light),
    Font(R.font.shabnam_regular, FontWeight.Normal),
    Font(R.font.shabnam_medium, FontWeight.Medium),
    Font(R.font.shabnam_bold, FontWeight.Bold)
)

/** Kept for call sites that predate the rename. */
val PersianFont = FormOcrFont

private fun scale(size: Int, line: Int, weight: FontWeight) = TextStyle(
    fontFamily = FormOcrFont,
    fontWeight = weight,
    fontSize = size.sp,
    lineHeight = line.sp
)

private val FormOcrTypography = Typography(
    displayLarge = scale(34, 44, FontWeight.Bold),
    displayMedium = scale(28, 38, FontWeight.Bold),
    displaySmall = scale(24, 34, FontWeight.Bold),
    headlineLarge = scale(22, 32, FontWeight.Bold),
    headlineMedium = scale(20, 30, FontWeight.Bold),
    headlineSmall = scale(18, 28, FontWeight.Bold),
    titleLarge = scale(18, 26, FontWeight.Bold),
    titleMedium = scale(15, 24, FontWeight.Bold),
    titleSmall = scale(13, 20, FontWeight.Medium),
    bodyLarge = scale(14, 24, FontWeight.Normal),
    bodyMedium = scale(13, 22, FontWeight.Normal),
    bodySmall = scale(11, 18, FontWeight.Normal),
    labelLarge = scale(13, 20, FontWeight.Medium),
    labelMedium = scale(11, 16, FontWeight.Medium),
    labelSmall = scale(10, 14, FontWeight.Medium)
)

private val FormOcrShapes = Shapes(
    extraSmall = RoundedCornerShape(12.dp),
    small = RoundedCornerShape(18.dp),
    medium = RoundedCornerShape(FormOcrRadius.card),
    large = RoundedCornerShape(FormOcrRadius.card),
    extraLarge = RoundedCornerShape(36.dp)
)

private val Light = lightColorScheme(
    primary = Color(0xFF0B5D4C),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDCF0E7),
    onPrimaryContainer = Color(0xFF063A30),
    inversePrimary = Color(0xFF3FC3A8),
    secondary = Color(0xFF5B6A65),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFEDF7F2),
    onSecondaryContainer = Color(0xFF0E1B17),
    tertiary = Color(0xFFA9741E),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFFAF0DC),
    onTertiaryContainer = Color(0xFF3F2A05),
    background = Color(0xFFF6F3EC),
    onBackground = Color(0xFF0A1613),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF0A1613),
    surfaceVariant = Color(0xFFF1EEE6),
    onSurfaceVariant = Color(0xFF5B6A65),
    surfaceTint = Color(0xFF0B5D4C),
    inverseSurface = Color(0xFF1F2A27),
    inverseOnSurface = Color(0xFFEDF4F1),
    error = Color(0xFFC0453A),
    onError = Color.White,
    errorContainer = Color(0xFFFAE9E6),
    onErrorContainer = Color(0xFF4A150F),
    outline = Color(0xFFC2C7BF),
    outlineVariant = Color(0xFFE7E2D6),
    scrim = Color(0xFF05120E)
)

private val Dark = darkColorScheme(
    primary = Color(0xFF5FE3C0),
    onPrimary = Color(0xFF04211B),
    primaryContainer = Color(0xFF123A33),
    onPrimaryContainer = Color(0xFFCFF2E8),
    inversePrimary = Color(0xFF0C6F5C),
    secondary = Color(0xFFA9BAB4),
    onSecondary = Color(0xFF0E1412),
    secondaryContainer = Color(0xFF1F2A27),
    onSecondaryContainer = Color(0xFFEDF4F1),
    tertiary = Color(0xFFE3BE55),
    onTertiary = Color(0xFF241A00),
    tertiaryContainer = Color(0xFF332A0F),
    onTertiaryContainer = Color(0xFFF7E4B4),
    background = Color(0xFF080D0B),
    onBackground = Color(0xFFEDF4F1),
    surface = Color(0xFF121A17),
    onSurface = Color(0xFFEDF4F1),
    surfaceVariant = Color(0xFF1A2421),
    onSurfaceVariant = Color(0xFFA9BAB4),
    surfaceTint = Color(0xFF3FC3A8),
    inverseSurface = Color(0xFFEDF4F1),
    inverseOnSurface = Color(0xFF0E1412),
    error = Color(0xFFF0806F),
    onError = Color(0xFF2A0A06),
    errorContainer = Color(0xFF3A1D19),
    onErrorContainer = Color(0xFFFFD9D2),
    outline = Color(0xFF4A5A55),
    outlineVariant = Color(0xFF2B3835),
    scrim = Color(0xFF000000)
)

@Composable
fun FormOcrTheme(
    dark: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = if (dark) Dark else Light,
        typography = FormOcrTypography,
        shapes = FormOcrShapes,
        content = content
    )
}
