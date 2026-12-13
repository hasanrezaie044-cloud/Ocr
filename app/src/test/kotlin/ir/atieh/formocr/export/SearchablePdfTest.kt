package ir.atieh.formocr.export

import ir.atieh.formocr.pipeline.ScanPdf
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The searchable PDF is checked by reading back the bytes it wrote.
 *
 * There is no device in this test and no PDF library in the app, so the only
 * honest way to claim "the file is searchable" is to parse the file the same way
 * a reader would: walk the xref table, pull the content stream out of its
 * object, decode each `<hex> Tj` through the `ToUnicode` CMap and compare the
 * result to the cells that went in.  A test that only asserted "no exception"
 * would pass on a file with no text at all.
 *
 * The cells here are compared in the order the writer stores them, which is
 * **visual** order — see [SearchablePdf.visualOrder] and the golden table below,
 * which is the same table `docs/INTEGRATION_ROADMAP.md` records, measured
 * against pypdf 7.3.1 (8 of 9 cells recovered exactly).
 */
class SearchablePdfTest {

    private val jpeg = byteArrayOf(
        0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(),
        1, 2, 3, 4, 5, 6, 7, 8,
        0xFF.toByte(), 0xD9.toByte()
    )

    private fun write(runs: List<SearchablePdf.Run>, w: Int = 1000, h: Int = 1414): ByteArray? {
        val out = ByteArrayOutputStream()
        val ok = SearchablePdf.write(jpeg, w, h, runs, out)
        return if (ok) out.toByteArray() else null
    }

    // ------------------------------------------------------------- structure

    @Test
    fun `the file is a PDF whose xref points at its own objects`() {
        val pdf = write(listOf(SearchablePdf.Run("تهران", 100, 100, 300, 150)))!!
        val text = String(pdf, StandardCharsets.ISO_8859_1)
        assertTrue("header", text.startsWith("%PDF-1.4"))
        assertTrue("trailer", text.trimEnd().endsWith("%%EOF"))

        val xrefAt = text.lastIndexOf("startxref")
        val offset = text.substring(xrefAt + 9).trim().lineSequence().first().trim().toInt()
        assertTrue("startxref points at the xref table", text.startsWith("xref", offset))

        val header = text.indexOf("xref\n0 ")
        val count = text.substring(header + 7, text.indexOf('\n', header + 7)).trim().toInt()
        assertTrue("an xref entry per object: $count", count >= 8)
        // Entry 0 is the free entry; every later entry must point at "i 0 obj".
        var p = text.indexOf('\n', header + 7) + 1 + 20
        for (i in 1 until count) {
            val entry = text.substring(p, p + 20)
            val objOffset = entry.substring(0, 10).trim().toInt()
            assertTrue(
                "xref entry $i points at $objOffset",
                text.startsWith("$i 0 obj", objOffset)
            )
            p += 20
        }
    }

    @Test
    fun `the page image is embedded once, untouched, as a DCT stream`() {
        val pdf = write(listOf(SearchablePdf.Run("43", 10, 10, 60, 40)))!!
        val text = String(pdf, StandardCharsets.ISO_8859_1)
        assertTrue("DCTDecode", text.contains("/Filter /DCTDecode"))
        assertTrue("length is the JPEG's", text.contains("/Length ${jpeg.size} >>"))
        // The bytes themselves, not a re-encode: find the exact sequence.
        var found = -1
        for (i in 0..pdf.size - jpeg.size) {
            var same = true
            for (j in jpeg.indices) {
                if (pdf[i + j] != jpeg[j]) { same = false; break }
            }
            if (same) { found = i; break }
        }
        assertTrue("the JPEG is embedded verbatim", found >= 0)
    }

    @Test
    fun `the text is invisible`() {
        val pdf = write(listOf(SearchablePdf.Run("1", 0, 0, 40, 40)))!!
        val content = contentStream(pdf)
        assertTrue("render mode 3 in the text object", content.contains("3 Tr"))
        // Mode 3 must be set before the first text-showing operator.
        assertTrue(content.indexOf("3 Tr") < content.indexOf(" Tj"))
    }

    // ------------------------------------------------------------- the text

