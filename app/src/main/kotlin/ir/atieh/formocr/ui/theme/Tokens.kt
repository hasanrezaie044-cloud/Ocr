package ir.atieh.formocr.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Design tokens for the v3 look (see `design/android-spec.md`).
 *
 * The screens are laid out for a 360dp-wide phone, so every number here is the
 * value that appears in the PNG previews under `design/ui-preview`.  Keeping them in one object
 * means a screen never invents its own padding or corner radius.
 */
object FormOcrSpacing {
    val screen: Dp = 24.dp
    val cardGap: Dp = 16.dp
    val cardPadding: Dp = 20.dp
    val rowMinHeight: Dp = 56.dp
    val touchMin: Dp = 48.dp
    val navMargin: Dp = 26.dp
    val navHeight: Dp = 68.dp
}

object FormOcrRadius {
    val card: Dp = 28.dp
    val cardSmall: Dp = 22.dp
    val button: Dp = 28.dp
    val chip: Dp = 18.dp
    val nav: Dp = 34.dp
}

/** Colours that are not part of the Material scheme but are used by the art. */
object FormOcrColors {
    /** The lime CTA that sits on top of the dark teal hero card. */
    val lime = Color(0xFFCFF06B)
    val limeInk = Color(0xFF0B2A22)
    val heroTop = Color(0xFF0E8168)
    val heroBottom = Color(0xFF053A30)
    val hairline = Color(0x140E1B17)
    val hairlineDark = Color(0x14FFFFFF)
}

/**
 * Accents that are drawn on top of a live camera preview.
 *
 * The preview is a dark, moving image, so these are brighter and more saturated
 * than the on-paper palette; they are the v3 teal/green lifted two steps.
 */
object OverlayColors {
    /** Deep surface behind camera, crop and viewer screens. */
    val base = Color(0xFF0B0E0D)
    val ready = Color(0xFF4ED08A)
    val detecting = Color(0xFF3FC3A8)
    val caution = Color(0xFFE3BE55)
    val danger = Color(0xFFF0806F)
    val scrim = Color(0xB30E1412)
    /** Matte panel behind a dark preview (layout editor, training viewer). */
    val panel = Color(0xFF1A201F)
}

/**
 * Colours the reviewer needs to read at a glance.  A cell is either trusted,
 * uncertain, corrected by hand or empty, and each of those needs its own
 * foreground/background pair that keeps AA contrast on both themes.
 */
object ReviewColors {
    val confident = Color(0xFF17875A)
    val confidentBg = Color(0xFFE2F3E9)
    val uncertain = Color(0xFFA9741E)
    val uncertainBg = Color(0xFFFAF0DC)
    val corrected = Color(0xFF2B6BD6)
    val correctedBg = Color(0xFFE7EEFB)
    val blank = Color(0xFF8B9994)
    val blankBg = Color(0xFFEFEEEA)
}
