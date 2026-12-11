package ir.atieh.formocr.pipeline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.imageio.ImageIO

/**
 * The supplied work form, as a regression fixture.
 *
 * `app/src/test/resources/forms/form_reference.jpg` is the user's own form, the
 * one whose output showed the row shift: the value printed on row 1 came out as
 * row 2, and the one on row 4 as row 5.  The cause was that the grid counts the
 * printed column-header band as its first row, and the «ردیف» column is derived
 * from the row index, so the shift became a fact in the export.
 *
 * These assertions are deliberately about *identity*, not about OCR text: the
 * same band must be the same row everywhere.  They are also tolerant of the
 * exact band count, because a detector that finds 39 bands or 40 bands on this
 * scan is not the bug — numbering the header as data row 1 was.
 */
class ReferenceFormTest {

    private fun loadReference(): Gray? {
        val img = runCatching {
            javaClass.classLoader?.getResourceAsStream("forms/form_reference.jpg")?.use { ImageIO.read(it) }
        }.getOrNull()
            ?: runCatching {
                val f = File("src/test/resources/forms/form_reference.jpg")
                if (f.exists()) ImageIO.read(f) else null
            }.getOrNull()
            ?: return null
        val w = img.width
        val h = img.height
        val argb = IntArray(w * h)
        img.getRGB(0, 0, w, h, argb, 0, w)
        return ImageOps.fromArgb(argb, w, h)
    }

    @Test
    fun theReferenceFormYieldsElevenColumnsAndTheHeaderBandIsNotRowOne() {
        val page = loadReference()
        assertNotNull("تصویر مرجع در resources نیست", page)
        val grid = FormGridDetector().detect(page!!)
        assertNotNull("جدول فرم مرجع پیدا نشد", grid)
        grid!!
        assertEquals("این فرم ۱۱ ستون چاپی دارد", 11, grid.columns.size)
        assertTrue(
            "تعداد باندهای جدول باید نزدیک ۳۹ باشد، بود: ${grid.rows}",
            grid.rows in 34..46
        )

        // Without a header convention the first band is data row 1 -- that is the
        // behaviour that shifted every row.
        val withoutHeader = CellExtractor.extract(grid, page)
        assertEquals(1, withoutHeader.first().row)
        assertEquals(grid.rowTops[0].toFloat(), withoutHeader.first().rect.top, 1.0f)

        // With the header band excluded, data row 1 starts at the *second* line:
        // the first printed data row, not the column titles.
        val cells = CellExtractor.extract(grid, page, headerRows = 1)
        assertTrue("خانه‌ای استخراج نشد", cells.isNotEmpty())
        assertEquals("شمارهٔ ردیف داده از ۱ شروع می‌شود", 1, cells.minOf { it.row })
        val firstData = cells.first { it.row == 1 }
        assertEquals(
            "ردیف ۱ داده باید از خط دوم جدول شروع شود",
            grid.rowTops[1].toFloat(),
            firstData.rect.top,
            1.0f
        )
        // And nothing may claim the header band as a data row.
        assertTrue(cells.all { it.rect.top >= grid.rowTops[1] - 1f })
        // Row numbers are contiguous from 1: no gaps, no repeats.
        val rows = cells.map { it.row }.distinct().sorted()
        assertEquals(rows.first(), 1)
        for (i in 1 until rows.size) assertEquals(rows[i - 1] + 1, rows[i])
    }

    @Test
    fun theReferenceRowNumberColumnIsDerivedFromTheSameRowIndex() {
        val page = loadReference() ?: return
        val grid = FormGridDetector().detect(page) ?: return
        val cells = CellExtractor.extract(grid, page, headerRows = 1)
        val rownum = cells.filter { it.column.key == "rownum" }
        if (rownum.isEmpty()) return // a grid without the printed row-number column
        // The first data row's «ردیف» is 1 and its band is the second one.  This
        // is the identity the export uses; if it held for the header instead, the
        // whole column would be one too high.
        val first = rownum.minByOrNull { it.row }!!
        assertEquals(1, first.row)
        assertEquals(grid.rowTops[1].toFloat(), first.rect.top, 1.0f)
    }
}
