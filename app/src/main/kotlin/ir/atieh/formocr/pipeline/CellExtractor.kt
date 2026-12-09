package ir.atieh.formocr.pipeline

import kotlin.math.roundToInt

/**
 * Cuts individual cells out of a photographed page using the geometry found by
 * [FormGridDetector].
 *
 * Two details matter for accuracy:
 *
 *  * The crop is warped through the *printed rule lines* that bound the cell
 *    rather than an axis-aligned rectangle.  The reference photographs are
 *    rotated by up to two degrees and the rows are not perfectly parallel, so an
 *    axis-aligned crop clips the tops of digits.
 *  * A small inset is applied on every side.  The printed rulings are several
 *    pixels thick and would otherwise dominate the ink profile and make blank
 *    cells look filled.
 */
object CellExtractor {

    /** Fraction of the cell trimmed from each edge before reading. */
    // These must equal INSET_X / INSET_Y in tools/training/evaluate.py, which is
    // what the published accuracy figures were measured with.  Narrow columns
    // (the serial and row-number columns) lose most of their width to a
    // proportional inset, so a mismatch here changes the apparent stroke weight
    // and digit spacing the network sees.
    private const val INSET_X = 0.02
    private const val INSET_Y = 0.10

    data class Cell(val column: TableColumn, val row: Int, val rect: CellRect, val image: Gray)

    /**
     * @param rowTops   y coordinate of each horizontal rule, top to bottom,
     *                  sampled at the horizontal centre of the table
     * @param rowSlopes per-rule slope (dy/dx) so the warp follows the ruling
     */
    fun extract(grid: FormGridDetector.Grid, page: Gray): List<Cell> {
        val out = ArrayList<Cell>(grid.rowTops.size * grid.columns.size)
        for (ri in 0 until grid.rowTops.size - 1) {
            // rowTops/rowSlopes are integers on the grid but every geometric
            // use below is sub-pixel, so convert once at the top rather than
            // letting Int and Double leak into Float-only helpers.
            val top = grid.rowTops[ri].toFloat()
            val bot = grid.rowTops[ri + 1].toFloat()
            val sTop = grid.rowSlopes.getOrElse(ri) { 0f }
            val sBot = grid.rowSlopes.getOrElse(ri + 1) { 0f }
            if (bot - top < 6f) continue
            for (ci in 0 until grid.columns.size) {
                val x0 = grid.columnBounds[ci]
                val x1 = grid.columnBounds[ci + 1]
                if (x1 - x0 < 10) continue
                // Kotlin will not mix Int and Float in arithmetic, so the
                // column geometry is widened once here.
                val x0f = x0.toFloat()
                val x1f = x1.toFloat()
                val xa = x0f + (x1f - x0f) * INSET_X.toFloat()
                val xb = x1f - (x1f - x0f) * INSET_X.toFloat()
                // Two-pass clip-aware widening.  A handwritten digit that runs
                // past the printed cell boundary is cut in half by a tight
                // crop; the network then reads the fragments.  The tight warp
                // is cut first, the stripped ink is measured on it, and only
                // the clipped side is widened (into the neighbour cell, whose
                // rulings the border-rule stripper removes).  Cells whose edge
                // is clean paper or rule residue -- the common case -- are left
                // exactly as they were.
                fun cut(left: Float, right: Float): Gray {
                    val ya0 = lerpAt(top, sTop, left, grid.centreX) - (bot - top) * INSET_Y.toFloat() * 0.5f
                    val ya1 = lerpAt(bot, sBot, left, grid.centreX) + (bot - top) * INSET_Y.toFloat() * 0.5f
                    val yb0 = lerpAt(top, sTop, right, grid.centreX) - (bot - top) * INSET_Y.toFloat() * 0.5f
                    val yb1 = lerpAt(bot, sBot, right, grid.centreX) + (bot - top) * INSET_Y.toFloat() * 0.5f
                    val w = maxOf(24, (right - left).roundToInt())
                    val h = maxOf(16, ((ya1 + yb1) / 2 - (ya0 + yb0) / 2).roundToInt())
                    // keep the cell's own aspect ratio, clamped, so the digit net
                    // sees text at a consistent scale
                    val outW = minOf(600, w)
                    val outH = minOf(220, h)
                    return ImageOps.warpQuad(
                        page,
                        floatArrayOf(left, ya0, right, yb0, right, yb1, left, ya1),
                        outW, outH
                    )
                }
                var img = cut(xa, xb)
                val (leftMass, rightMass) = CellPreparer.edgeInkMass(img)
                val widenLeft = leftMass > CellPreparer.EDGE_INK_MASS_MIN
                val widenRight = rightMass > CellPreparer.EDGE_INK_MASS_MIN
                if (widenLeft || widenRight) {
                    img = cut(
                        xa - if (widenLeft) CellPreparer.EDGE_PAD_PX else 0f,
                        xb + if (widenRight) CellPreparer.EDGE_PAD_PX else 0f
                    )
                }
                out.add(
                    Cell(
                        column = grid.columns[ci],
                        row = ri + 1,
                        rect = CellRect(x0f, top, x1f, bot),
                        image = img
                    )
                )
            }
        }
        return out
    }

    private fun lerpAt(y: Float, slope: Float, x: Float, centreX: Float): Float =
        y + slope * (x - centreX)
}
