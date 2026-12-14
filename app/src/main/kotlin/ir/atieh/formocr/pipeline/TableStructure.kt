package ir.atieh.formocr.pipeline

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * One logical cell of a table, in row/column indices.
 *
 * Spans exist because merged cells do.  A table where two adjacent cells are
 * really one is the normal case on a real Persian form, and a grid that can only
 * express single cells silently cuts the merged value in half and hands each half
 * to the recogniser — a *layout* failure that then looks like a recognition
 * failure, which is exactly the confusion this project is trying to end.
 */
data class TableCell(
    val row: Int,
    val col: Int,
    val rowSpan: Int = 1,
    val colSpan: Int = 1,
    /** Weakest of the cell's own boundary segments, 0..1. */
    val confidence: Float = 1f
) {
    val isMerged: Boolean get() = rowSpan > 1 || colSpan > 1
    val endRow: Int get() = row + rowSpan
    val endCol: Int get() = col + colSpan

    fun contains(r: Int, c: Int): Boolean = r in row until endRow && c in col until endCol
}

/**
 * The measured structure of one table: where the rules are, which of them are
 * missing, which cells are merged, and how sure each boundary is.
 *
 * Built from the *pixels*, not from the grid detector's count: the grid gives
 * the row and column positions, this asks, one segment at a time, whether the
 * rule is actually printed there.  Two failures become visible that the previous
 * pipeline could not represent:
 *
 *  * **a faint or interrupted rule** — the segment coverage says so, the pitch of
 *    its neighbours keeps it as a boundary, and it is reported as
 *    [TableStructure.bridgedRows]; the row is not lost.
 *  * **a merged cell** — the segment is absent *while the rest of that same rule
 *    is printed*, which is the only reliable difference between "the printer
 *    broke the line there" and "there is one cell where the grid says two".
 *
 * Nothing here guesses: an absent segment whose whole line is absent is treated
 * as a whole faint rule (bridged), not as a table-wide merge.
 */
data class TableStructure(
    /** y of every row boundary, size = rows + 1. */
    val rowBounds: IntArray,
    /** x of every column boundary, size = cols + 1. */
    val colBounds: IntArray,
    val cells: List<TableCell>,
    val rowConfidence: FloatArray,
    val colConfidence: FloatArray,
    /** Row/column boundaries kept although their rule was faint. */
    val bridgedRows: Int,
    val bridgedCols: Int
) {
    val rows: Int get() = max(0, rowBounds.size - 1)
    val cols: Int get() = max(0, colBounds.size - 1)
    val mergedCells: List<TableCell> get() = cells.filter { it.isMerged }

    /** Cell covering (row, col), or null when the indices are outside. */
    fun cellAt(row: Int, col: Int): TableCell? = cells.firstOrNull { it.contains(row, col) }

    /**
     * Cells in the order a Persian table is read: rows top to bottom, columns
     * **right to left**.
     *
     * Reading order is a property of the document, not of the pixel lattice.  A
     * right-to-left form's first data column is the rightmost one; exporting the
     * columns left-to-right would put every value in the wrong field while every
     * individual character was read perfectly.
     */
    fun readingOrder(): List<TableCell> =
        cells.sortedWith(compareBy({ it.row }, { -(it.col) }))

    /** One-line Persian summary for the log and the review banner. */
    fun summaryFa(): String = buildString {
        append("ساختار: ").append(rows).append(" ردیف × ").append(cols).append(" ستون")
        if (mergedCells.isNotEmpty()) {
            append(" — ").append(mergedCells.size).append(" خانهٔ ادغام‌شده")
        }
        if (bridgedRows > 0 || bridgedCols > 0) {
            append(" — خطوط کم‌رنگ پل‌زده: ")
            append(bridgedRows).append(" افقی، ").append(bridgedCols).append(" عمودی")
        }
        val weakRows = rowConfidence.count { it < 0.5f }
        if (weakRows > 0) append(" — ").append(weakRows).append(" مرز ردیف کم‌اعتماد")
    }
}

object TableStructureBuilder {

    /** Share of a segment that must be ink for the rule to count as printed. */
    private const val SEGMENT_PRESENT = 0.45f

    /** Share of a whole line that must be printed before its gaps mean "merged". */
    private const val LINE_PRINTED = 0.40f

