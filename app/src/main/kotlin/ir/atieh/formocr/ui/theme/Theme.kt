package ir.atieh.formocr.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import ir.atieh.formocr.R

/**
 * Persian-first theme.
 *
 * The app is used by an Iranian accountant reviewing a Persian form, so the
 * typography is chosen for Persian legibility first: Noto Naskh Arabic has the
 * correct contextual forms and a tall x-height for digits.  Latin fallbacks
 * only matter for the engine diagnostics screen.
 */
val PersianFont = FontFamily(
    Font(R.font.noto_naskh_arabic_regular, FontWeight.Normal),
    Font(R.font.noto_naskh_arabic_bold, FontWeight.Bold)
)

private val PersianTypography = Typography(
    displayLarge = TextStyle(fontFamily = PersianFont, fontWeight = FontWeight.Bold, fontSize = 40.sp, lineHeight = 52.sp),
    headlineMedium = TextStyle(fontFamily = PersianFont, fontWeight = FontWeight.Bold, fontSize = 26.sp, lineHeight = 36.sp),
    titleLarge = TextStyle(fontFamily = PersianFont, fontWeight = FontWeight.Bold, fontSize = 20.sp, lineHeight = 30.sp),
    titleMedium = TextStyle(fontFamily = PersianFont, fontWeight = FontWeight.Bold, fontSize = 16.sp, lineHeight = 26.sp),
    bodyLarge = TextStyle(fontFamily = PersianFont, fontWeight = FontWeight.Normal, fontSize = 16.sp, lineHeight = 28.sp),
    bodyMedium = TextStyle(fontFamily = PersianFont, fontWeight = FontWeight.Normal, fontSize = 14.sp, lineHeight = 24.sp),
    labelLarge = TextStyle(fontFamily = PersianFont, fontWeight = FontWeight.Bold, fontSize = 14.sp, lineHeight = 22.sp),
    labelMedium = TextStyle(fontFamily = PersianFont, fontWeight = FontWeight.Normal, fontSize = 12.sp, lineHeight = 20.sp)
)

private val Light = lightColorScheme(
    // CamScanner-style vivid teal on white: the primary is used for the
    // shutter ring, the hero scan card and the confirm actions.
    primary = Color(0xFF00B39A),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFC9F2EA),
    onPrimaryContainer = Color(0xFF00382F),
    secondary = Color(0xFF44544F),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFDCEBE7),
    onSecondaryContainer = Color(0xFF0B2B24),
    background = Color(0xFFF6FAF8),
    onBackground = Color(0xFF0F1D1A),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF0F1D1A),
    surfaceVariant = Color(0xFFE7EFEC),
    onSurfaceVariant = Color(0xFF3E4E49),
    error = Color(0xFFBA1A1A),
    onError = Color.White,
    // semantic colours for reviewer states
    tertiary = Color(0xFF7A5900),          // uncertain / needs review
    tertiaryContainer = Color(0xFFFFDF9A),
    outline = Color(0xFFB9C7C2),
    outlineVariant = Color(0xFFD9E3DF)
)

private val Dark = darkColorScheme(
    primary = Color(0xFF49D9BE),
    onPrimary = Color(0xFF00382F),
    primaryContainer = Color(0xFF005144),
    onPrimaryContainer = Color(0xFFC9F2EA),
    secondary = Color(0xFFB2CCC5),
    secondaryContainer = Color(0xFF273B36),
    background = Color(0xFF101615),
    surface = Color(0xFF18201E),
    surfaceVariant = Color(0xFF3E4E49),
    error = Color(0xFFFFB4AB),
    tertiary = Color(0xFFF5BF48),
    tertiaryContainer = Color(0xFF5D4200)
)

/** Colours the reviewer needs to read at a glance. */
object ReviewColors {
    val confident = Color(0xFF2E7D32)
    val confidentBg = Color(0xFFE3F2E1)
    val uncertain = Color(0xFF8C5A00)
    val uncertainBg = Color(0xFFFFF1CC)
    val corrected = Color(0xFF0B57D0)
    val correctedBg = Color(0xFFDDE7FA)
    val blank = Color(0xFF6B7472)
    val blankBg = Color(0xFFEDF1F0)
}

@Composable
fun FormOcrTheme(
    dark: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = if (dark) Dark else Light,
        typography = PersianTypography,
        content = content
    )
}
