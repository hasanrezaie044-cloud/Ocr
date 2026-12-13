package ir.atieh.formocr.export

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
}