    /**
     * Read the structure of a table whose row and column positions are known.
     *
     * @param page the rectified page the bounds were measured on
     * @param rowBounds row boundaries (y), ascending, first = table top
     * @param colBounds column boundaries (x), ascending, first = table left
     * @param ink optional precomputed ink mask (saves a second threshold pass)
     */
    fun build(
        page: Gray,
        rowBounds: IntArray,
        colBounds: IntArray,
        ink: Gray? = null,
        /** Semantic columns known to contain one independent value per row. */
        unmergeableColumns: Set<Int> = emptySet(),
        /** Recovered full-width grid rules must not be re-merged by weak ink. */
        unmergeableRowBoundaries: Set<Int> = emptySet()
    ): TableStructure? {
        if (rowBounds.size < 2 || colBounds.size < 2) return null
        val rows = rowBounds.size - 1
        val cols = colBounds.size - 1
        val mask = ink ?: runCatching {
            ImageOps.adaptiveInk(
                ImageOps.flattenBackground(page, radius = max(8, min(page.w, page.h) / 60)),
                window = 41,
                k = 0.50
            )
        }.getOrNull() ?: return null

        // ---- 1. which segments are printed -------------------------------
        // hPresent[r][c]: interior row rule `r` (1..rows-1) across column `c`
        val hPresent = Array(rows + 1) { BooleanArray(cols) }
        val hCoverage = Array(rows + 1) { FloatArray(cols) }
        for (r in 1 until rows) {
            val y = rowBounds[r].coerceIn(0, page.h - 1)
            for (c in 0 until cols) {
                val x0 = colBounds[c]
                val x1 = colBounds[c + 1]
                val cov = segmentCoverage(mask, x0, x1, y, horizontal = true)
                hCoverage[r][c] = cov
                hPresent[r][c] = cov >= SEGMENT_PRESENT
            }
        }
        // vPresent[c][r]: interior column rule `c` (1..cols-1) across row `r`
        val vPresent = Array(cols + 1) { BooleanArray(rows) }
        val vCoverage = Array(cols + 1) { FloatArray(rows) }
        for (c in 1 until cols) {
            val x = colBounds[c].coerceIn(0, page.w - 1)
            for (r in 0 until rows) {
                val y0 = rowBounds[r]
                val y1 = rowBounds[r + 1]
                val cov = segmentCoverage(mask, y0, y1, x, horizontal = false)
                vCoverage[c][r] = cov
                vPresent[c][r] = cov >= SEGMENT_PRESENT
            }
        }

        // ---- 2. faint lines vs merged cells ------------------------------
        // A line whose *whole* length is barely printed is a faint rule, and it
        // stays a boundary.  A line that is printed in most places and missing in
        // one span means those two cells are one.
        val missingH = Array(rows + 1) { BooleanArray(cols) }
        val missingV = Array(cols + 1) { BooleanArray(rows) }
        var bridgedRows = 0
        var bridgedCols = 0
        for (r in 1 until rows) {
            val printedShare = hPresent[r].count { it }.toFloat() / cols
            if (printedShare < LINE_PRINTED) {
                bridgedRows++
                hPresent[r].fill(true)
            } else {
                for (c in 0 until cols) if (!hPresent[r][c]) missingH[r][c] = true
            }
        }
        for (c in 1 until cols) {
            val printedShare = vPresent[c].count { it }.toFloat() / rows
            if (printedShare < LINE_PRINTED) {
                bridgedCols++
                vPresent[c].fill(true)
            } else {
                for (r in 0 until rows) if (!vPresent[c][r]) missingV[c][r] = true
            }
        }

        // ---- 3. cells = connected regions of the lattice -----------------
        val parent = IntArray(rows * cols) { it }
        fun find(a: Int): Int {
            var x = a
            while (parent[x] != x) {
                parent[x] = parent[parent[x]]
                x = parent[x]
            }
            return x
        }
        fun union(a: Int, b: Int) {
            val ra = find(a)
            val rb = find(b)
            if (ra != rb) parent[rb] = ra
        }
        for (r in 0 until rows) {
            for (c in 0 until cols) {
                val here = r * cols + c
                if (c + 1 < cols && c !in unmergeableColumns && c + 1 !in unmergeableColumns &&
                    missingV[c + 1][r]) union(here, here + 1)
                if (r + 1 < rows && r + 1 !in unmergeableRowBoundaries && c !in unmergeableColumns && missingH[r + 1][c]) union(here, here + cols)
            }
        }
        val groups = LinkedHashMap<Int, MutableList<Int>>()
        for (i in 0 until rows * cols) groups.getOrPut(find(i)) { ArrayList() }.add(i)

        val cells = ArrayList<TableCell>(groups.size)
        for ((_, members) in groups) {
            val r0 = members.minOf { it / cols }
            val r1 = members.maxOf { it / cols }
            val c0 = members.minOf { it % cols }
            val c1 = members.maxOf { it % cols }
            var conf = 1f
            // The cell's own outer boundaries: their measured ink is the cell's
            // evidence.  Interior (missing) segments are, by construction, absent.
            for (r in r0..r1) {
                if (r == r0 && r0 > 0) conf = min(conf, hCoverage[r0][c0])
                if (r == r1 && r1 + 1 < rows) conf = min(conf, hCoverage[r1 + 1][c0])
            }
            for (c in c0..c1) {
                if (c == c0 && c0 > 0) conf = min(conf, vCoverage[c0][r0])
                if (c == c1 && c1 + 1 < cols) conf = min(conf, vCoverage[c1 + 1][r0])
            }
            cells.add(TableCell(r0, c0, r1 - r0 + 1, c1 - c0 + 1, conf.coerceIn(0f, 1f)))
        }

        val rowConfidence = FloatArray(rows) { r ->
            val above = if (r == 0) 1f else average(hCoverage[r])
            val below = if (r + 1 >= rows) 1f else average(hCoverage[r + 1])
            min(above, below)
        }
        val colConfidence = FloatArray(cols) { c ->
            val left = if (c == 0) 1f else average(vCoverage[c])
            val right = if (c + 1 >= cols) 1f else average(vCoverage[c + 1])
            min(left, right)
        }

        return TableStructure(
            rowBounds = rowBounds.copyOf(),
            colBounds = colBounds.copyOf(),
            cells = cells,
            rowConfidence = rowConfidence,
            colConfidence = colConfidence,
            bridgedRows = bridgedRows,
            bridgedCols = bridgedCols
        )
    }

