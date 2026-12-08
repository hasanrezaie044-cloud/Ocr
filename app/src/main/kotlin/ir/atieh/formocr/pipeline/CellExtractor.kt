package ir.atieh.formocr.pipeline

import kotlin.math.max
import kotlin.math.min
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

    data class Cell(val column: Column, val row: Int, val rect: CellRect, val image: Gray)

    /**
     * @param rowTops   y coordinate of each horizontal rule, top to bottom,
     *                  sampled at the horizontal centre of the table
     * @param rowSlopes per-rule slope (dy/dx) so the warp follows the ruling
     */
    fun extract(grid: FormGridDetector.Grid, page: Gray): List<Cell> {
        val out = ArrayList<Cell>(grid.rowTops.size * grid.columns.size)
        for (ri in 0 until grid.rowTops.size - 1) {
            val top = grid.rowTops[ri]
            val bot = grid.rowTops[ri + 1]
            val sTop = grid.rowSlopes.getOrElse(ri) { 0f }
            val sBot = grid.rowSlopes.getOrElse(ri + 1) { 0f }
            if (bot - top < 6) continue
            for (ci in 0 until grid.columns.size) {
                val x0 = grid.columnBounds[ci]
                val x1 = grid.columnBounds[ci + 1]
                if (x1 - x0 < 10) continue
                val xa = x0 + (x1 - x0) * INSET_X.toFloat()
                val xb = x1 - (x1 - x0) * INSET_X.toFloat()
                val ya0 = lerpAt(top, sTop, xa, grid.centreX) - (bot - top) * INSET_Y * 0.5f
                val ya1 = lerpAt(bot, sBot, xa, grid.centreX) + (bot - top) * INSET_Y * 0.5f
                val yb0 = lerpAt(top, sTop, xb, grid.centreX) - (bot - top) * INSET_Y * 0.5f
                val yb1 = lerpAt(bot, sBot, xb, grid.centreX) + (bot - top) * INSET_Y * 0.5f
                val w = max(24, (xb - xa).roundToInt())
                val h = max(16, ((ya1 + yb1) / 2 - (ya0 + yb0) / 2).roundToInt())
                // keep the cell's own aspect ratio, clamped, so the digit net
                // sees text at a consistent scale
                val outW = min(600, w)
                val outH = min(220, h)
                val img = ImageOps.warpQuad(
                    page,
                    floatArrayOf(xa, ya0, xb, yb0, xb, yb1, xa, ya1),
                    outW, outH
                )
                out.add(
                    Cell(
                        column = grid.columns[ci],
                        row = ri + 1,
                        rect = CellRect(x0, top.toInt(), x1, bot.toInt()),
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
