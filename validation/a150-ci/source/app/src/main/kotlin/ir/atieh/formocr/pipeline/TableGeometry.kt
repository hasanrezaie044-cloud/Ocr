package ir.atieh.formocr.pipeline

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * The one table geometry the whole application works from.
 *
 * ## Why this type exists
 *
 * Before it there were three independent ideas of "where the table is":
 *
 *  * the live camera overlay ([ui.DocumentAnalyzer]) drew a table quad from the
 *    preview frame;
 *  * the Table Structure screen annotated a *different image* -- the picked
 *    photo downscaled to 1600 px, never rectified -- and proposed rows and
 *    columns with the learned scorer;
 *  * the OCR pipeline detected the grid again, from scratch, on the rectified
 *    page, with [FormGridDetector].
 *
 * Nothing passed geometry from one to another.  That is the root cause of the
 * reported symptom: the Table Structure screen showed 40 rows and 13 columns of
 * a photo, the OCR run found 38 and 11 on the rectified page, and a value read
 * from the first data row was highlighted against the second -- not because of
 * an index bug in one place, but because two different lattices were being
 * compared and neither knew about the other.
 *
 * A [TableGeometry] is expressed in **page pixels** -- the rectified frame that
 * cells are actually cut from -- and records the frame it came from, so the
 * transformation is reversible.  `confirmed = true` means a human looked at the
 * lines and accepted them; the OCR pipeline must then use them verbatim instead
 * of detecting anything.
 */
