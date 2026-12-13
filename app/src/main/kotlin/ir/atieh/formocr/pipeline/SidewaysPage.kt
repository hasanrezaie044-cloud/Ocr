package ir.atieh.formocr.pipeline

/**
 * Turns a warped page upright **only** when the printed form says it is.
 *
 * The device report of 2026-12-13 is the specification for this file: the warp
 * came out a quarter turn sideways, the OCR stage then found a generic lattice
 * reading roughly 11 "rows" and 38 "columns", and the page was exported rotated.
 * The cause was a decision made on *table geometry* — "this orientation has more
 * rows, so it must be the right way up" — which is not evidence: a form lying
 * sideways has exactly the same lines, swapped.
 *
 * So the rule here is the one [OrientationRules.chooseTurn] already states, and
 * nothing else: a page is turned only when the **turned** page fits the printed
 * template with [MIN_TRUST].  A generic lattice never turns it, in either
 * direction, whatever its row count.
 *
 * Note on the "rows > columns" heuristic that reads naturally but is wrong for
 * this form: the form is 38 rows by 11 columns, so an *upright* page is the one
 * with more rows than columns.  Applying that test would rotate every good scan.
 * The template is the only trustworthy discriminator, and it is the one used.
 */
internal object SidewaysPage {

    /** Confidence the template fit must reach before a rotation is taken. */
    internal const val MIN_TRUST = 0.80f

    /** Where a chosen rotation came from, for the log. */
    internal data class Choice(val turn: Int, val reason: String)

    /**
     * Decide the rotation for [page] with [probe], which measures one
     * orientation of the page.
     *
     * Pure given the probe, so the rule can be tested without images.
     */
    internal fun choose(
        page: Gray,
        probe: (Gray) -> OrientationRules.PageProbe,
        rotate: (Gray, Int) -> Gray = { g, deg -> ImageOps.rotateRightAngle(g, deg) },
        minTrust: Float = MIN_TRUST
    ): Choice {
        val natural = probe(page)
        // Happy path, and it is the common one: the page is already upright and
        // the two extra detections are never paid for.
        if (natural.isForm && natural.trust >= minTrust) {
            return Choice(0, "صفحه همان‌طور که گرفته شد، قالب را تطبیق داد")
        }
        val measured = ArrayList<Pair<Int, OrientationRules.PageProbe>>(2)
        for (deg in intArrayOf(90, 270)) measured.add(deg to probe(rotate(page, deg)))
        // One rule, already tested: a turn is accepted only when the *turned*
        // page fits the template (OrientationRules.chooseTurn).  Reusing it is
        // the point -- two copies of "when may I rotate" is how the preview and
        // the OCR stage ended up disagreeing.
        val turn = OrientationRules.chooseTurn(natural, measured, minTrust)
        if (turn == 0) {
            return Choice(
                0,
                "هیچ چرخشی قالب را تطبیق نداد (صاف=${"%.2f".format(natural.trust)}، " +
                    measured.joinToString("، ") {
                        "${it.first}°=${"%.2f".format(it.second.trust)}"
                    } +
                    ") — تصویر به همان جهت کاربر می‌ماند"
            )
        }
        val trust = measured.first { it.first == turn }.second.trust
        return Choice(
            turn,
            "صفحهٔ $turn° قالب را تطبیق داد (${"%.2f".format(trust)}) و صفحهٔ اصلی نداد " +
                "(${"%.2f".format(natural.trust)})"
        )
    }
}
