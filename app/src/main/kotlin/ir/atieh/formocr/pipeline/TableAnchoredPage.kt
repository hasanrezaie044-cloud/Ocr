package ir.atieh.formocr.pipeline

import kotlin.math.max
import kotlin.math.min

/**
 * The page outline, inferred from the printed table when the sheet's own edge
 * cannot be seen.
 *
 * Measured on the user's own frames (`eval/LIVE-SCENE.md`): a white sheet on a
 * white tiled floor is not separable by brightness *or* by colour — the grey
 * cascade returns nothing and the saturation mask joins page and floor.  What
 * *is* visible on those frames is the printed table: eleven vertical rules and
 * forty-odd horizontal ones, high contrast, precisely ruled.
 *
 * So when the page outline fails, the table is measured on the frame itself
 * ([FormGridDetector.hint]) and the page is reconstructed around it by a margin.
 * This is an **estimate**, and it is reported as one: [Page.estimated] is always
 * true, the outline is drawn dashed, and auto capture treats it as a weaker
 * lock than a measured edge.  Nothing here claims the sheet's real boundary was
 * seen.
 *
 * The margin is not a guess about paper: the printed table of a form sits inside
 * the sheet by a margin of a few percent, and the reconstruction expands by that
 * much.  When the table already fills the frame there is no room for a margin
 * and no evidence about where the page ends, so the estimate is refused.
 */
object TableAnchoredPage {

    /** Expansion per side, as a fraction of the table's shorter side. */
    const val MARGIN_FRACTION: Float = 0.055f

    /** Below this share of the frame a "table" is a stamp or a logo, not a page. */
    const val MIN_TABLE_SHARE: Float = 0.12f

    /** Above this share the table runs off the frame: the page's edges are unknown. */
    const val MAX_TABLE_SHARE: Float = 0.96f

    data class Page(
        /** TL, TR, BR, BL in frame pixels. */
        val quad: FloatArray,
        /** 0..1: how much of the frame the *table* covered, which is the evidence. */
        val tableShare: Float,
        val confidence: Float,
        /** True by construction: this outline is inferred, not measured. */
        val estimated: Boolean = true,
        val note: String
    )

    /**
     * @param hint   the table's bounds in frame pixels, from [FormGridDetector.hint]
     * @param frameW frame width the hint was measured on
     * @param frameH frame height
     */
    fun fromTable(hint: FormGridDetector.TableHint, frameW: Int, frameH: Int): Page? {
        if (frameW <= 0 || frameH <= 0) return null
        val tableW = (hint.right - hint.left).toFloat()
        val tableH = (hint.bottom - hint.top).toFloat()
        if (tableW < 40f || tableH < 40f) return null
        // A table needs at least a few rows and two columns before its geometry
        // means anything; a single line is a border, not a layout.
        if (hint.rows < 6 || hint.columns < 2) return null

        val share = (tableW * tableH) / (frameW.toFloat() * frameH)
        if (share < MIN_TABLE_SHARE) return null
        if (share > MAX_TABLE_SHARE) return null

        val margin = max(6f, min(tableW, tableH) * MARGIN_FRACTION)
        val left = (hint.left - margin).coerceAtLeast(0f)
        val top = (hint.top - margin).coerceAtLeast(0f)
        val right = (hint.right + margin).coerceAtMost(frameW.toFloat())
        val bottom = (hint.bottom + margin).coerceAtMost(frameH.toFloat())
        if (right - left < 80f || bottom - top < 80f) return null

        // Confidence: a big, well-proportioned table is strong evidence about
        // where the sheet is; a table filling the frame tells us the page
        // continues past the edge and says so with a lower score.
        val shareScore = ((share - MIN_TABLE_SHARE) / (0.55f - MIN_TABLE_SHARE)).coerceIn(0f, 1f)
        val room = 1f - ((share - 0.60f) / (MAX_TABLE_SHARE - 0.60f)).coerceIn(0f, 1f)
        val confidence = (0.25f + 0.55f * shareScore) * (0.4f + 0.6f * room)

        return Page(
            quad = floatArrayOf(left, top, right, top, right, bottom, left, bottom),
            tableShare = share,
            confidence = confidence.coerceIn(0f, 1f),
            note = "کادر برگه از روی جدول تخمین زده شد " +
                "(جدول ${hint.rows}×${hint.columns}، ${"%.0f".format(share * 100)}٪ کادر)"
        )
    }
}