data class TableGeometry(
    val pageWidth: Int,
    val pageHeight: Int,
    /** Ascending y of every horizontal rule, size = rows + 1. */
    val rowLines: FloatArray,
    /** Ascending x of every vertical rule, size = cols + 1. */
    val colLines: FloatArray,
    /**
     * Cells, row-major.  Merged cells appear once, at their anchor, with spans;
     * the slots they cover do not appear separately.
     */
    val cells: List<GeometryCell> = emptyList(),
    /** Source frame the geometry was measured on, for the reversible transform. */
    val sourceWidth: Int = pageWidth,
    val sourceHeight: Int = pageHeight,
    /** 8 values TL,TR,BR,BL in source pixels; null when the page was already a scan. */
    val documentQuad: FloatArray? = null,
    /** Leading rows that are headers, excluded from data-row numbering. */
    val headerRows: Int = 0,
    val confidence: Float = 1f,
    /** True when a human confirmed this exact lattice; OCR must not re-detect. */
    val confirmed: Boolean = false,
    /** "detector" | "layout-editor" | "template" */
    val origin: String = "detector"
) {
    val rows: Int get() = max(0, rowLines.size - 1)
    val cols: Int get() = max(0, colLines.size - 1)
    val dataRows: Int get() = max(0, rows - headerRows)
    val merged: List<GeometryCell> get() = cells.filter { it.isMerged }

    /** Pixel box of a cell, union included. */
    fun box(cell: GeometryCell): CellRect = box(cell.row, cell.col, cell.rowSpan, cell.colSpan)

    fun box(row: Int, col: Int, rowSpan: Int = 1, colSpan: Int = 1): CellRect {
        val top = rowLines.getOrElse(row) { rowLines.lastOrNull() ?: 0f }
        val bottom = rowLines.getOrElse(row + rowSpan) { rowLines.lastOrNull() ?: 0f }
        val left = colLines.getOrElse(col) { colLines.lastOrNull() ?: 0f }
        val right = colLines.getOrElse(col + colSpan) { colLines.lastOrNull() ?: 0f }
        return CellRect(left, top, right, bottom)
    }

    /** Cell covering (row, col), 0-based, or null outside the lattice. */
    fun cellAt(row: Int, col: Int): GeometryCell? = cells.firstOrNull { it.contains(row, col) }

    /**
     * Cells in Persian reading order: rows top to bottom, columns **right to
     * left**.  One function, used by the OCR mapping, the review overlay and the
     * export, so ordering cannot differ between them.
     */
    fun readingOrder(): List<GeometryCell> = cells.sortedWith(compareBy({ it.row }, { -it.col }))

    /**
     * Everything that makes a lattice unusable, in Persian, or an empty list.
     *
     * The checks are about *self-consistency*, not about matching some expected
     * form: a table with 12 rows and 4 columns is fine if its lines are ordered
     * and its cells are inside it.  Refusing unusual but valid layouts would be
     * the same mistake as accepting broken ones.
     */
    fun problems(): List<String> {
        val out = ArrayList<String>()
        if (rowLines.any { !it.isFinite() } || colLines.any { !it.isFinite() } ||
            documentQuad?.any { !it.isFinite() } == true || !confidence.isFinite() ||
            cells.any { !it.confidence.isFinite() }) out.add("مختصات یا اعتماد نامتناهی/نامعتبر است")
        if (sourceWidth <= 0 || sourceHeight <= 0) out.add("ابعاد منبع نامعتبر است")
        if (documentQuad != null && documentQuad.size != 8) out.add("چهارگوشه نامعتبر است")
        if (pageWidth < 200 || pageHeight < 200) out.add("ابعاد صفحه نامعتبر است")
        if (rows < 1 || cols < 1) out.add("ردیف یا ستون ندارد")
        if (rowLines.size != rows + 1) out.add("تعداد خطوط افقی با ردیف‌ها نمی‌خواند")
        if (colLines.size != cols + 1) out.add("تعداد خطوط عمودی با ستون‌ها نمی‌خواند")
        for (i in 1 until rowLines.size) {
            if (rowLines[i] <= rowLines[i - 1]) {
                out.add("خطوط افقی مرتب نیستند (${i})")
                break
            }
        }
        for (i in 1 until colLines.size) {
            if (colLines[i] <= colLines[i - 1]) {
                out.add("خطوط عمودی مرتب نیستند (${i})")
                break
            }
        }
        if (rowLines.isNotEmpty()) {
            if (rowLines.first() < -2f || rowLines.last() > pageHeight + 2f) {
                out.add("خطوط افقی بیرون از صفحه‌اند")
            }
        }
        if (colLines.isNotEmpty()) {
            if (colLines.first() < -2f || colLines.last() > pageWidth + 2f) {
                out.add("خطوط عمودی بیرون از صفحه‌اند")
            }
        }
        if (headerRows < 0 || headerRows > rows) out.add("سرردیف‌ها نامعتبرند")
        // Overlap: two cells may not own the same slot.
        val seen = HashMap<Int, Int>()
        for (c in cells) {
            if (c.row < 0 || c.col < 0 || c.rowSpan < 1 || c.colSpan < 1) {
                out.add("خانهٔ نامعتبر در (${c.row},${c.col})")
                break
            }
            if (c.endRow > rows || c.endCol > cols) {
                out.add("خانه از جدول بیرون می‌زند (${c.row},${c.col})")
                break
            }
            for (r in c.row until c.endRow) {
                for (k in c.col until c.endCol) {
                    val key = r * 4096 + k
                    val prev = seen.put(key, c.row * 4096 + c.col)
                    if (prev != null) {
                        out.add("خانه‌ها روی هم می‌افتند (${r},${k})")
                        break
                    }
                }
            }
            if (out.any { it.startsWith("خانه‌ها روی هم") }) break
        }
        return out
    }

    fun isValid(): Boolean = problems().isEmpty()

    /** One-line Persian summary for the log, the banner and the export note. */
    fun summaryFa(): String = buildString {
        append(rows).append(" ردیف × ").append(cols).append(" ستون")
        if (headerRows > 0) append(" (${headerRows} سرردیف) ")
        if (merged.isNotEmpty()) append(" — ${merged.size} خانهٔ ادغام‌شده")
        append(" — اعتماد ").append("%.2f".format(confidence))
        append(if (confirmed) " — تأییدشده" else " — خودکار")
    }

    /**
     * The same lattice expressed on a page of another resolution.
     *
     * A geometry is measured on the rectified page of one scan; the next scan of
     * the same form may be rectified at a slightly different size (the capture
     * resolution differs, and the long edge is capped).  Scaling the *lines* --
     * not the page -- keeps rows and columns on the rules, which is the whole
     * point of storing them.
     */
    fun rescaledTo(width: Int, height: Int): TableGeometry {
        if (width <= 0 || height <= 0) return this
        if (width == pageWidth && height == pageHeight) return this
        val fx = width.toFloat() / pageWidth.coerceAtLeast(1)
        val fy = height.toFloat() / pageHeight.coerceAtLeast(1)
        return copy(
            pageWidth = width,
            pageHeight = height,
            rowLines = FloatArray(rowLines.size) { rowLines[it] * fy },
            colLines = FloatArray(colLines.size) { colLines[it] * fx }
        )
    }

    /** Copy with a different confirmation state and origin. */
    fun asConfirmed(origin: String = "layout-editor"): TableGeometry =
        copy(confirmed = true, origin = origin)

    /**
     * Builds a [FormGridDetector.Grid] from this geometry so every existing
     * consumer -- cell cutting, row assembly, export, overlay -- runs on the
     * confirmed lines instead of a fresh detection.  Slopes are zero because a
     * confirmed lattice is already measured on the rectified page, where the
     * rules are straight by construction.
     */
    fun toGrid(
        columns: List<TableColumn>,
        templateMatched: Boolean = true
    ): FormGridDetector.Grid {
        val rowTops = IntArray(rowLines.size) { rowLines[it].roundToInt() }
        val colBounds = IntArray(colLines.size) { colLines[it].roundToInt() }
        val left = colBounds.firstOrNull() ?: 0
        val right = colBounds.lastOrNull() ?: pageWidth
        return FormGridDetector.Grid(
            columnBounds = colBounds,
            columns = columns,
            rowTops = rowTops,
            tableTop = rowTops.firstOrNull() ?: 0,
            tableBottom = rowTops.lastOrNull() ?: pageHeight,
            tableLeft = left,
            tableRight = right,
            scale = 1.0,
            pitch = if (rowTops.size > 1) {
                (rowTops.last() - rowTops.first()).toDouble() / (rowTops.size - 1)
            } else 0.0,
            ruleHits = rowTops.size + colBounds.size,
            firstVisibleColumn = 0,
            confidence = confidence,
            rowSlopes = FloatArray(rowTops.size) { 0f },
            centreX = left + (right - left) / 2f,
            templateMatched = templateMatched,
            layoutAssisted = false
        )
    }

    /**
     * Plain-text serialisation.
     *
     * Deliberately not JSON: `org.json` is stubbed in JVM unit tests
     * (`unitTests.isReturnDefaultValues = true`), so a JSON round-trip cannot be
     * regression-tested in CI.  This format can be, and it is also what the
     * backup embeds -- one line per field, floats with full precision, cells as
     * `row:col:rowSpan:colSpan:confidence`.
     */
    fun toText(): String = buildString {
        append("version=").append(FORMAT).append('\n')
        append("page=").append(pageWidth).append('x').append(pageHeight).append('\n')
        append("source=").append(sourceWidth).append('x').append(sourceHeight).append('\n')
        append("header=").append(headerRows).append('\n')
        append("confidence=").append(confidence).append('\n')
        append("confirmed=").append(if (confirmed) 1 else 0).append('\n')
        append("origin=").append(origin).append('\n')
        append("rows=").append(rowLines.joinToString(",")).append('\n')
        append("cols=").append(colLines.joinToString(",")).append('\n')
        documentQuad?.let { q -> append("quad=").append(q.joinToString(",")).append('\n') }
        append("cells=")
        append(cells.joinToString(";") { "${it.row}:${it.col}:${it.rowSpan}:${it.colSpan}:${it.confidence}" })
        append('\n')
    }

    /** Structure (merges, bridged lines) implied by this geometry. */
    fun structure(): TableStructure {
        val rowConf = FloatArray(rows) { rowConfidence(rowLines[it], rowLines[it + 1]) }
        val colConf = FloatArray(cols) { confidence }
        val list = if (cells.isNotEmpty()) {
            cells.map { TableCell(it.row, it.col, it.rowSpan, it.colSpan, it.confidence) }
        } else {
            val built = ArrayList<TableCell>(rows * cols)
            for (r in 0 until rows) for (c in 0 until cols) built.add(TableCell(r, c, 1, 1, confidence))
            built
        }
        return TableStructure(
            rowBounds = IntArray(rowLines.size) { rowLines[it].roundToInt() },
            colBounds = IntArray(colLines.size) { colLines[it].roundToInt() },
            cells = list,
            rowConfidence = rowConf,
            colConfidence = colConf,
            bridgedRows = 0,
            bridgedCols = 0
        )
    }

    private fun rowConfidence(top: Float, bottom: Float): Float =
        if (bottom - top < 6f) 0f else confidence

    companion object {
        const val FORMAT = 1

        fun fromText(text: String): TableGeometry? = runCatching {
            val map = HashMap<String, String>()
            for (line in text.lineSequence()) {
                val i = line.indexOf('=')
                if (i <= 0) continue
                map[line.substring(0, i).trim()] = line.substring(i + 1).trim()
            }
            val page = map["page"]?.split('x') ?: return null
            if (page.size != 2) return null
            val rows = map["rows"]?.split(',')?.mapNotNull { it.toFloatOrNull() }?.toFloatArray()
                ?: return null
            val cols = map["cols"]?.split(',')?.mapNotNull { it.toFloatOrNull() }?.toFloatArray()
                ?: return null
            val cells = ArrayList<GeometryCell>()
            map["cells"]?.takeIf { it.isNotBlank() }?.split(';')?.forEach { spec ->
                val f = spec.split(':')
                if (f.size >= 2) {
                    cells.add(
                        GeometryCell(
                            row = f[0].toIntOrNull() ?: 0,
                            col = f[1].toIntOrNull() ?: 0,
                            rowSpan = max(1, f.getOrNull(2)?.toIntOrNull() ?: 1),
                            colSpan = max(1, f.getOrNull(3)?.toIntOrNull() ?: 1),
                            confidence = f.getOrNull(4)?.toFloatOrNull() ?: 1f
                        )
                    )
                }
            }
            val source = map["source"]?.split('x')
            TableGeometry(
                pageWidth = page[0].toIntOrNull() ?: 0,
                pageHeight = page[1].toIntOrNull() ?: 0,
                rowLines = rows,
                colLines = cols,
                cells = cells,
                sourceWidth = source?.getOrNull(0)?.toIntOrNull() ?: (page[0].toIntOrNull() ?: 0),
                sourceHeight = source?.getOrNull(1)?.toIntOrNull() ?: (page[1].toIntOrNull() ?: 0),
                documentQuad = map["quad"]?.split(',')?.mapNotNull { it.toFloatOrNull() }?.toFloatArray()
                    ?.takeIf { it.size == 8 },
                headerRows = map["header"]?.toIntOrNull() ?: 0,
                confidence = map["confidence"]?.toFloatOrNull() ?: 1f,
                confirmed = map["confirmed"] == "1",
                origin = map["origin"] ?: "detector"
            )
        }.getOrNull()

        /** Geometry measured by [FormGridDetector] on a rectified page. */
        fun fromGrid(
            grid: FormGridDetector.Grid,
            pageWidth: Int,
            pageHeight: Int,
            structure: TableStructure? = null,
            confirmed: Boolean = false,
            origin: String = "detector",
            headerRows: Int = 0
        ): TableGeometry {
            val rowLines = FloatArray(grid.rowTops.size) { grid.rowTops[it].toFloat() }
            val colLines = FloatArray(grid.columnBounds.size) { grid.columnBounds[it].toFloat() }
            val cells = ArrayList<GeometryCell>()
            if (structure != null &&
                structure.rows == rowLines.size - 1 &&
                structure.cols == colLines.size - 1
            ) {
                for (c in structure.cells) {
                    cells.add(GeometryCell(c.row, c.col, c.rowSpan, c.colSpan, c.confidence))
                }
            } else {
                for (r in 0 until (rowLines.size - 1).coerceAtLeast(0)) {
                    for (c in 0 until (colLines.size - 1).coerceAtLeast(0)) {
                        cells.add(GeometryCell(r, c))
                    }
                }
            }
            return TableGeometry(
                pageWidth = pageWidth,
                pageHeight = pageHeight,
                rowLines = rowLines,
                colLines = colLines,
                cells = cells,
                headerRows = headerRows,
                confidence = grid.confidence,
                confirmed = confirmed,
                origin = origin
            )
        }

        /**
         * Cheap, scale-tolerant fingerprint of a page, used to find the geometry
         * a user confirmed for *this* document.
         *
         * A 16x16 grid of block means, quantised to 32 levels, is stable under a
         * few percent of scaling and a couple of grey levels of exposure and
         * unstable between different forms -- which is what is wanted: a
         * confirmed lattice must not be applied to a different document, and
         * must still be found when the same form is photographed again.
         */
        fun signature(page: Gray): String {
            val gw = 16
            val gh = 16
            val sb = StringBuilder(gw * gh)
            val bw = max(1, page.w / gw)
            val bh = max(1, page.h / gh)
            for (gy in 0 until gh) {
                for (gx in 0 until gw) {
                    var sum = 0L
                    var n = 0
                    val y0 = gy * page.h / gh
                    val y1 = minOf(page.h, y0 + bh)
                    val x0 = gx * page.w / gw
                    val x1 = minOf(page.w, x0 + bw)
                    var y = y0
                    while (y < y1) {
                        var x = x0
                        while (x < x1) {
                            sum += page.data[y * page.w + x].toInt() and 0xFF
                            n++
                            x++
                        }
                        y++
                    }
                    val mean = if (n == 0) 0 else (sum / n).toInt()
                    sb.append(('a' + (mean * 32 / 256).coerceIn(0, 31)))
                }
            }
            return sb.toString()
        }

        /** How different two [signature]s are, 0..1 (share of differing cells). */
        fun signatureDistance(a: String, b: String): Double {
            if (a.length != b.length || a.isEmpty()) return 1.0
            var diff = 0
            for (i in a.indices) if (a[i] != b[i]) diff++
            return diff.toDouble() / a.length
        }

        /** True when the two geometries describe the same lattice within a pixel or two. */
        fun sameLattice(a: TableGeometry, b: TableGeometry, tolerance: Float = 3f): Boolean {
            if (a.rowLines.size != b.rowLines.size || a.colLines.size != b.colLines.size) return false
            for (i in a.rowLines.indices) if (abs(a.rowLines[i] - b.rowLines[i]) > tolerance) return false
            for (i in a.colLines.indices) if (abs(a.colLines[i] - b.colLines[i]) > tolerance) return false
            return true
        }
    }
}

/** One cell of a [TableGeometry], by index rather than by pixels. */
data class GeometryCell(
    val row: Int,
    val col: Int,
    val rowSpan: Int = 1,
    val colSpan: Int = 1,
    val confidence: Float = 1f
) {
    val isMerged: Boolean get() = rowSpan > 1 || colSpan > 1
    val endRow: Int get() = row + rowSpan
    val endCol: Int get() = col + colSpan

    fun contains(r: Int, c: Int): Boolean = r in row until endRow && c in col until endCol
}