    @Test
    fun `every cell comes back out of the file, in reading order`() {
        val runs = listOf(
            SearchablePdf.Run("۱۲۳۴۵", 400, 100, 700, 150),
            SearchablePdf.Run("تهران", 100, 100, 380, 150),
            SearchablePdf.Run("۹۸۷", 400, 160, 700, 210),
            SearchablePdf.Run("", 100, 160, 380, 210)
        )
        val pdf = write(runs)!!
        // Top to bottom, right to left, blanks dropped -- the order a Persian
        // search result list should present.  Persian letters come back in
        // painted order (`تهران` is stored reversed); numbers do not.
        assertEquals(listOf("۱۲۳۴۵", "نارهت", "۹۸۷"), extract(pdf))
    }

    @Test
    fun `a cell is stored the way it is painted`() {
        // The expectations are spelled out rather than computed, so this is a
        // statement about the file's bytes and not a rerun of the code that
        // makes them.  Every pair was cross-checked against pypdf 7.3.1, which
        // assumes visual order and reorders on read: it returns these cells
        // back in logical order, except «مبلغ ۹۸۷ تومان», where it reverses the
        // digits (it does that for any right-to-left run).
        val golden = listOf(
            "تهران" to "نارهت",
            "۴۳" to "۴۳",
            "۱۴۰۳/۰۵/۱۲" to "۱۴۰۳/۰۵/۱۲",
            "1403/05/12" to "1403/05/12",
            "مبلغ ۹۸۷ تومان" to "ناموت ۹۸۷ غلبم",
            "علی رضایی" to "ییاضر یلع",
            "۱۲۳-۴۵۶" to "۱۲۳-۴۵۶",
            "ABC123" to "ABC123",
            "41" to "41",
            "تهران ۱۴۰۳" to "۱۴۰۳ نارهت",
            "43 John 12" to "43 John 12"
        )
        for ((cell, painted) in golden) {
            assertEquals("painted form of «$cell»", painted, SearchablePdf.visualOrder(cell))
            // The transform is its own inverse: applying it to the stored form
            // gives the cell back, which is what a reordering reader does.
            assertEquals("round trip of «$cell»", cell, SearchablePdf.visualOrder(painted))
            // ...and the bytes in the file are that painted form, character for
            // character, with nothing dropped or re-encoded on the way.
            val pdf = write(listOf(SearchablePdf.Run(cell, 10, 10, 500, 60)))!!
            assertEquals(listOf(painted), extract(pdf))
        }
    }

    @Test
    fun `a cell with no geometry or no text produces no run`() {
        val pdf = write(
            listOf(
                SearchablePdf.Run("  ", 10, 10, 100, 50),
                SearchablePdf.Run("12", 100, 10, 100, 50) // zero width
            )
        )
        assertTrue("nothing to write means no file", pdf == null)
    }

    @Test
    fun `too many distinct characters is refused rather than written wrong`() {
        // 251 distinct code points: one more than the byte codespace can carry.
        val many = (0 until 251).map { (0x0410 + it).toChar() }.joinToString("")
        val out = ByteArrayOutputStream()
        assertFalse(SearchablePdf.write(jpeg, 100, 100, listOf(SearchablePdf.Run(many, 0, 0, 900, 90)), out))
        assertEquals("nothing is written when the layer cannot be built", 0, out.size())
    }

    // Geometry outside the page must not produce a matrix off the page: the cell
    // is clamped to the image and kept, or dropped when nothing is left.
    @Test
    fun `a cell hanging off the page is clamped, not dropped`() {
        val pdf = write(listOf(SearchablePdf.Run("۱۲", -40, 1390, 200, 1600)), w = 1000, h = 1414)!!
        assertEquals("still the one run, clamped into the page", listOf("۱۲"), extract(pdf))
        // The text matrix must land on the page: a negative or out-of-page
        // baseline is exactly the "cell exists but cannot be selected" bug.
        val tm = Regex("1 0 0 1 (-?[0-9.]+) (-?[0-9.]+) Tm").findAll(contentStream(pdf)).toList()
        assertEquals("one text matrix for one run", 1, tm.size)
        val x = tm[0].groupValues[1].toDouble()
        val y = tm[0].groupValues[2].toDouble()
        assertTrue("x=$x inside the page", x >= 0.0 && x <= SearchablePdf.PAGE_WIDTH)
        assertTrue("y=$y inside the page", y >= 0.0 && y <= SearchablePdf.PAGE_HEIGHT)
    }

