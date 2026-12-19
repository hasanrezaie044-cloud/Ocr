package ir.atieh.formocr.pipeline

import ir.atieh.formocr.data.TableGeometryStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The shared table geometry: one lattice, one set of coordinates.
 *
 * These tests exist because the reported bug was *not* an index typo.  The Table
 * Structure screen annotated a raw photo with one algorithm and the OCR pipeline
 * detected a rectified page with another, so a value read from the first data row
 * was shown against the second: two lattices compared to each other.  The fix is
 * a single geometry that both workflows use, and these tests pin the properties
 * that make it single:
 *
 *  * the text round-trip is lossless (it is what persistence and backup use);
 *  * a geometry built from a detected grid produces byte-identical cell rects
 *    when the extractor runs on it -- no second detection, no shift;
 *  * row and column indices mean the same thing everywhere;
 *  * ordering is RTL for Persian;
 *  * invalid lattices are refused rather than exported.
 */
class TableGeometryTest {

    private fun geometry(
        rows: FloatArray = floatArrayOf(100f, 160f, 220f, 280f),
        cols: FloatArray = floatArrayOf(80f, 300f, 520f),
        cells: List<GeometryCell>? = null
    ): TableGeometry {
        // A lattice with no explicit cells means one cell per slot, which is what
        // fromGrid produces for a table without merges.
        val list = cells ?: ArrayList<GeometryCell>().apply {
            for (r in 0 until rows.size - 1) for (c in 0 until cols.size - 1) add(GeometryCell(r, c))
        }
        return TableGeometry(
            pageWidth = 600,
            pageHeight = 900,
            rowLines = rows,
            colLines = cols,
            cells = list,
            confidence = 0.9f,
            confirmed = true,
            origin = "layout-editor"
        )
    }

    private fun page(): Gray = Gray.of(600, 900, 245)

    private fun grid(): FormGridDetector.Grid = FormGridDetector.Grid(
        columnBounds = intArrayOf(80, 300, 520),
        columns = List(2) { TableColumn.generic(it) },
        rowTops = intArrayOf(100, 160, 220, 280),
        tableTop = 100,
        tableBottom = 280,
        tableLeft = 80,
        tableRight = 520,
        scale = 1.0,
        pitch = 60.0,
        ruleHits = 7,
        firstVisibleColumn = 0,
        confidence = 0.9f
    )

    // ---------------------------------------------------------------- storage

    @Test
    fun theTextRoundTripKeepsEveryLineAndCell() {
        val g = geometry(
            cells = listOf(
                GeometryCell(0, 0, 1, 1, 0.8f),
                GeometryCell(1, 0, 2, 1, 0.7f),
                GeometryCell(2, 1, 1, 1, 1f)
            )
        ).copy(headerRows = 1, documentQuad = floatArrayOf(1f, 2f, 3f, 4f, 5f, 6f, 7f, 8f))
        val back = TableGeometry.fromText(g.toText())
        assertNotNull("متن ذخیره‌شده باید دوباره خوانده شود", back)
        back!!
        assertEquals(g.pageWidth, back.pageWidth)
        assertEquals(g.pageHeight, back.pageHeight)
        assertEquals(g.headerRows, back.headerRows)
        assertEquals(g.confirmed, back.confirmed)
        assertEquals(g.origin, back.origin)
        assertEquals(g.rowLines.size, back.rowLines.size)
        for (i in g.rowLines.indices) assertEquals(g.rowLines[i].toDouble(), back.rowLines[i].toDouble(), 0.01)
        for (i in g.colLines.indices) assertEquals(g.colLines[i].toDouble(), back.colLines[i].toDouble(), 0.01)
        assertEquals(g.cells.size, back.cells.size)
        val merged = back.cells.first { it.row == 1 && it.col == 0 }
        assertEquals(2, merged.rowSpan)
        assertEquals(0.7f.toDouble(), merged.confidence.toDouble(), 0.001)
        assertEquals(8, back.documentQuad?.size)
    }

    @Test
    fun theStoreKeepsAConfirmedGeometryAcrossInstances() {
        val root = File(System.getProperty("java.io.tmpdir"), "geo-test-" + System.nanoTime())
        try {
            val g = geometry()
            val sig = TableGeometry.signature(page())
            TableGeometryStore.save(root, g, sig, note = "تست", id = "geo-test")
            // A second "app run": nothing cached, read from disk.
            val found = TableGeometryStore.findConfirmed(root, sig)
            assertNotNull("هندسهٔ تأییدشده باید از دیسک پیدا شود", found)
            assertEquals(g.rows, found!!.geometry.rows)
            // A different page fingerprint must not receive this geometry.
            val other = TableGeometry.signature(Gray.of(600, 900, 245).also { p ->
                for (y in 300 until 600) for (x in 100 until 500) p[x, y] = 30
            })
            assertNull(TableGeometryStore.findConfirmed(root, other))
            // Backup text -> restore into a fresh root.
            val text = TableGeometryStore.exportText(root)
            val root2 = File(System.getProperty("java.io.tmpdir"), "geo-test2-" + System.nanoTime())
            assertEquals(1, TableGeometryStore.importText(root2, text))
            assertNotNull(TableGeometryStore.findConfirmed(root2, sig))
            root2.deleteRecursively()
        } finally {
            root.deleteRecursively()
        }
    }

