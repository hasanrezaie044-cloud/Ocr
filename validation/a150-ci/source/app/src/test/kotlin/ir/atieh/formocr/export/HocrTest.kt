package ir.atieh.formocr.export

import ir.atieh.formocr.data.Cell

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * hOCR is consumed by machines, so the tests are about structure: ids that can
 * be navigated, boxes that are the union of what they contain, and escaping that
 * cannot produce a file no parser will open.
 */
class HocrTest {

    private fun page(): Hocr.Page {
        val w1 = Hocr.Word("تاریخ", Hocr.Box(40, 100, 90, 120), confidence = 92)
        val w2 = Hocr.Word("۱۴۰۳/۰۵/۱۲", Hocr.Box(95, 99, 200, 121), confidence = 71)
        val w3 = Hocr.Word("A&B", Hocr.Box(40, 140, 80, 160))
        return Hocr.Page(
            imageName = "page-0001.png",
            width = 1240,
            height = 1754,
            areas = listOf(
                Hocr.Area(
                    listOf(
                        Hocr.Line(listOf(w1, w2)),
                        Hocr.Line(listOf(w3))
                    )
                )
            )
        )
    }

    @Test
    fun `the document is a parseable xhtml page with one page div`() {
        val html = Hocr.build(listOf(page(), page()))
        assertTrue(html.startsWith("<?xml version=\"1.0\" encoding=\"UTF-8\"?>"))
        assertTrue(html.contains("xmlns=\"http://www.w3.org/1999/xhtml\""))
        assertTrue(html.contains("content=\"ocr_page ocr_carea ocr_line ocrx_word\""))
        assertEquals(2, Regex("class=\"ocr_page\"").findAll(html).count())
        assertEquals(2, Regex("class=\"ocr_carea\"").findAll(html).count())
        assertTrue(html.trimEnd().endsWith("</html>"))
    }

    @Test
    fun `ids are positional so a consumer can navigate them`() {
        val html = Hocr.build(listOf(page()))
        assertTrue(html.contains("id=\"page_1\""))
        assertTrue(html.contains("id=\"block_1_1\""))
        assertTrue(html.contains("id=\"line_1_1_1\""))
        assertTrue(html.contains("id=\"word_1_1_1_2\""))
    }

    @Test
    fun `a line box is the union of its word boxes`() {
        val html = Hocr.build(listOf(page()))
        // w1 (40,100)-(90,120) and w2 (95,99)-(200,121) -> (40,99)-(200,121)
        assertTrue(html.contains("id=\"line_1_1_1\" title=\"bbox 40 99 200 121\""))
        // The word keeps its own box.
        assertTrue(html.contains("title=\"bbox 40 100 90 120; x_wconf 92\""))
    }

    @Test
    fun `a word without a confidence has no x_wconf rather than a fabricated zero`() {
        val html = Hocr.build(listOf(page()))
        assertTrue(html.contains("title=\"bbox 40 140 80 160\">A&amp;B</span>"))
        assertFalse(html.contains("x_wconf 0\""))
    }

    @Test
    fun `markup in a recognised cell cannot break the file`() {
        val html = Hocr.build(listOf(page()))
        assertFalse("raw ampersand leaked", html.contains("A&B"))
        assertTrue(html.contains("A&amp;B"))
        val nasty = Hocr.Word("<script>\"x\"</script>", Hocr.Box(0, 0, 10, 10))
        val escaped = Hocr.build(listOf(Hocr.Page("p.png", 100, 100, listOf(Hocr.Area(listOf(Hocr.Line(listOf(nasty))))))))
        assertFalse(escaped.contains("<script>"))
        assertTrue(escaped.contains("&lt;script&gt;"))
    }

    @Test
    fun `an empty page still produces a valid page div`() {
        val html = Hocr.build(listOf(Hocr.Page("empty.png", 100, 200, emptyList())))
        assertTrue(html.contains("id=\"page_1\""))
        assertTrue(html.contains("bbox 0 0 100 200"))
        assertEquals(0, Regex("class=\"ocrx_word\"").findAll(html).count())
    }

    @Test
    fun `persian text survives byte for byte`() {
        val html = Hocr.build(listOf(page()))
        assertTrue(html.contains("تاریخ"))
        assertTrue(html.contains("۱۴۰۳/۰۵/۱۲"))
        assertEquals("A&B", Hocr.esc("A&B").replace("&amp;", "&"))
    }

    @Test
    fun `a zero size box is widened to one pixel instead of vanishing`() {
        val w = Hocr.Word("x", Hocr.Box(10, 10, 10, 10))
        assertEquals(1, w.box.width)
        assertEquals(1, w.box.height)
        assertEquals(Hocr.Box(10, 10, 20, 30), Hocr.Box.union(Hocr.Box(10, 10, 15, 30), Hocr.Box(12, 20, 20, 25)))
    }

    private fun cell(
        row: Int,
        key: String,
        text: String,
        left: Int?,
        top: Int? = 10,
        right: Int? = null,
        bottom: Int? = 30,
        confidence: Float = 0.8f,
        corrected: String? = null
    ) = Cell(
        recordId = 1,
        rowIndex = row,
        columnKey = key,
        rawText = text,
        normalizedText = text,
        confidence = confidence,
        uncertain = false,
        correctedText = corrected,
        cellLeft = left,
        cellTop = top,
        cellRight = right ?: if (left != null) left + 40 else null,
        cellBottom = bottom
    )

