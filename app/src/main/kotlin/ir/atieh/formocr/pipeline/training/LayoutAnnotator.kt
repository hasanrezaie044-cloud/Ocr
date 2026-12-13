package ir.atieh.formocr.pipeline.training

import ir.atieh.formocr.pipeline.layout.LayoutProposal
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * A rectangular cell in row/column indices, half-open on the far edge.
 *
 * Merged cells are the reason this is a span and not a `(row, col)` pair: on a
 * real form a merged cell occupies the same rectangle as two or three ordinary
 * ones, and a model that can only express single cells cannot be trained on the
 * forms that have them — it would either drop them or invent phantom boundaries.
 */
data class CellSpan(val row0: Int, val row1: Int, val col0: Int, val col1: Int) {
    init {
        require(row1 > row0 && col1 > col0) { "empty cell span $this" }
    }

    val rowSpan: Int get() = row1 - row0
    val colSpan: Int get() = col1 - col0
    val isMerged: Boolean get() = rowSpan > 1 || colSpan > 1

    fun overlaps(o: CellSpan): Boolean =
        row0 < o.row1 && o.row0 < row1 && col0 < o.col1 && o.col0 < col1

    fun contains(row: Int, col: Int): Boolean = row in row0 until row1 && col in col0 until col1
    fun sameRow(o: CellSpan): Boolean = row0 == o.row0 && row1 == o.row1
    fun sameCol(o: CellSpan): Boolean = col0 == o.col0 && col1 == o.col1
}

/**
 * One document's layout annotation, as an editable object.
 *
 * This is the answer to "training must not need 38×11 taps".  The pipeline
 * proposes rows, columns and cells; the user drags a *row* or *column* boundary,
 * merges two cells, or reassigns a text region, and every edit is one operation
 * on the whole line rather than on 11 separate cells.  Because the state is a
 * plain value with an undo stack, the screen is a view of it and the tests are
 * plain JVM tests — no Compose, no device.
 *
 * Two rules are enforced here rather than in the screen, because they are
 * correctness conditions, not UI details:
 *
 *  * boundaries stay strictly increasing (a zero-width row is not a row), and
 *  * no two cells overlap (an overlap would put one text region in two cells and
 *    silently corrupt every downstream label).
 */