    // ------------------------------------------------------------ validation

    @Test
    fun aValidLatticeHasNoProblems() {
        assertTrue(geometry().problems().isEmpty())
    }

    @Test
    fun unorderedLinesAreRefused() {
        val g = geometry(rows = floatArrayOf(100f, 220f, 160f, 280f))
        assertFalse(g.problems().isEmpty())
    }

    @Test
    fun overlappingCellsAreRefused() {
        val g = geometry(
            cells = listOf(
                GeometryCell(0, 0, 2, 2),
                GeometryCell(1, 1) // inside the merge
            )
        )
        assertTrue(g.problems().any { it.contains("روی هم") })
    }

    @Test
    fun aCellThatLeavesTheTableIsRefused() {
        val g = geometry(cells = listOf(GeometryCell(2, 0, 3, 1)))
        assertTrue(g.problems().any { it.contains("بیرون") })
    }

    @Test
    fun anUnusualButConsistentTableIsAccepted() {
        // Two rows, five columns: not the work form, still a valid table.
        val g = geometry(
            rows = floatArrayOf(10f, 500f, 800f),
            cols = floatArrayOf(5f, 100f, 200f, 300f, 400f, 590f)
        )
        assertTrue("جداول غیرمعمول ولی سازگار نباید رد شوند", g.problems().isEmpty())
        assertEquals(2, g.rows)
        assertEquals(5, g.cols)
    }

    // ------------------------------------------------------- shared lattice

    @Test
    fun theGridBuiltFromAGeometryReproducesItExactly() {
        val g = geometry()
        val built = g.toGrid(List(2) { TableColumn.generic(it) })
        assertEquals(g.rowLines.size, built.rowTops.size)
        for (i in g.rowLines.indices) assertEquals(g.rowLines[i].toInt(), built.rowTops[i])
        for (i in g.colLines.indices) assertEquals(g.colLines[i].toInt(), built.columnBounds[i])
        assertEquals(g.rows, built.rows)
        assertEquals(g.cols, built.columns.size)
    }

    @Test
    fun cellsCutFromTheGeometryHaveTheGeometrysOwnBoxes() {
        // The identity that matters: the coordinates used for cutting, for the
        // overlay and for the export are the same coordinates the user confirmed.
        val g = geometry()
        val built = g.toGrid(List(2) { TableColumn.generic(it) })
        val cells = CellExtractor.extract(built, page())
        assertEquals(g.rows * g.cols, cells.size)
        for (c in cells) {
            val row = c.row - 1 // Cell.row is 1-based for display
            val col = listOf("c0", "c1").indexOf(c.column.key)
            val box = g.box(row, col)
            assertEquals(box.left.toDouble(), c.rect.left.toDouble(), 0.01)
            assertEquals(box.top.toDouble(), c.rect.top.toDouble(), 0.01)
            assertEquals(box.right.toDouble(), c.rect.right.toDouble(), 0.01)
            assertEquals(box.bottom.toDouble(), c.rect.bottom.toDouble(), 0.01)
        }
    }

    @Test
    fun aDetectedGridAndItsGeometryDescribeTheSameLattice() {
        val g = grid()
        val geo = TableGeometry.fromGrid(g, 600, 900)
        assertTrue(TableGeometry.sameLattice(geo, geo.copy()))
        assertTrue(TableGeometry.sameLattice(geo, geo.rescaledTo(600, 900)))
        // A one-row-deep shift is a different lattice, not a rounding difference.
        val shifted = geo.copy(rowLines = FloatArray(geo.rowLines.size) { geo.rowLines[it] + 60f })
        assertFalse(TableGeometry.sameLattice(geo, shifted))
    }

    @Test
    fun everySlotOfAPlainGeometryIsCoveredOnce() {
        val g = geometry()
        val perSlot = HashMap<Int, Int>()
        for (c in g.cells) {
            for (r in c.row until c.endRow) {
                for (k in c.col until c.endCol) {
                    val key = r * 100 + k
                    perSlot[key] = (perSlot[key] ?: 0) + 1
                }
            }
        }
        assertEquals(g.rows * g.cols, perSlot.size)
        assertTrue(perSlot.values.all { it == 1 })
    }