    @Test
    fun `cells become one line per row, right to left, with their own boxes`() {
        val cells = listOf(
            cell(0, "date", "۱۴۰۳/۰۵/۱۲", 900, right = 1000),
            cell(0, "name", "علی رضایی", 700, right = 860),
            cell(1, "amount", "۱٬۲۰۰٬۰۰۰", 900, top = 40, bottom = 60, right = 1000)
        )
        val page = Hocr.fromCells(cells, 1240, 1754, "page-1.png")
        assertEquals(2, page.areas.size)
        val first = page.areas[0].lines[0]
        // The rightmost cell of the row comes first: Persian reading order.
        assertEquals("۱۴۰۳/۰۵/۱۲", first.words[0].text)
        assertEquals("علی رضایی", first.words[1].text)
        assertEquals(Hocr.Box(900, 10, 1000, 30), first.words[0].box)
        assertEquals(80, first.words[0].confidence)
        // The line's box is the union of the cells in it.
        assertEquals(Hocr.Box(700, 10, 1000, 30), first.box)
    }

    @Test
    fun `a correction is what the file reports, not the raw reading`() {
        val cells = listOf(cell(0, "amount", "۱٬۲۰۰٬٠٠٠", 900, corrected = "۱٬۲۰۰٬۰۰۰"))
        val page = Hocr.fromCells(cells, 1240, 1754, "p.png")
        assertEquals("۱٬۲۰۰٬۰۰۰", page.areas[0].lines[0].words[0].text)
    }

    @Test
    fun `cells with no box or no text are left out rather than placed wrongly`() {
        val cells = listOf(
            cell(0, "name", "سارا", 700),
            cell(0, "empty", "   ", 800),
            cell(1, "old", "بدون کادر", null)
        )
        val page = Hocr.fromCells(cells, 1240, 1754, "p.png")
        assertEquals(1, page.areas.size)
        assertEquals(listOf("سارا"), page.areas[0].lines[0].words.map { it.text })
    }

    @Test
    fun `an unscored cell reports no confidence instead of zero`() {
        val page = Hocr.fromCells(
            listOf(cell(0, "name", "حسن", 700, confidence = 0f)),
            1240, 1754, "p.png"
        )
        assertNull(page.areas[0].lines[0].words[0].confidence)
        val html = Hocr.build(listOf(page))
        assertFalse(html.contains("x_wconf"))
    }

    @Test
    fun `rows are written top to bottom whatever order they arrive in`() {
        val cells = listOf(
            cell(2, "c", "سوم", 700, top = 80, bottom = 100),
            cell(0, "a", "اول", 700, top = 0, bottom = 20),
            cell(1, "b", "دوم", 700, top = 40, bottom = 60)
        )
        val page = Hocr.fromCells(cells, 1240, 1754, "p.png")
        val texts = page.areas.map { it.lines[0].words[0].text }
        assertEquals(listOf("اول", "دوم", "سوم"), texts)
    }

    @Test
    fun `the page records the image it measured`() {
        val page = Hocr.fromCells(emptyList(), 1000, 1500, "scan-7.png")
        assertEquals("scan-7.png", page.imageName)
        assertEquals(1000, page.width)
        assertEquals(1500, page.height)
        assertTrue(Hocr.build(listOf(page)).contains("bbox 0 0 1000 1500"))
    }

    @Test
    fun `a box taller than a quarter of the page is a merged region, not a word`() {
        // The numbers are from a real scan (form 21): the grid joined slots across
        // a missed rule and returned cells 1292 px tall on a 2013 px page.  Each
        // one stretched its line's bbox across the whole table.
        val cells = listOf(
            cell(0, "broken", "۱ اجب اک بح", 900, top = 437, bottom = 1729, right = 2179),
            cell(0, "date", "۱۴۰۵/۰۸/۰۲", 1740, top = 437, bottom = 472, right = 2038)
        )
        val page = Hocr.fromCells(cells, 2333, 2013, "scan.jpg")
        val words = page.areas.flatMap { it.lines }.flatMap { it.words }
        assertEquals(listOf("۱۴۰۵/۰۸/۰۲"), words.map { it.text })
        assertEquals(Hocr.Box(1740, 437, 2038, 472), words[0].box)
        // And the line's box is now the date's, not the page's.
        assertEquals(Hocr.Box(1740, 437, 2038, 472), page.areas[0].lines[0].box)
    }

    @Test
    fun `a box hanging off the page is clamped, not written outside it`() {
        val cells = listOf(cell(0, "edge", "۱۲۳", 2300, top = 1990, bottom = 2200, right = 2400))
        val page = Hocr.fromCells(cells, 2333, 2013, "scan.jpg")
        val w = page.areas[0].lines[0].words[0]
        assertEquals(Hocr.Box(2300, 1990, 2333, 2013), w.box)
    }

    @Test
    fun `a cell that collapses at the page edge is dropped`() {
        val page = Hocr.fromCells(listOf(cell(0, "off", "۹", 2333, right = 2333)), 2333, 2013, "s.jpg")
        assertTrue(page.areas.isEmpty())
    }
}
