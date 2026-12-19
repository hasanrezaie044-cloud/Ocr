package ir.atieh.formocr.ui

import ir.atieh.formocr.pipeline.DocumentDetector

/**
 * What the camera overlay is allowed to *claim* about the box it draws.
 *
 * The 2026-12-13 report (five screenshots) is a green box the size of a table,
 * with the sheet somewhere inside it, and «برگه آماده ثبت است» underneath.  The
 * box was real -- it was the bright region's bounding box
 * ([DocumentDetector.Kind.EXTENT]), which on a white sheet lying on light wood
 * contains the wood too -- but the *claim* was false: nothing had measured the
 * paper's edge.
 *
 * So the overlay has three states and only one of them is green:
 *
 *  * [SEARCHING] -- no quad at all.  Amber dashed guide, «در جست‌وجوی برگه…»;
 *  * [GUESSED]   -- a quad exists, but it is a crop around brightness, or it came
 *                   from the printed table, or the paper gate refused it.  Drawn
 *                   amber and dashed, because it still moves with the camera and
 *                   the user can still aim by it -- and because hiding it leaves
 *                   the user with nothing to aim at;
 *  * [MEASURED]  -- four edges were measured and the paper gate accepted them.
 *                   Green, solid, and the only state that arms auto capture.
 *
 * Pure, so the rule has tests and cannot drift from the drawing.
 */
internal enum class LiveClaim { SEARCHING, GUESSED, MEASURED }

internal object LiveClaimRules {

    fun of(
        hasQuad: Boolean,
        kind: DocumentDetector.Kind,
        estimated: Boolean,
        gateOk: Boolean?
    ): LiveClaim = when {
        !hasQuad -> LiveClaim.SEARCHING
        estimated -> LiveClaim.GUESSED
        kind != DocumentDetector.Kind.EDGE -> LiveClaim.GUESSED
        gateOk == false -> LiveClaim.GUESSED
        else -> LiveClaim.MEASURED
    }
}