    // -------------------------------------------------- rows, columns, order

    @Test
    fun rowAndColumnIndicesAddressTheirOwnLines() {
        val g = geometry()
        // Row 0 is the *first* row, its top is the first line: the off-by-one that
        // showed row 1's value against row 2 cannot survive this assertion.
        assertEquals(100f.toDouble(), g.box(0, 0).top.toDouble(), 0.01)
        assertEquals(160f.toDouble(), g.box(0, 0).bottom.toDouble(), 0.01)
        assertEquals(160f.toDouble(), g.box(1, 0).top.toDouble(), 0.01)
        assertEquals(300f.toDouble(), g.box(0, 1).left.toDouble(), 0.01)
        val last = g.box(g.rows - 1, g.cols - 1)
        assertEquals(280f.toDouble(), last.bottom.toDouble(), 0.01)
    }

    @Test
    fun readingOrderIsRowMajorRightToLeft() {
        val cells = ArrayList<GeometryCell>()
        for (r in 0 until 3) for (c in 0 until 4) cells.add(GeometryCell(r, c))
        val g = geometry(cells = cells)
        val order = g.readingOrder()
        assertEquals(12, order.size)
        assertEquals(3, order.first().col)          // rightmost column first
        assertEquals(0, order.first().row)
        assertEquals(0, order.last().col)           // leftmost column last
        assertEquals(2, order.last().row)
    }

    @Test
    fun mergedCellsAreIncludedOnceInReadingOrder() {
        val g = geometry(
            cells = listOf(
                GeometryCell(0, 0, 1, 2),
                GeometryCell(1, 0),
                GeometryCell(1, 1),
                GeometryCell(2, 0),
                GeometryCell(2, 1)
            )
        )
        assertEquals(5, g.readingOrder().size)
        assertEquals(1, g.merged.size)
        assertEquals(0, g.readingOrder().first { it.isMerged }.row)
    }

    // ---------------------------------------------------------- transforms

    @Test
    fun rescalingKeepsEveryLineOnItsRule() {
        val g = geometry()
        val half = g.rescaledTo(300, 450)
        assertEquals(300, half.pageWidth)
        assertEquals(450, half.pageHeight)
        assertEquals(50f.toDouble(), half.rowLines[0].toDouble(), 0.01)
        assertEquals(140f.toDouble(), half.rowLines[3].toDouble(), 0.01)
        assertEquals(260f.toDouble(), half.colLines[2].toDouble(), 0.01)
        // Both lattices describe the same table, so the cells stay aligned.
        assertEquals(half.rowLines.size, g.rowLines.size)
    }

    @Test
    fun aSignatureIsStableForTheSamePageAndDifferentForAnother() {
        val a = page()
        val b = page()
        assertEquals(TableGeometry.signature(a), TableGeometry.signature(b))
        val c = page()
        for (y in 200 until 800) for (x in 50 until 550) c[x, y] = 40
        val d = TableGeometry.signatureDistance(TableGeometry.signature(a), TableGeometry.signature(c))
        assertTrue("صفحهٔ دیگر باید فاصلهٔ زیادی داشته باشد: $d", d > 0.12)
        assertEquals(0.0, TableGeometry.signatureDistance(TableGeometry.signature(a), TableGeometry.signature(b)), 0.0)
    }

    @Test
    fun theStructureOfAGeometryCarriesItsMerges() {
        val g = geometry(
            cells = listOf(
                GeometryCell(0, 0, 1, 2),
                GeometryCell(1, 0),
                GeometryCell(1, 1),
                GeometryCell(2, 0),
                GeometryCell(2, 1)
            )
        )
        val st = g.structure()
        assertEquals(g.rows, st.rows)
        assertEquals(g.cols, st.cols)
        assertEquals(1, st.mergedCells.size)
        assertEquals(0, st.cellAt(0, 1)?.col)
    }

    @Test
    fun aConfirmedGeometrySurvivesTheTripThroughTheEngineTypes() {
        // Geometry -> Grid -> Geometry is stable; if it were not, the pipeline
        // could not claim to use "the same" lattice the screen confirmed.
        val g = geometry()
        val grid = g.toGrid(List(2) { TableColumn.generic(it) })
        val again = TableGeometry.fromGrid(
            grid, g.pageWidth, g.pageHeight,
            structure = g.structure(), confirmed = true, origin = g.origin
        )
        assertTrue(TableGeometry.sameLattice(g, again, tolerance = 1f))
        assertEquals(g.cells.size, again.cells.size)
        assertTrue(again.confirmed)
    }
}
