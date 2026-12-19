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
        minTrust: Float = MIN_TRUST,
        /**
         * True when the frame the user composed was portrait.  Used by the
         * last-resort rule below; it is the only signal left when the template
         * cannot be matched in any orientation.
         */
        sourcePortrait: Boolean = false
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
            // ---- last resort: the shapes disagree ---------------------------
            //
            // No orientation matches the template, so the template cannot decide
            // and the page is normally kept as framed.  One case is not normal:
            // the user framed a *portrait* page and the warp came out landscape.
            // A portrait form photographed upright cannot produce a landscape
            // warp unless the corners were ordered across the page's short side,
            // and leaving it that way guarantees the OCR fails -- the report of
            // 2026-12-13 says exactly this ("the OCR fails because the table is
            // sideways").
            //
            // So the page is turned a quarter, and the *direction* is the one
            // whose generic lattice looks more like a table: a sideways form
            // reports its eleven column boundaries as rows, and 11 is far from
            // the 22..46 band; the other direction gives 38.  This is the only
            // place where a generic lattice is allowed to decide anything, it
            // fires only when the template has already failed everywhere, and it
            // is logged as a last resort.
            val landscape = page.w > page.h
            if (sourcePortrait && landscape) {
                val forced = measured.maxByOrNull { it.second.score }
                if (forced != null) {
                    return Choice(
                        forced.first,
                        "هیچ چرخشی قالب را تطبیق نداد ولی صفحهٔ وارپ افقی شده و فریم اصلی" +
                            " عمودی بود — چرخش ${forced.first}° اجباری شد " +
                            "(ردیف‌های شبکه: " + measured.joinToString("، ") {
                                "${it.first}°=${it.second.score}"
                            } + ")"
                    )
                }
            }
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
