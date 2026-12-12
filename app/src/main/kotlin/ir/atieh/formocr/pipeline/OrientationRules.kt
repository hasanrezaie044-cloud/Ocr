package ir.atieh.formocr.pipeline

import kotlin.math.min

/**
 * Form-specific validation of the table lattice, and the orientation
 * tie-break used by the right-angle retry.
 *
 * Extracted from [OcrEngine] so the rules are unit-testable without an
 * Android runtime.  Everything here is pure arithmetic on measured values; no
 * image state is kept.
 */
internal object OrientationRules {

    /**
     * Row count that plausibly belongs to this 38-row work form.  The physical
     * form prints 38 numbered rows; a detection landing far outside this band
     * can only be a misread of the lattice (or a crop of it), in any
     * orientation — refusing it beats exporting it.  Deliberately *not* a
     * hardcoded 38 for other documents: it is a tolerance ±8 around the form's
     * true count, used only to score orientations and to refuse garbage, not
     * to fabricate or correct cell values.
     */
    val PLAUSIBLE_ROWS = 22..46

    /** Bonus when the detected grid plausibly contains the whole form. */
    const val PLAUSIBLE_BONUS = 1000f

    /** Penalty for candidates whose header/footer ink ratio says "upside down". */
    const val UPSIDE_DOWN_PENALTY = 500f

    /** Extra signal from rule-hit count, capped so it never outvotes plausibility. */
    private const val MAX_RULE_BONUS = 80

    fun isPlausible(rows: Int): Boolean = rows in PLAUSIBLE_ROWS

    /**
     * May this candidate lattice replace the page's orientation?
     *
     * Only a lattice that matched the printed model can say the page is turned.
     * A generic lattice ([FormGridDetector.Grid.templateMatched] = false) is a
     * measurement of *some* table with no model behind it: its confidence is
     * capped at 0.5 and its column count is whatever the vertical strokes
     * happened to be.  Such a guess can be produced by a rug as easily as by a
     * form, and because [score] gives any plausible-looking row count a
     * +1000 bonus while "no grid at all" scores 0, one guess was enough to win.
     *
     * That is exactly what the device report of 2026-12-10 shows: the upright
     * pass found five horizontal lines and no grid (score 0), the 90° pass
     * invented fifteen columns with zero matched rules at 0.50 confidence and
     * scored 1050, so an upright page was rotated a quarter turn and a 32x15
     * lattice -- 0 matched rules, 0 dates -- was exported as its table.  The
     * plausibility bonus is not evidence of orientation; a template match is.
     *
     * Refusing here does not refuse the *document*: the caller falls back to
     * the upright attempt, and the guard that rejects an unreadable grid then
     * fires instead of exporting one.
     */
    fun mayRotate(grid: FormGridDetector.Grid?): Boolean = grid != null && grid.templateMatched

    /**
     * Score one orientation attempt.  Higher is better; a geometrically
     * plausible grid always outweighs an implausible one.
     *
     * @param rows      detected row count, or null when no grid was found
     * @param confidence detector confidence in 0..1
     * @param ruleHits  horizontal/vertical rule matches behind the fit
     * @param topRatio  header-to-footer ink ratio; see [headerFooterInkRatio]
     */
    fun score(rows: Int?, confidence: Float, ruleHits: Int, topRatio: Float): Float {
        if (rows == null) return 0f
        val plausible = if (isPlausible(rows)) PLAUSIBLE_BONUS else 0f
        val upsideDown = if (topRatio < 0.9f) -UPSIDE_DOWN_PENALTY else 0f
        return plausible + confidence * 100f + min(ruleHits, MAX_RULE_BONUS) + upsideDown
    }

    /**
     * Ink mass in the top 15 % of the page vs the bottom 15 %.
     *
     * The form's header block (title, report date, «صفحه: … از …») carries
     * more ink than its footer.  Upside down, the ratio flips.  The rule
     * lattice itself is rotation-invariant, so this is the cheapest signal
     * that separates "right way up" from "upside down".  Returns 2f (i.e.
     * "not upside down") when the bottom band carries too little ink to
     * compare — a page cropped just above its footer.
     */
    fun headerFooterInkRatio(page: Gray): Float {
        val small = ImageOps.downscale(page, 600)
        val ink = ImageOps.adaptiveInk(small, window = 41, k = 0.50)
        val h = ink.h
        val band = (h * 0.15).toInt().coerceAtLeast(1)
        var top = 0.0
        var bottom = 0.0
        for (y in 0 until band) {
            for (x in 0 until ink.w) if (ink[x, y] != 0) top += 1.0
        }
        for (y in h - band until h) {
            for (x in 0 until ink.w) if (ink[x, y] != 0) bottom += 1.0
        }
        if (bottom < 8.0) return 2f
        return (top / bottom).toFloat()
    }
}