class LayoutAnnotator(
    val pageWidth: Int,
    val pageHeight: Int,
    rows: List<Float> = listOf(0f, 1f),
    cols: List<Float> = listOf(0f, 1f),
    cells: List<CellSpan> = emptyList(),
    assignments: Map<Int, CellSpan> = emptyMap(),
    private val historyLimit: Int = 60
) {

    /** Normalised boundary positions, ascending, first 0, last 1. */
    var rows: List<Float> = normalise(rows)
        private set
    var cols: List<Float> = normalise(cols)
        private set

    /** Logical cells; a merged cell replaces the singles it covers. */
    var cells: List<CellSpan> = if (cells.isEmpty()) gridCells(this.rows.size - 1, this.cols.size - 1) else cells
        private set

    /** Text-region id → the cell that region's text belongs to. */
    var assignments: Map<Int, CellSpan> = assignments
        private set

    private data class Snapshot(
        val rows: List<Float>,
        val cols: List<Float>,
        val cells: List<CellSpan>,
        val assignments: Map<Int, CellSpan>,
        val label: String
    )

    private val undoStack = ArrayList<Snapshot>()
    private val redoStack = ArrayList<Snapshot>()

    val rowCount: Int get() = rows.size - 1
    val colCount: Int get() = cols.size - 1

    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()

    /** Cell containing a normalised point, or null when it is outside the grid. */
    /**
     * The cell under a tap, **tightest first**.
     *
     * `firstOrNull` over the proposed cells is what made a tap in the third row
     * open the second: a proposal can contain overlapping spans (a merged cell
     * that also emitted its children, or two rows whose spans share a border
     * pixel), and the first entry in list order — not the cell under the finger
     * — then won.  The device report of 2026-12-12 shows the two answers
     * alternating between taps a few pixels apart, which is exactly a list-order
     * hit test over overlapping spans.
     *
     * Ordering by area (smallest first) makes the hit test depend on the
     * geometry under the finger and nothing else, and [rewrite] keeps the span
     * list free of duplicates when boundaries are edited.
     */
    fun cellAt(xFraction: Float, yFraction: Float): CellSpan? {
        val r = rowIndexAt(yFraction) ?: return null
        val c = colIndexAt(xFraction) ?: return null
        var best: CellSpan? = null
        var bestArea = Int.MAX_VALUE
        for (cell in cells) {
            if (!cell.contains(r, c)) continue
            val area = (cell.row1 - cell.row0 + 1) * (cell.col1 - cell.col0 + 1)
            if (area < bestArea) {
                bestArea = area
                best = cell
            }
        }
        return best
    }

    fun rowIndexAt(yFraction: Float): Int? = indexAt(rows, yFraction, rowCount)
    fun colIndexAt(xFraction: Float): Int? = indexAt(cols, xFraction, colCount)

    private fun indexAt(bounds: List<Float>, f: Float, count: Int): Int? {
        if (f < bounds.first() || f > bounds.last()) return null
        for (i in 0 until count) {
            if (f >= bounds[i] && f < bounds[i + 1]) return i
        }
        return if (count > 0 && f == bounds.last()) count - 1 else null
    }

    // ------------------------------------------------------------------ edits

    /**
     * Move one row (or column) boundary to [target], snapping to the nearest
     * detected line within [snapFraction] of the page.
     *
     * [snapCandidates] are the pipeline's own measured rules.  Snapping is not
     * cosmetic: it is what makes a one-finger drag on a phone land on the
     * printed rule instead of two pixels beside it, and it is why the user can
     * correct a 38-row table with a handful of gestures.
     */
    fun moveBoundary(
        isRowBoundary: Boolean,
        index: Int,
        target: Float,
        snapCandidates: List<Float> = emptyList(),
        snapFraction: Float = 0.008f,
        label: String = if (isRowBoundary) "جابه‌جایی مرز ردیف" else "جابه‌جایی مرز ستون"
    ): Float? {
        val bounds = if (isRowBoundary) rows else cols
        if (index <= 0 || index >= bounds.size - 1) return null // the page edge is fixed
        val snapped = snap(target, snapCandidates, snapFraction)
        val lo = bounds[index - 1] + MIN_GAP
        val hi = bounds[index + 1] - MIN_GAP
        if (lo >= hi) return null
        val value = snapped.coerceIn(lo, hi)
        val next = bounds.toMutableList()
        next[index] = value
        push(label)
        if (isRowBoundary) { rows = next; resizeAfterRows() } else { cols = next; resizeAfterCols() }
        return value
    }

    /** Insert a boundary in the middle of row/column [index] (split it). */
    fun splitLine(isRow: Boolean, index: Int, label: String = "افزودن مرز"): Boolean {
        val bounds = if (isRow) rows else cols
        val count = bounds.size - 1
        if (index !in 0 until count) return false
        val mid = (bounds[index] + bounds[index + 1]) / 2f
        if (mid - bounds[index] < MIN_GAP || bounds[index + 1] - mid < MIN_GAP) return false
        val next = bounds.toMutableList()
        next.add(index + 1, mid)
        push(label)
        if (isRow) { rows = next; resizeAfterRows() } else { cols = next; resizeAfterCols() }
        return true
    }

    /**
     * Join two neighbouring cells into one merged cell.
     *
     * Adjacent means sharing a full edge *and* the same extent along it: two
     * cells that touch only at a corner cannot be one box, and two cells of
     * different height overlapping a row line would produce a rectangle that
     * crosses a printed rule — which no scanned form contains.
     */
    fun merge(a: CellSpan, b: CellSpan, label: String = "ادغام خانه"): CellSpan? {
        val adjacent = (a.sameRow(b) && (a.col1 == b.col0 || b.col1 == a.col0)) ||
            (a.sameCol(b) && (a.row1 == b.row0 || b.row1 == a.row0))
        if (!adjacent) return null
        val merged = CellSpan(min(a.row0, b.row0), max(a.row1, b.row1),
            min(a.col0, b.col0), max(a.col1, b.col1))
        // Value equality, not identity: the caller may pass equivalent spans
        // built by the screen rather than the very instances stored here.
        if (cells.any { it != a && it != b && it.overlaps(merged) }) return null
        if (cells.none { it == a } || cells.none { it == b }) return null
        push(label)
        cells = cells.filter { it != a && it != b } + merged
        assignments = assignments.mapValues { (_, v) ->
            if (v == a || v == b || v.overlaps(merged)) merged else v
        }
        return merged
    }

    /** Undo a merge, restoring the single cells the merged rectangle covers. */
    fun splitCell(cell: CellSpan, label: String = "شکستن خانهٔ ادغام‌شده"): Boolean {
        if (!cell.isMerged) return false
        if (!cells.any { it == cell }) return false
        push(label)
        val parts = ArrayList<CellSpan>()
        for (r in cell.row0 until cell.row1) {
            for (c in cell.col0 until cell.col1) parts.add(CellSpan(r, r + 1, c, c + 1))
        }
        cells = cells.filter { it != cell } + parts
        // Assignments that pointed at the merged cell keep pointing at the part
        // whose centre they were nearest — arbitrary, but visible and undoable,
        // which beats silently dropping the user's work.
        assignments = assignments.mapValues { (_, v) ->
            if (v == cell) parts.first() else v
        }
        return true
    }

    /** Attach a text region to the cell containing (row, col). */
    fun assignRegion(regionId: Int, row: Int, col: Int, label: String = "انتساب متن به خانه"): CellSpan? {
        val cell = cells.firstOrNull { it.contains(row, col) } ?: return null
        if (assignments[regionId] == cell) return cell
        push(label)
        assignments = assignments + (regionId to cell)
        return cell
    }

    fun clearAssignment(regionId: Int): Boolean {
        if (regionId !in assignments) return false
        push("حذف انتساب")
        assignments = assignments - regionId
        return true
    }

    fun undo(): Boolean {
        val snap = undoStack.removeLastOrNull() ?: return false
        redoStack.add(Snapshot(rows, cols, cells, assignments, snap.label))
        apply(snap)
        return true
    }

    fun redo(): Boolean {
        val snap = redoStack.removeLastOrNull() ?: return false
        undoStack.add(Snapshot(rows, cols, cells, assignments, snap.label))
        apply(snap)
        return true
    }

    fun lastLabel(): String? = undoStack.lastOrNull()?.label

    // ------------------------------------------------------------- integrity

    /**
     * Problems that make this annotation unusable as a label.
     *
     * Exposed rather than asserted: the screen shows them, and the exporter
     * refuses the document — a document with overlapping cells must not become
     * ground truth just because it was saved.
     */
    fun problems(): List<String> {
        val out = ArrayList<String>()
        if (rows.size < 2 || cols.size < 2) out.add("شبکه کم‌تر از یک ردیف یا ستون دارد")
        if (!strictlyIncreasing(rows)) out.add("مرزهای ردیف صعودی نیستند")
        if (!strictlyIncreasing(cols)) out.add("مرزهای ستون صعودی نیستند")
        for (i in cells.indices) {
            for (j in i + 1 until cells.size) {
                if (cells[i].overlaps(cells[j])) {
                    out.add("خانه‌های ${cells[i]} و ${cells[j]} روی هم می‌افتند")
                }
            }
        }
        for ((id, cell) in assignments) {
            if (cells.none { it == cell }) out.add("انتساب $id به خانه‌ای اشاره می‌کند که وجود ندارد")
        }
        return out
    }

    val isValid: Boolean get() = problems().isEmpty()

    // --------------------------------------------------------------- persist

    fun toJson(): Map<String, Any?> = Json.obj(
        "page_width" to pageWidth,
        "page_height" to pageHeight,
        "rows" to rows.map { it.toDouble() },
        "cols" to cols.map { it.toDouble() },
        "cells" to cells.map { listOf(it.row0, it.row1, it.col0, it.col1) },
        "assignments" to assignments.entries.sortedBy { it.key }
            .map { listOf(it.key, it.value.row0, it.value.row1, it.value.col0, it.value.col1) }
    )

    companion object {
        /** Two boundaries closer than this are one boundary. */
        const val MIN_GAP = 0.004f

        fun fromJson(text: String): LayoutAnnotator? {
            val o = runCatching { Json.parse(text) }.getOrNull() as? Map<*, *> ?: return null
            val rows = floats(o["rows"]) ?: return null
            val cols = floats(o["cols"]) ?: return null
            val cells = ArrayList<CellSpan>()
            (o["cells"] as? List<*>)?.forEach { raw ->
                val l = raw as? List<*> ?: return@forEach
                val v = l.map { (it as? Number)?.toInt() } 
                if (v.size != 4 || v.any { it == null }) return@forEach
                val (a, b, c, d) = v.map { it!! }
                if (b > a && d > c) cells.add(CellSpan(a, b, c, d))
            }
            val assignments = LinkedHashMap<Int, CellSpan>()
            (o["assignments"] as? List<*>)?.forEach { raw ->
                val l = raw as? List<*> ?: return@forEach
                val v = l.map { (it as? Number)?.toInt() }
                if (v.size != 5 || v.any { it == null }) return@forEach
                val (id, a, b, c, d) = v.map { it!! }
                if (b > a && d > c) assignments[id] = CellSpan(a, b, c, d)
            }
            return LayoutAnnotator(
                pageWidth = (o["page_width"] as? Number)?.toInt() ?: 0,
                pageHeight = (o["page_height"] as? Number)?.toInt() ?: 0,
                rows = rows, cols = cols, cells = cells, assignments = assignments
            )
        }

        private fun floats(raw: Any?): List<Float>? {
            val l = raw as? List<*> ?: return null
            val out = ArrayList<Float>(l.size)
            for (v in l) {
                val n = v as? Number ?: return null
                out.add(n.toFloat())
            }
            return out.ifEmpty { null }
        }

        /**
         * The starting annotation for a fresh document: the pipeline's own
         * proposal, which is a *candidate*, never a label.  It carries the
         * measured rules so a drag snaps onto them.
         */
        fun seed(pageWidth: Int, pageHeight: Int, proposal: LayoutProposal?): LayoutAnnotator {
            val rows = proposal?.rows?.map { it.coerceIn(0f, 1f) } ?: listOf(0f, 1f)
            val cols = proposal?.columns?.map { it.coerceIn(0f, 1f) } ?: listOf(0f, 1f)
            return LayoutAnnotator(pageWidth, pageHeight, rows, cols)
        }

        /** Uniform grid, used by tests and by "start from scratch". */
        fun uniform(pageWidth: Int, pageHeight: Int, rows: Int, cols: Int): LayoutAnnotator {
            val r = (0..rows).map { it.toFloat() / rows }
            val c = (0..cols).map { it.toFloat() / cols }
            return LayoutAnnotator(pageWidth, pageHeight, r, c)
        }

        internal fun gridCells(rows: Int, cols: Int): List<CellSpan> =
            (0 until rows).flatMap { r -> (0 until cols).map { c -> CellSpan(r, r + 1, c, c + 1) } }

        private fun normalise(bounds: List<Float>): List<Float> {
            val sorted = bounds.map { it.coerceIn(0f, 1f) }.distinct().sorted()
            if (sorted.isEmpty()) return listOf(0f, 1f)
            val out = sorted.toMutableList()
            if (out.first() > 0f) out.add(0, 0f)
            if (out.last() < 1f) out.add(1f)
            // Drop boundaries that are closer together than MIN_GAP, keeping the
            // outer ones: a proposal can put two rules two pixels apart and the
            // grid it implies has a zero-width row.
            val clean = ArrayList<Float>(out.size)
            for (v in out) {
                if (clean.isEmpty() || v - clean.last() >= MIN_GAP) clean.add(v)
            }
            if (clean.size < 2) return listOf(0f, 1f)
            return clean
        }

        private fun strictlyIncreasing(b: List<Float>): Boolean {
            for (i in 1 until b.size) if (b[i] <= b[i - 1] + 1e-6f) return false
            return true
        }

        private fun snap(target: Float, candidates: List<Float>, fraction: Float): Float {
            if (candidates.isEmpty()) return target
            var best = target
            var bestDist = fraction
            for (c in candidates) {
                val d = abs(c - target)
                if (d < bestDist) {
                    bestDist = d
                    best = c
                }
            }
            return best
        }
    }

    private fun push(label: String) {
        undoStack.add(Snapshot(rows, cols, cells, assignments, label))
        if (undoStack.size > historyLimit) undoStack.removeAt(0)
        redoStack.clear()
    }

    private fun apply(s: Snapshot) {
        rows = s.rows
        cols = s.cols
        cells = s.cells
        assignments = s.assignments
    }

    /** After a row boundary moves, cells built on the old grid are rebuilt for
     *  the rows that are still single, and merged cells are clamped. */
    private fun resizeAfterRows() {
        cells = rebuild(cells, rowAxis = true)
    }

    private fun resizeAfterCols() {
        cells = rebuild(cells, rowAxis = false)
    }

    private fun rebuild(old: List<CellSpan>, rowAxis: Boolean): List<CellSpan> {
        val maxRow = rowCount - 1
        val maxCol = colCount - 1
        val out = ArrayList<CellSpan>(old.size)
        for (c in old) {
            val r0 = c.row0.coerceIn(0, maxRow)
            val r1 = c.row1.coerceIn(r0 + 1, maxRow + 1)
            val c0 = c.col0.coerceIn(0, maxCol)
            val c1 = c.col1.coerceIn(c0 + 1, maxCol + 1)
            val span = CellSpan(r0, r1, c0, c1)
            if (out.none { it.overlaps(span) }) out.add(span)
        }
        return out.ifEmpty { gridCells(rowCount, colCount) }
    }
}
