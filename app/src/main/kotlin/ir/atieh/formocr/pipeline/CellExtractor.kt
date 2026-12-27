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

    /** Exact final sampling operation, including any clip-aware widening. No page is retained. */
    class ExtractionTransform internal constructor(
        private val sourceWidth: Int,
        private val sourceHeight: Int,
        quad: FloatArray?,
        crop: IntArray?,
        private val outputWidth: Int,
        private val outputHeight: Int
    ) {
        private val quad = quad?.copyOf()
        private val crop = crop?.copyOf()

        fun render(page: Gray): Gray {
            require(page.w == sourceWidth && page.h == sourceHeight) {
                "Re-extraction must use the same page geometry"
            }
            val bounds = crop
            return if (bounds != null) ImageOps.crop(page, bounds[0], bounds[1], bounds[2], bounds[3])
            else ImageOps.warpQuad(page, requireNotNull(quad).copyOf(), outputWidth, outputHeight)
        }
    }

    data class Cell(val column: TableColumn, val row: Int, val rect: CellRect, val image: Gray)

    /** Stable, run-local identity; keep the entry when filtering/grouping, not a new list index. */
    class Entry internal constructor(val index: Int, val cell: Cell)

    /** Immutable associations only. Images retain the existing Gray ownership contract. */
    class Extraction internal constructor(cells: List<Cell>, transforms: Map<Int, ExtractionTransform>) {
        val entries: List<Entry> = java.util.Collections.unmodifiableList(
            cells.mapIndexed { index, cell -> Entry(index, cell) })
        val cells: List<Cell> = java.util.Collections.unmodifiableList(cells.toList())
        private val transforms: Map<Int, ExtractionTransform> =
            java.util.Collections.unmodifiableMap(transforms.toMap())

        internal fun hasTransform(entry: Entry): Boolean {
            require(entries.getOrNull(entry.index) === entry) { "Entry belongs to another extraction" }
            return transforms.containsKey(entry.index)
        }

        fun promotedDateImage(entry: Entry, page: Gray, promotedFrom: TableColumn?): Gray {
            require(entries.getOrNull(entry.index) === entry) { "Entry belongs to another extraction" }
            val cell = entry.cell
            return if (cell.column.isGeneric && cell.column == promotedFrom)
                requireNotNull(transforms[entry.index]) { "Promoted date is missing its extraction transform" }.render(page)
            else cell.image
        }
    }

    /**
     * @param rowTops   y coordinate of each horizontal rule, top to bottom,
     *                  sampled at the horizontal centre of the table
     * @param rowSlopes per-rule slope (dy/dx) so the warp follows the ruling
     */
    fun extract(
        grid: FormGridDetector.Grid,
        page: Gray,
        structure: TableStructure? = null,
        headerRows: Int = 0,
        dropEmptyBands: Boolean = true,
        strictCells: Boolean = false,
        textPage: Gray? = null
    ): List<Cell> {
        return extractImpl(grid, page, structure, headerRows, dropEmptyBands, strictCells, textPage,
            retainTransforms = false).cells
    }

    /** Same extraction and promotion evidence; retain recipes only for generic candidates. */
    fun extractForRecognition(
        grid: FormGridDetector.Grid,
        page: Gray,
        structure: TableStructure? = null,
        headerRows: Int = 0,
        dropEmptyBands: Boolean = true,
        strictCells: Boolean = false,
        textPage: Gray? = null
    ): Extraction = extractImpl(grid, page, structure, headerRows, dropEmptyBands, strictCells,
        textPage, retainTransforms = true)

    private fun extractImpl(
        grid: FormGridDetector.Grid, page: Gray, structure: TableStructure?, headerRows: Int,
        dropEmptyBands: Boolean, strictCells: Boolean, textPage: Gray?, retainTransforms: Boolean
    ): Extraction {
        val transforms = LinkedHashMap<Int, ExtractionTransform>()
        require(textPage == null || (textPage.w == page.w && textPage.h == page.h)) {
            "Recognition alternatives must share the exact geometry frame"
        }
        val out = ArrayList<Cell>(grid.rowTops.size * grid.columns.size)
        // A merged cell is read *once*, over the union of the slots it covers.
        // Extracting every slot of a merge hands half of one value to the
        // recogniser twice, and the result looks like a recognition error when
        // it is a layout error -- the exact confusion this project exists to
        // end.  The structure is only trusted when its dimensions match the
        // grid's, otherwise the plain walk is used.
        val merged = structure?.takeUnless { strictCells }?.takeIf {
            it.rows == grid.rows && it.cols == grid.columns.size
        }
        var mergedRead = 0
        var skippedHeader = 0
        var skippedEmpty = 0
        val skippedEmptyRows = ArrayList<Int>()
        // Only *trailing* blank bands are dropped.  An empty band in the middle
        // of a table is a real, empty data row -- a form with a gap is still a
        // form with a gap -- while the one or two bands below the last printed
        // line are not rows at all, and used to be exported as extra empty ones.
        var lastInked = -1
        if (dropEmptyBands) {
            for (ri in 0 until grid.rowTops.size - 1) {
                val t = grid.rowTops[ri].toFloat()
                val b = grid.rowTops[ri + 1].toFloat()
                if (b - t >= 6f && !bandIsBlank(page, t, b, grid)) lastInked = ri
            }
        }
        // Row *identity* is decided here, not by the grid detector.
        //
        // The grid counts every printed band, and the first band of a Persian
        // form is the column-header row: «ردیف سری عوارض غذا …».  Numbering it
        // as data row 1 shifted every data row by one, and because the «ردیف»
        // column is derived from the row index (the printed digits are 2 px
        // tall and read unreliably), the shift was exported as fact.  That is
        // exactly the reported symptom: the value printed on row 1 appeared as
        // row 2, and the one on row 4 as row 5.
        for (ri in 0 until grid.rowTops.size - 1) {
            if (ri < headerRows) {
                skippedHeader++
                continue
            }
            // rowTops/rowSlopes are integers on the grid but every geometric
            // use below is sub-pixel, so convert once at the top rather than
            // letting Int and Double leak into Float-only helpers.
            val safetyInset = if (strictCells) minOf(2f, (grid.rowTops[ri + 1] - grid.rowTops[ri] - 1f) / 2f) else 0f
            val top = grid.rowTops[ri].toFloat() + safetyInset
            val sTop = if (strictCells) 0f else grid.rowSlopes.getOrElse(ri) { 0f }
            var bot = grid.rowTops[ri + 1].toFloat() - safetyInset
            var sBot = if (strictCells) 0f else grid.rowSlopes.getOrElse(ri + 1) { 0f }
            if (bot - top < 6f) continue
            // A trailing band with no ink at all is not a data row; forms often
            // have one or two blank bands below the last printed line, and they
            // used to be exported as extra empty rows.
            // ``lastInked >= 0`` matters: on a page with no ink at all (a blank
            // sheet, or a synthetic page in a test) every band would look like a
            // trailing blank and the whole table would vanish.  No ink anywhere
            // means no evidence about trailing bands, so nothing is dropped.
            if (dropEmptyBands && lastInked >= 0 && ri > lastInked) {
                skippedEmpty++
                skippedEmptyRows += ri
                continue
            }
            for (ci in 0 until grid.columns.size) {
                val cell = merged?.cellAt(ri, ci)
                if (cell != null && (cell.row != ri || cell.col != ci)) continue
                val rowEnd = minOf(ri + (cell?.rowSpan ?: 1), grid.rowTops.size - 1)
                if (rowEnd > ri + 1) {
                    bot = grid.rowTops[rowEnd].toFloat()
                    sBot = grid.rowSlopes.getOrElse(rowEnd) { 0f }
                } else {
                    bot = grid.rowTops[ri + 1].toFloat() - safetyInset
                    sBot = if (strictCells) 0f else grid.rowSlopes.getOrElse(ri + 1) { 0f }
                }
                val colEnd = minOf(ci + (cell?.colSpan ?: 1), grid.columns.size)
                if (rowEnd != ri + 1 || colEnd != ci + 1) mergedRead++
                val x0 = grid.columnBounds[ci]
                val x1 = grid.columnBounds[colEnd]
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
                // Thresholding dot-shaped Persian zeros expands noise and destroys
                // digit scale. Text retains its existing Gaussian-C input; numbers
                // and dates use the original pixels in the SAME geometric frame.
                val recognitionPage = if (grid.columns[ci].kind == ColumnKind.TEXT) textPage ?: page else page
                // Preserve the existing remote KM-only strict boundary recovery.
                val strictRight = if (strictCells && grid.columns[ci].key == Column.KM.key)
                    KmCropGuard.right(recognitionPage, x0, x1, grid.rowTops[ri], grid.rowTops[rowEnd])
                else x1
                var finalTransform: ExtractionTransform? = null
                fun cut(left: Float, right: Float): Gray {
                    if (strictCells) {
                        val transform = ExtractionTransform(page.w, page.h, null,
                            intArrayOf(x0, top.roundToInt(), strictRight, bot.roundToInt()), 0, 0)
                        finalTransform = transform
                        return transform.render(recognitionPage)
                    }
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
                    val transform = ExtractionTransform(page.w, page.h,
                        floatArrayOf(left, ya0, right, yb0, right, yb1, left, ya1),
                        null, outW, outH)
                    finalTransform = transform
                    return transform.render(recognitionPage)
                }
                var img = cut(xa, xb)
                val (leftMass, rightMass) = CellPreparer.edgeInkMass(img)
                val widenLeft = leftMass > CellPreparer.EDGE_INK_MASS_MIN
                val widenRight = rightMass > CellPreparer.EDGE_INK_MASS_MIN
                if (!strictCells && (widenLeft || widenRight)) {
                    img = cut(
                        xa - if (widenLeft) CellPreparer.EDGE_PAD_PX else 0f,
                        xb + if (widenRight) CellPreparer.EDGE_PAD_PX else 0f
                    )
                }
                if (retainTransforms && grid.columns[ci].isGeneric)
                    transforms[out.size] = requireNotNull(finalTransform)
                out.add(
                    Cell(
                        column = grid.columns[ci],
                        row = ri + 1 - headerRows,
                        rect = CellRect(x0f, top, x1f, bot),
                        image = img
                    )
                )
            }
        }
        lastMergedRead = mergedRead
        lastHeaderRows = skippedHeader
        lastEmptyBands = skippedEmpty
        lastEmptyBandIndices = skippedEmptyRows
        return Extraction(out, transforms)
    }

    /**
     * How many merged cells the last [extract] call read as one value instead of
     * one per slot.  Reported in the scan log; zero on a grid without merges.
     */
    @Volatile
    var lastMergedRead: Int = 0
        private set

    /** Header bands skipped by the last [extract] call. */
    @Volatile
    var lastHeaderRows: Int = 0
        private set

    /** Trailing all-blank bands dropped by the last [extract] call. */
    @Volatile
    var lastEmptyBands: Int = 0
    /** 0-based band indices dropped as trailing blanks on the last call. */
    var lastEmptyBandIndices: List<Int> = emptyList()
        private set

    /**
     * True when a band contains no printed ink at all.
     *
     * Measured on the page itself over the table's own width, subsampled: a
     * data row with every cell filled still has digits somewhere, while a band
     * below the last printed line is paper.  The threshold is deliberately far
     * below one character's worth of ink.
     */
    private fun bandIsBlank(page: Gray, top: Float, bottom: Float, grid: FormGridDetector.Grid): Boolean {
        val left = grid.tableLeft.coerceIn(0, page.w - 2)
        val right = grid.tableRight.coerceIn(left + 1, page.w - 1)
        val y0 = top.toInt().coerceIn(0, page.h - 2)
        val y1 = bottom.toInt().coerceIn(y0 + 1, page.h - 1)
        // The test is relative to *this band's* paper, not to an absolute grey.
        //
        // It used to be `grey < 100`, which is a printed-rule black.  A data row
        // written in pencil, or a row the phone's shadow washed out, sits around
        // 130-190 and was therefore "blank"; the row was dropped as a trailing
        // empty band and the sheet came out with one row fewer than it has.  A
        // 38-row form read as 37 is exactly that: the last row's ink was too
        // light for a fixed threshold that was calibrated on print.
        //
        // Paper is the band's own bright level (its 90th percentile), and ink is
        // anything 28 levels below it.  Paper grain stays within a few levels of
        // its own percentile and does not register; pencil, faded thermal print
        // and photocopier grey all do.
        val hist = IntArray(256)
        var n = 0
        var y = y0
        while (y < y1) {
            var x = left
            while (x < right) {
                hist[(page.data[y * page.w + x].toInt() and 0xFF)]++
                n++
                x += 2
            }
            y += 2
        }
        if (n == 0) return true
        var seen = 0
        var paper = 255
        for (v in 255 downTo 0) {
            seen += hist[v]
            if (seen * 10 >= n) {
                paper = v
                break
            }
        }
        val inkLevel = paper - 28
        var dark = 0
        for (v in 0..minOf(inkLevel, 255)) dark += hist[v]
        return dark.toDouble() / n < 0.0012
    }

    private fun lerpAt(y: Float, slope: Float, x: Float, centreX: Float): Float =
        y + slope * (x - centreX)
}
