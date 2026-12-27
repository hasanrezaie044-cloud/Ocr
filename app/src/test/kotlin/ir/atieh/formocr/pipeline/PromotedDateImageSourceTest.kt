package ir.atieh.formocr.pipeline

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class PromotedDateImageSourceTest {
    private val generic = TableColumn.generic(0)
    private fun grid(columns: List<TableColumn> = listOf(generic), sloped: Boolean = false) =
        FormGridDetector.Grid(
            columnBounds = IntArray(columns.size + 1) { 20 + it * 100 }, columns = columns,
            rowTops = intArrayOf(20, 80, 140), tableTop = 20, tableBottom = 140,
            tableLeft = 20, tableRight = 20 + columns.size * 100, scale = 1.0, pitch = 60.0,
            ruleHits = 0, firstVisibleColumn = 0, confidence = .5f,
            rowSlopes = if (sloped) floatArrayOf(.07f, -.04f, .025f) else FloatArray(3),
            templateMatched = false)
    private fun pattern(binary: Boolean = false): Gray = Gray.of(360, 180).also { g ->
        for (y in 0 until g.h) for (x in 0 until g.w)
            g[x, y] = if (binary) { if ((x + y * 3) % 17 < 3) 0 else 255 }
                else 40 + (x * 7 + y * 11) % 210
    }
    private fun samePixels(a: Gray, b: Gray) {
        assertEquals(a.w, b.w); assertEquals(a.h, b.h); assertArrayEquals(a.data, b.data)
    }

    @Test fun fourFieldContractIncludesEqualityHashCopyDestructuringAndString() {
        val image = pattern()
        val cell = CellExtractor.Cell(generic, 1, CellRect(1f, 2f, 3f, 4f), image)
        val equal = CellExtractor.Cell(cell.column, cell.row, cell.rect.copy(), image)
        assertEquals(cell, equal); assertEquals(cell.hashCode(), equal.hashCode())
        assertEquals(cell, cell.copy())
        assertEquals(equal, cell.copy(column = generic, row = 1, rect = equal.rect, image = image))
        assertEquals(2, cell.copy(row = 2).row)
        val (column, row, rect, pixels) = cell
        assertEquals(generic, column); assertEquals(1, row); assertEquals(cell.rect, rect); assertSame(image, pixels)
        assertEquals("Cell(column=$column, row=$row, rect=$rect, image=$pixels)", cell.toString())
        assertEquals(1, hashSetOf(cell, equal).size)
        assertEquals(1, listOf(cell, equal).distinct().size)
        assertEquals(0, listOf(cell).indexOf(equal)); assertTrue(listOf(cell).contains(equal))
        assertEquals("found", mapOf(cell to "found")[equal])
        assertEquals(setOf("column", "row", "rect", "image"),
            CellExtractor.Cell::class.java.declaredFields.filterNot { it.isSynthetic }.map { it.name }.toSet())
    }

    @Test fun replayPreservesSlopesAndOriginalPixelsWithoutMutatingSources() {
        val page = pattern(); val text = pattern(true)
        val before = page.data.copyOf(); val textBefore = text.data.copyOf()
        val result = CellExtractor.extractForRecognition(grid(sloped = true), page,
            textPage = text, dropEmptyBands = false)
        for (entry in result.entries) {
            val old = entry.cell.image.data.copyOf()
            samePixels(entry.cell.image, result.promotedDateImage(entry, text, generic))
            val original = result.promotedDateImage(entry, page, generic)
            assertEquals(entry.cell.image.w, original.w); assertEquals(entry.cell.image.h, original.h)
            assertArrayEquals(old, entry.cell.image.data)
        }
        assertArrayEquals(before, page.data); assertArrayEquals(textBefore, text.data)
    }

    @Test fun onlyGenericCandidatesRetainMetadataAndOnlyPromotionUsesIt() {
        val columns = listOf(generic, TableColumn.of(Column.KM), TableColumn.of(Column.ORIGIN))
        val page = pattern(); val result = CellExtractor.extractForRecognition(grid(columns), page,
            dropEmptyBands = false)
        for (entry in result.entries) {
            assertEquals(entry.cell.column.isGeneric, result.hasTransform(entry))
            assertSame(entry.cell.image, result.promotedDateImage(entry, page, null))
            assertSame(entry.cell.image, result.promotedDateImage(entry, page, TableColumn.generic(8)))
        }
    }

    @Test fun typedTextKmHoursAndDateKeepImagesAndHaveNoMetadata() {
        val page = pattern(); val text = pattern(true)
        for (column in listOf(Column.DEST, Column.KM, Column.HOURS, Column.DATE).map { TableColumn.of(it) }) {
            val result = CellExtractor.extractForRecognition(grid(listOf(column)).copy(templateMatched = true),
                page, textPage = text, strictCells = true, dropEmptyBands = false)
            val entry = result.entries.first()
            assertEquals(false, result.hasTransform(entry))
            assertSame(entry.cell.image, result.promotedDateImage(entry, page, column))
            samePixels(ImageOps.crop(if (column.kind == ColumnKind.TEXT) text else page, 20, 22, 120, 78), entry.cell.image)
        }
    }

    @Test fun groupedFilteredSortedEntriesKeepTheirOwnTransform() {
        val page = pattern()
        val result = CellExtractor.extractForRecognition(grid(listOf(generic, TableColumn.generic(1)), true),
            page, dropEmptyBands = false)
        val entries = result.entries.groupBy { it.cell.row }.values.flatten()
            .filter { it.cell.column == generic }.sortedByDescending { it.cell.row }
        assertEquals(2, entries.size)
        for (entry in entries) samePixels(entry.cell.image, result.promotedDateImage(entry, page, generic))
    }

    @Test(expected = IllegalArgumentException::class)
    fun anotherRunCannotSupplyAnEntryEvenWithSameIndexAndGeometry() {
        val page = pattern()
        val a = CellExtractor.extractForRecognition(grid(), page, dropEmptyBands = false)
        val b = CellExtractor.extractForRecognition(grid(), page, dropEmptyBands = false)
        a.promotedDateImage(b.entries.first(), page, generic)
    }

    @Test fun alreadyBinaryPageReplaysIdentically() {
        val page = pattern(true)
        val result = CellExtractor.extractForRecognition(grid(sloped = true), page, textPage = page,
            dropEmptyBands = false)
        for (entry in result.entries) samePixels(entry.cell.image, result.promotedDateImage(entry, page, generic))
    }

    @Test fun mergedCellsReplayOnceOverTheirUnion() {
        val g = grid(listOf(generic, TableColumn.generic(1)), true)
        val structure = TableStructure(g.rowTops, g.columnBounds,
            listOf(TableCell(0, 0, rowSpan = 2, colSpan = 2)),
            floatArrayOf(1f, 1f, 1f), floatArrayOf(1f, 1f, 1f), 0, 0)
        val page = pattern()
        val result = CellExtractor.extractForRecognition(g, page, structure, dropEmptyBands = false)
        val entry = result.entries.single()
        assertEquals(CellRect(20f, 20f, 220f, 140f), entry.cell.rect)
        samePixels(entry.cell.image, result.promotedDateImage(entry, page, generic))
    }

    @Test fun wideningIsFrozenForLeftRightAndBoth() {
        for ((left, right) in listOf(true to false, false to true, true to true)) {
            val page = Gray.of(360, 180, 180); val text = Gray.of(360, 180)
            for (y in 40..60) {
                if (left) for (x in 21..24) text[x, y] = 0
                if (right) for (x in 117..120) text[x, y] = 0
            }
            val result = CellExtractor.extractForRecognition(grid(), page, textPage = text, dropEmptyBands = false)
            val entry = result.entries.first()
            assertTrue(entry.cell.image.w > 96)
            samePixels(entry.cell.image, result.promotedDateImage(entry, text, generic))
            val image = result.promotedDateImage(entry, page, generic)
            assertEquals(entry.cell.image.w, image.w); assertEquals(entry.cell.image.h, image.h)
            assertTrue(image.data.all { (it.toInt() and 255) == 180 })
        }
    }

    @Test fun transformDefensivelyCopiesCoordinatesAndHoldsNoPage() {
        val quad = floatArrayOf(20f, 20f, 120f, 20f, 120f, 80f, 20f, 80f)
        val page = pattern()
        val transform = CellExtractor.ExtractionTransform(360, 180, quad, null, 100, 60)
        val expected = transform.render(page); quad.fill(0f)
        samePixels(expected, transform.render(page))
        assertTrue(CellExtractor.ExtractionTransform::class.java.declaredFields.all {
            it.type.isPrimitive || it.type == FloatArray::class.java || it.type == IntArray::class.java
        })
    }

    @Test fun holderCopiesInputCollectionsAndSharesOnlyNecessaryCellImages() {
        val page = pattern()
        val cell = CellExtractor.Cell(generic, 1, CellRect(20f, 20f, 120f, 80f),
            ImageOps.crop(page, 20, 20, 120, 80))
        val cells = arrayListOf(cell)
        val recipes = hashMapOf(0 to CellExtractor.ExtractionTransform(360, 180, null,
            intArrayOf(20, 20, 120, 80), 0, 0))
        val result = CellExtractor.Extraction(cells, recipes)
        cells.clear(); recipes.clear()
        assertEquals(1, result.cells.size)
        assertSame(cell, result.cells.single())
        samePixels(cell.image, result.promotedDateImage(result.entries.single(), page, generic))
        assertTrue(CellExtractor.Extraction::class.java.declaredFields.all {
            it.type == List::class.java || it.type == Map::class.java
        })
    }

    @Test(expected = UnsupportedOperationException::class)
    fun holderEntryListCannotBeMutated() {
        val result = CellExtractor.extractForRecognition(grid(), pattern(), dropEmptyBands = false)
        (result.entries as MutableList<CellExtractor.Entry>).clear()
    }

    @Test(expected = IllegalArgumentException::class)
    fun differentPageDimensionsAreRejected() {
        val result = CellExtractor.extractForRecognition(grid(), pattern(), dropEmptyBands = false)
        result.promotedDateImage(result.entries.first(), Gray.of(359, 180), generic)
    }
}
