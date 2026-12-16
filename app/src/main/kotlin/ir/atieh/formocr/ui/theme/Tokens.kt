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
    val cardGap: Dp = 14.dp
    val cardPadding: Dp = 20.dp
    val rowMinHeight: Dp = 56.dp
    val touchMin: Dp = 48.dp

    /** Floating dark nav: 74dp tall, 22dp from the bottom edge. */
    val navMargin: Dp = 22.dp
    val navHeight: Dp = 74.dp

    /**
     * Space a scrolling screen must leave at the bottom so its last card is
     * never parked under the floating nav.  Screens use this instead of a
     * hand-picked number; the old 24dp guess is why the last row was hidden.
     */
    val navInset: Dp = navHeight + navMargin + 16.dp
}

object FormOcrRadius {
    val card: Dp = 32.dp
    val cardSmall: Dp = 26.dp
    val button: Dp = 28.dp
    val chip: Dp = 50.dp
    val nav: Dp = 37.dp
    val hero: Dp = 38.dp
}

/** Colours that are not part of the Material scheme but are used by the art. */
object FormOcrColors {
    /** Electric lime: only ever on top of ink, never as a text colour. */
    val lime = Color(0xFFD9FF6B)
    val limeInk = Color(0xFF0A1613)
    val heroTop = Color(0xFF117B60)
    val heroBottom = Color(0xFF04231C)
    val hairline = Color(0x140A1613)
    val hairlineDark = Color(0x14FFFFFF)

    /** Ink used for the dark nav capsule and the hero fill. */
    val ink = Color(0xFF0A1613)
    val inkSoft = Color(0xFF12211D)

    /** Pastel bento tints. One tile, one flat colour, no shadow. */
    val mint = Color(0xFFDFF3E9)
    val peach = Color(0xFFFFE3CD)
    val lilac = Color(0xFFE8E3FC)
    val butter = Color(0xFFFBEFC9)
    val sky = Color(0xFFDEEAFB)

    /** Same tints on the dark theme: deep, desaturated, still distinguishable. */
    val mintDark = Color(0xFF12332A)
    val peachDark = Color(0xFF3A2A1E)
    val lilacDark = Color(0xFF262043)
    val butterDark = Color(0xFF332C15)
    val skyDark = Color(0xFF16243C)

    /** Decorative background haze, drawn behind every light screen. */
    val hazeMint = Color(0x6E93E2C4)
    val hazePeach = Color(0x60FFCEA8)
    val hazeLilac = Color(0x34C4BAF5)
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
    // Probable and uncertain must remain visually distinct; labels are kept too.
    val probable = Color(0xFFA9741E)
    val probableBg = Color(0xFFFAF0DC)
    val uncertain = Color(0xFFB3261E)
    val uncertainBg = Color(0xFFFCE8E6)
    val corrected = Color(0xFF2B6BD6)
    val correctedBg = Color(0xFFE7EEFB)
    val blank = Color(0xFF8B9994)
    val blankBg = Color(0xFFEFEEEA)
}
