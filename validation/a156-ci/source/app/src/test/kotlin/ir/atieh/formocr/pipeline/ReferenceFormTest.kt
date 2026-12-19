package ir.atieh.formocr.pipeline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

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

    /**
     * Reads the fixture, a binary PGM.
     *
     * Not a JPEG: `javax.imageio` is part of java.desktop and Android's unit-test
     * classpath does not have it (nor does `BitmapFactory` work off-device), so
     * the fixture is plain greyscale bytes that any JVM can read with
     * `DataInputStream`.  The image itself is the user's own scan, downscaled to
     * 1200 px wide -- the detector works at 420 px internally, so nothing that
     * matters is lost.
     */
    private fun loadReference(): Gray? {
        val stream = javaClass.classLoader?.getResourceAsStream("forms/form_reference.pgm")
            ?: run {
                val f = File("src/test/resources/forms/form_reference.pgm")
                if (f.exists()) java.io.FileInputStream(f) else null
            }
            ?: return null
        return stream.use { input ->
            val data = java.io.DataInputStream(java.io.BufferedInputStream(input))
            val magic = StringBuilder()
            while (magic.length < 2) {
                val c = data.read()
                if (c < 0) return@use null
                if (c.toChar().isWhitespace()) continue
                magic.append(c.toChar())
            }
            if (magic.toString() != "P5") return@use null
            var w = -1
            var h = -1
            var maxv = -1
            var token = StringBuilder()
            while (maxv < 0) {
                val c = data.read()
                if (c < 0) return@use null
                val ch = c.toChar()
                if (ch.isWhitespace()) {
                    if (token.isEmpty()) continue
                    val v = token.toString().toInt()
                    token = StringBuilder()
                    when {
                        w < 0 -> w = v
                        h < 0 -> h = v
                        else -> maxv = v
                    }
                } else {
                    token.append(ch)
                }
            }
            if (w <= 0 || h <= 0) return@use null
            val gray = Gray.of(w, h, 255)
            val row = ByteArray(w)
            for (y in 0 until h) {
                data.readFully(row)
                for (x in 0 until w) gray.data[y * w + x] = row[x]
            }
            gray
        }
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