    @Test
    fun `a cell entirely outside the page is dropped`() {
        assertTrue(write(listOf(SearchablePdf.Run("۱", 1200, 10, 1400, 60)), w = 1000, h = 1414) == null)
    }

    // ------------------------------------------------------------- the parse

    /** The decoded text of every `Tj` in the content stream. */
    private fun extract(pdf: ByteArray): List<String> {
        val map = toUnicode(pdf)
        val content = contentStream(pdf)
        val out = ArrayList<String>()
        var i = 0
        while (true) {
            val at = content.indexOf(" Tj", i)
            if (at < 0) break
            val open = content.lastIndexOf('<', at)
            val close = content.lastIndexOf('>', at)
            require(open >= 0 && open < close) { "no hex string before Tj at $at" }
            val hex = content.substring(open + 1, close)
            val sb = StringBuilder()
            var k = 0
            while (k + 1 < hex.length) {
                val code = hex.substring(k, k + 2).toInt(16)
                sb.append(map[code] ?: '\uFFFD')
                k += 2
            }
            out.add(sb.toString())
            i = at + 3
        }
        return out
    }

    /** code -> character, read out of the `beginbfchar` blocks. */
    private fun toUnicode(pdf: ByteArray): Map<Int, Char> {
        val text = String(pdf, StandardCharsets.ISO_8859_1)
        val start = text.indexOf("beginbfchar")
        require(start >= 0) { "no bfchar block" }
        val end = text.indexOf("endcmap", start)
        val body = text.substring(start, end)
        val map = HashMap<Int, Char>()
        val re = Regex("<([0-9A-F]{2})> <([0-9A-F]{4})>")
        for (m in re.findAll(body)) {
            map[m.groupValues[1].toInt(16)] = m.groupValues[2].toInt(16).toChar()
        }
        require(map.isNotEmpty()) { "empty ToUnicode map" }
        return map
    }

    /** The content stream of object 6, as text. */
    private fun contentStream(pdf: ByteArray): String {
        val text = String(pdf, StandardCharsets.ISO_8859_1)
        val marker = "6 0 obj\n"
        val from = text.indexOf(marker)
        require(from >= 0) { "no content object" }
        val streamAt = text.indexOf("stream\n", from)
        val dict = text.substring(from, streamAt)
        val length = Regex("/Length (\\d+)").find(dict)!!.groupValues[1].toInt()
        val start = streamAt + "stream\n".length
        return String(pdf, start, length, StandardCharsets.ISO_8859_1)
    }

    @Test
    fun `a landscape page gets a landscape page box`() {
        // form 21: 2333x2013 on a portrait A4 page left white bands top and
        // bottom, and shrank the print by a third.
        val pdf = write(listOf(SearchablePdf.Run("۱۴۰۵/۰۸/۰۲", 100, 100, 300, 160)), w = 2333, h = 2013)!!
        val text = String(pdf, StandardCharsets.ISO_8859_1)
        assertTrue("mediabox is A4 landscape", text.contains("/MediaBox [0 0 842 595]"))
        assertFalse(text.contains("/MediaBox [0 0 595 842]"))
        assertEquals(listOf("۱۴۰۵/۰۸/۰۲"), extract(pdf))
        // The text matrix must stay inside the wider page.
        val tm = Regex("1 0 0 1 (-?[0-9.]+) (-?[0-9.]+) Tm").findAll(contentStream(pdf)).toList()
        val x = tm[0].groupValues[1].toDouble()
        val y = tm[0].groupValues[2].toDouble()
        assertTrue("x=$x", x >= 0.0 && x <= 842.0)
        assertTrue("y=$y", y >= 0.0 && y <= 595.0)
    }

    @Test
    fun `a portrait page keeps the portrait page box`() {
        val pdf = write(listOf(SearchablePdf.Run("۱", 100, 100, 300, 160)), w = 1000, h = 1414)!!
        assertTrue(String(pdf, StandardCharsets.ISO_8859_1).contains("/MediaBox [0 0 595 842]"))
    }

    @Test
    fun `page orientation follows the image, not a fixed constant`() {
        assertEquals(595.0 to 842.0, SearchablePdf.pageSize(1240, 1754))
        assertEquals(842.0 to 595.0, SearchablePdf.pageSize(2333, 2013))
        assertEquals(595.0 to 842.0, ScanPdf.pageSize(1400, 2000))
        assertEquals(1754 to 1240, ScanPdf.pageSize(2333, 2013))
    }
}
