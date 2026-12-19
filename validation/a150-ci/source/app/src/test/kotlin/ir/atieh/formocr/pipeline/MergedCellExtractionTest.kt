package ir.atieh.formocr.pipeline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A merged cell must be *read once*, over the union of the slots it covers.
 *
 * The structure was already measured in 1.8.0, but extraction still walked the
 * full grid, so one value spanning two slots went to the recogniser twice and
 * each half came back as garbage. That is a layout failure wearing a recognition
 * failure's clothes: the digits were fine, the cut was not.
 */
class MergedCellExtractionTest {

    private fun page(w: Int = 600, h: Int = 400): Gray = Gray.of(w, h, 245)

    private fun grid(
        columnBounds: IntArray,
        rowTops: IntArray,
        template: Boolean = true
    ): FormGridDetector.Grid = FormGridDetector.Grid(
        columnBounds = columnBounds,
        columns = List(columnBounds.size - 1) { TableColumn.generic(it) },
        rowTops = rowTops,
        tableTop = rowTops.first(),
        tableBottom = rowTops.last(),
        tableLeft = columnBounds.first(),
        tableRight = columnBounds.last(),
        scale = 1.0,
        pitch = (rowTops.last() - rowTops.first()).toDouble() / (rowTops.size - 1),
        ruleHits = rowTops.size + columnBounds.size,
        firstVisibleColumn = 0,
        confidence = 0.9f,
        templateMatched = template
    )

    private fun structure(rows: Int, cols: Int, cells: List<TableCell>): TableStructure {
        val rowBounds = IntArray(rows + 1) { 40 + it * 60 }
        val colBounds = IntArray(cols + 1) { 60 + it * 120 }
        return TableStructure(
            rowBounds = rowBounds,
            colBounds = colBounds,
            cells = cells,
            rowConfidence = FloatArray(rows) { 1f },
            colConfidence = FloatArray(cols) { 1f },
            bridgedRows = 0,
            bridgedCols = 0
        )
    }

    @Test
    fun aMergeReadsOneCellOverTheUnionOfItsSlots() {
        // 3 rows x 3 columns, with rows 1-2 of column 1 merged into one cell.
        val g = grid(
            columnBounds = intArrayOf(60, 180, 300, 420),
            rowTops = intArrayOf(40, 100, 160, 220)
        )
        val cells = ArrayList<TableCell>()
        for (r in 0 until 3) {
            for (c in 0 until 3) {
                if (r == 2 && c == 1) continue // covered slot
                val span = if (r == 1 && c == 1) TableCell(1, 1, rowSpan = 2) else TableCell(r, c)
                cells.add(span)
            }
        }
        val st = structure(3, 3, cells)
        val out = CellExtractor.extract(g, page(), st)
        // Nine slots minus the one covered slot.
        assertEquals(8, out.size)
        assertEquals(1, CellExtractor.lastMergedRead)
        val merged = out.filter { it.row == 2 && it.column.key == "c1" }
        assertEquals("the merge is read at its anchor row only", 1, merged.size)
        val r = merged.first().rect
        assertTrue("top=${r.top} bottom=${r.bottom}", r.bottom - r.top > 100f)
    }

    @Test
    fun withoutAStructureEverySlotIsRead() {
        val g = grid(
            columnBounds = intArrayOf(60, 180, 300, 420),
            rowTops = intArrayOf(40, 100, 160, 220)
        )
        val out = CellExtractor.extract(g, page(), null)
        assertEquals(9, out.size)
        assertEquals(0, CellExtractor.lastMergedRead)
    }

    @Test
    fun theHeaderBandIsNotDataRowOne() {
        // The reported bug, without any image: a lattice whose first band is the
        // printed column-header row must number the *second* band as data row 1.
        val g = grid(
            columnBounds = intArrayOf(60, 180, 300, 420),
            rowTops = intArrayOf(40, 140, 200, 260, 320)
        )
        val page = page()
        // Ink in the header band and in the first two data bands, none in the last.
        for (x in 80 until 400 step 4) page[x, 90] = 30       // header band text
        for (x in 80 until 400 step 6) page[x, 170] = 30      // data row 1
        for (x in 80 until 400 step 6) page[x, 230] = 30      // data row 2

        val withHeader = CellExtractor.extract(g, page, headerRows = 1)
        assertEquals("شمارهٔ اولین ردیف داده باید ۱ باشد", 1, withHeader.minOf { it.row })
        val firstData = withHeader.first { it.row == 1 }
        assertEquals(
            "ردیف ۱ باید از باند دوم شروع شود",
            140f.toDouble(),
            firstData.rect.top.toDouble(),
            0.5
        )
        // The blank trailing band is not exported as an empty row.
        assertTrue(
            "باند بی‌جوهر نباید ردیف داده شود",
            withHeader.none { it.rect.top >= 320f }
        )

        // And without the header convention the header band *is* row 1 -- the old
        // behaviour, kept explicit so the difference is a tested fact.
        val noHeader = CellExtractor.extract(g, page, headerRows = 0)
        assertEquals(1, noHeader.minOf { it.row })
        assertEquals(40f.toDouble(), noHeader.first { it.row == 1 }.rect.top.toDouble(), 0.5)
    }

    @Test
    fun aStructureOfTheWrongSizeIsIgnored() {
        // A structure measured on a different grid must not silently drop slots.
        val g = grid(
            columnBounds = intArrayOf(60, 180, 300, 420),
            rowTops = intArrayOf(40, 100, 160, 220)
        )
        val st = structure(2, 2, listOf(TableCell(0, 0, colSpan = 2), TableCell(1, 0), TableCell(1, 1)))
        val out = CellExtractor.extract(g, page(), st)
        assertEquals(9, out.size)
    }

    @Test
    fun aColumnMergeWidensTheCrop() {
        val g = grid(
            columnBounds = intArrayOf(60, 180, 300, 420),
            rowTops = intArrayOf(40, 100, 160, 220)
        )
        val cells = ArrayList<TableCell>()
        for (r in 0 until 3) {
            for (c in 0 until 3) {
                if (r == 0 && c == 1) continue // covered by the merge
                val span = if (r == 0 && c == 0) TableCell(0, 0, colSpan = 2) else TableCell(r, c)
                cells.add(span)
            }
        }
        val out = CellExtractor.extract(g, page(), structure(3, 3, cells))
        assertEquals(8, out.size)
        val merged = out.first { it.row == 1 && it.column.key == "c0" }
        assertTrue(
            "the merged crop must be wider than one column: ${merged.rect.left}..${merged.rect.right}",
            merged.rect.right - merged.rect.left > 200f
        )
    }
}