    /**
     * Share of a rule segment that is ink, sampling a band of ±2 px around it.
     *
     * The band exists because a printed rule is one or two pixels thick and the
     * boundary measured by the projection is the *peak* of that rule: sampling a
     * single row would read the edge of the peak as "no ink" on half the form.
     */
    private fun segmentCoverage(mask: Gray, a: Int, b: Int, at: Int, horizontal: Boolean): Float {
        val lo = min(a, b)
        val hi = max(a, b)
        if (hi - lo < 3) return 1f
        var hits = 0
        var total = 0
        for (t in (lo + 2) until (hi - 1)) {
            if (horizontal) {
                if (at < 0 || at >= mask.h || t < 0 || t >= mask.w) continue
                var found = false
                for (d in -2..2) {
                    val y = at + d
                    if (y in 0 until mask.h && (mask.data[y * mask.w + t].toInt() and 0xFF) != 0) {
                        found = true
                        break
                    }
                }
                total++
                if (found) hits++
            } else {
                if (at < 0 || at >= mask.w || t < 0 || t >= mask.h) continue
                var found = false
                for (d in -2..2) {
                    val x = at + d
                    if (x in 0 until mask.w && (mask.data[t * mask.w + x].toInt() and 0xFF) != 0) {
                        found = true
                        break
                    }
                }
                total++
                if (found) hits++
            }
        }
        return if (total == 0) 1f else hits.toFloat() / total
    }

    private fun average(a: FloatArray): Float {
        if (a.isEmpty()) return 1f
        var s = 0f
        for (v in a) s += v
        return s / a.size
    }

    /** Cheap "does this structure look like a table" check for the log. */
    fun describe(structure: TableStructure): String = structure.summaryFa()

    /** Absolute difference of two structures, for tests and for diffing runs. */
    fun sameShape(a: TableStructure, b: TableStructure): Boolean =
        a.rows == b.rows && a.cols == b.cols && abs(a.mergedCells.size - b.mergedCells.size) == 0
}
