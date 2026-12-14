package ir.atieh.formocr.ui

/**
 * Where a stored cell rectangle lands on the screen.
 *
 * Kept as a pure function, outside Compose, because the question it answers is a
 * data question and it has to be testable on a plain JVM: *does the box for row
 * N land on row N?*
 *
 * Three spaces are involved and confusing any two of them is what produced the
 * reported "the eye on row 1 highlights row 3":
 *
 *  1. **page space** — the coordinates stored in the database, measured on the
 *     rectified page as it was analysed (its width is what `Cell.cellRight` is
 *     relative to);
 *  2. **decoded space** — the same page after `ImageLoader` decoded it for the
 *     viewer, which shrinks it to a working width to keep the heap small;
 *  3. **canvas space** — the pane the page is drawn in, which scales the decoded
 *     page by `containScale` and centres it at `(originX, originY)`.
 *
 * The conversion is a single multiplication per space, and it is derived from the
 * page's own size — never from a fudge factor or a vertical offset.
 */
object CellOverlayMath {

    data class Rect(val left: Float, val top: Float, val right: Float, val bottom: Float)

    /** No text-bound fallback: old scans must be reprocessed for exact row bands. */
    fun rowBand(cells: List<ir.atieh.formocr.data.Cell>): Rect? {
        val cell = cells.firstOrNull {
            it.rowLeft != null && it.rowTop != null && it.rowRight != null && it.rowBottom != null
        } ?: return null
        return Rect(cell.rowLeft!!.toFloat(), cell.rowTop!!.toFloat(),
            cell.rowRight!!.toFloat(), cell.rowBottom!!.toFloat())
    }

    /** Inset in source page pixels, before the page→decoded→canvas transform.
     * Keep the stored band identical to the OCR crop; only its visual outline shrinks.
     */
    fun insetRowBand(rect: Rect): Rect {
        val inset = minOf(2f, ((rect.bottom - rect.top - 1f) / 2f).coerceAtLeast(0f))
        return rect.copy(top = rect.top + inset, bottom = rect.bottom - inset)
    }

    /** Path for a centered stroke whose painted bounds stay within [rect]. */
    fun insideStroke(rect: Rect, stroke: Float): Rect {
        val half = minOf(stroke, rect.right - rect.left, rect.bottom - rect.top).coerceAtLeast(0f) / 2f
        return Rect(rect.left + half, rect.top + half, rect.right - half, rect.bottom - half)
    }

    /** Page pixels → decoded pixels. */
    fun pageToDecodedScale(pageWidth: Int, decodedWidth: Int): Float =
        if (pageWidth <= 0) 1f else decodedWidth.toFloat() / pageWidth.toFloat()

    /**
     * Project [rect] (page space) into canvas space.
     *
     * @param pageToDecoded `decodedWidth / pageWidth`
     * @param decodedToCanvas the `contain` scale of the pane
     */
    fun project(
        rect: Rect,
        pageToDecoded: Float,
        decodedToCanvas: Float,
        originX: Float,
        originY: Float
    ): Rect {
        val s = pageToDecoded * decodedToCanvas
        return Rect(
            left = originX + rect.left * s,
            top = originY + rect.top * s,
            right = originX + rect.right * s,
            bottom = originY + rect.bottom * s
        )
    }

    /**
     * The `contain` fit used by the viewer: one scale for both axes, page centred.
     * Returns the scale plus the letterbox offsets.
     */
    fun contain(
        pageW: Int,
        pageH: Int,
        canvasW: Float,
        canvasH: Float
    ): Triple<Float, Float, Float> {
        if (pageW <= 0 || pageH <= 0) return Triple(1f, 0f, 0f)
        val scale = minOf(canvasW / pageW, canvasH / pageH)
        return Triple(scale, (canvasW - pageW * scale) / 2f, (canvasH - pageH * scale) / 2f)
    }
}
