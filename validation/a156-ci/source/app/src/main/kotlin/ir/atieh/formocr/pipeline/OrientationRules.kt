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

    /**
     * The printed form's own row count, ±4: 38 rows in the reference form.
     *
     * Narrower than [PLAUSIBLE_ROWS] on purpose.  That band answers "could this
     * be some page of this form at all" and refuses garbage; this one answers
     * "does this grid look like *the* form", and is used against a lattice that
     * matched no printed rule.  A generic 24-row lattice on a 38-row form is a
     * misread table, not a short one — see [genericGridRefused].
     */
    val FORM_ROWS_BAND = 28..42

    /**
     * True when a table that does not fit the printed template cannot be the
     * form either, and must not be exported.
     *
     * The device report of 2026-12-13 is the case: a dark hand-held capture
     * produced a generic 24-row × 14-column lattice, the app warned "rows outside
     * the form range (28..42)" and then exported 23 rows of junk with no dates.
     * A warning the user cannot act on is a lie about the artifact; refusing is
     * the honest answer, and the message tells them to retake or adjust corners.
     */
    fun genericGridRefused(templateMatched: Boolean, rows: Int): Boolean =
        !templateMatched && rows !in FORM_ROWS_BAND

    /**
     * What one candidate warp measured: its score, and whether its columns came
     * from the printed template.
     */
    data class PageProbe(
        val score: Int,
        val isForm: Boolean,
        /**
         * How well the columns fitted the printed template (0..1).  Only
         * meaningful when [isForm]; a generic lattice is filed at 1 and never
         * wins a turn anyway.
         */
        val trust: Float = 1f
    )

    /**
     * Which quarter turn to accept, or 0 for "keep the page as it was measured".
     *
     * The rule is the same one [mayRotate] states, and it is here because the
     * device report of 2026-12-13 shows what happens without it: on a dark
     * hand-held capture the upright page scored 0, the 90° and 270° *generic*
     * lattices scored 24 each (they had 24 rows and matched no printed rule),
     * and the page was turned a quarter — a portrait sheet exported as
     * 2349×1903 landscape with 23 rows and zero dates.
     *
     * A generic lattice's row count is a measurement of *some* table.  It is not
     * evidence of orientation, and 24 rows is not a better answer than the
     * upright page; it is only a bigger number.  So a turn is accepted **only**
     * when the turned page fits the printed template, and the first such turn
     * wins — generic scores are shown in the trace and never compared.
     */
    fun chooseTurn(
        natural: PageProbe,
        turns: List<Pair<Int, PageProbe>>,
        minTrust: Float = 0.80f
    ): Int {
        if (natural.isForm && natural.trust >= minTrust) return 0
        for ((deg, probe) in turns) {
            if (probe.isForm && probe.trust >= minTrust) return deg
        }
        return 0
    }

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
    fun mayRotate(grid: FormGridDetector.Grid?, minTrust: Float = MIN_ROTATE_TRUST): Boolean =
        grid != null && grid.templateMatched && grid.confidence >= minTrust

    /**
     * How well the printed template must fit before *any* stage may turn the
     * page.
     *
     * One number for the three stages that ask: the warped-page check
     * ([SidewaysPage]), this engine's own right-angle search, and the camera's
     * preview probe.  Below it, a page is left exactly as the user framed it and
     * the Manual Corners tool is theirs to use -- which is the instruction the
     * 2026-12-13 report gives, in its own words: *"NEVER auto-rotate the image
     * based on the table grid"*.
     */
    const val MIN_ROTATE_TRUST = 0.80f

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
