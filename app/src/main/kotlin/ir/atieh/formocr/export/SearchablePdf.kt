package ir.atieh.formocr.export

import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.nio.charset.StandardCharsets
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

/**
 * A one-page PDF whose content is the scanned page **and** a selectable text
 * layer over it, written byte by byte.
 *
 * The table PDF the app already exports (`Exporter.writePdf`) is a
 * *reconstruction*: it draws the recognised values into a fresh table layout.
 * That is the right artifact to read, and the wrong one to search: the scanned
 * page is only a thumbnail in it, and a value found by search does not lead back
 * to where it was on the form.  This class produces the other artifact — the
 * page as an image, with each cell's text placed exactly where the cell is, in
 * PDF render mode 3 (invisible).
 *
 * Why it is written by hand instead of with `android.graphics.pdf.PdfDocument`:
 * that API has no way to set the text render mode, so it cannot produce an
 * invisible layer at all.
 *
 * Why the font is not embedded: the layer is invisible by construction, the
 * characters are carried by the `ToUnicode` CMap, and extraction uses that CMap
 * rather than the glyphs.  A base-14 Helvetica with a 256-entry width table is
 * therefore enough, needs no TrueType construction (where a single wrong table
 * checksum produces a file some readers refuse), and adds no bytes to the APK.
 * The Chinese/English/Arabic shaping problem does not arise here because nothing
 * is ever shaped: the string is stored as one code per character in **logical**
 * order, and each code maps back to that character.  What a reader selects is a
 * cell; what it extracts is the cell's text in reading order.
 *
 * Order of the characters, which is the one real decision in this file.  A cell
 * is stored in **logical** order: the order the OCR produced, the order the
 * database keeps, and the order a Persian speaker types into a search box.
 * For right-to-left text a PDF may instead store the *visual* order (what the
 * printer would paint, left to right), and the two conventions are mutually
 * exclusive.  Measured in this repository against pypdf 7.3.1 (which assumes
 * visual order and therefore reorders on the way out): with logical storage a
 * pure number («۱۴۰۳/۰۵/۱۲»), a Latin code and every ASCII number come back
 * exactly, while a bare Persian word comes back reversed; with visual storage
 * the Persian words come back exactly and the numbers come back reversed.  A
 * search box is the target: a query typed in logical order matches stored
 * logical text in any reader that compares the stored string, and what most of
 * this form's columns hold — amounts, dates, row numbers, driver codes — is
 * identical under both conventions anyway.  Note what was *not* measured: no
 * device viewer was driven here, so "searchable in <a specific app>" is not
 * claimed.  If a reader turns out to match on visual order instead, the fix is
 * one line per cell in `contentStream`.
 *
 * Limits, stated rather than hidden: codes are one byte each (codespace
 * `0x00-0xFF`), so a page with more than 250 distinct characters gets no text
 * layer — [write] returns false and the caller keeps the table PDF.  A form with
 * Persian letters, Persian digits and a few separators uses well under a hundred.
 */
object SearchablePdf {

    /** A4 portrait, in points. */
    const val PAGE_WIDTH = 595
    const val PAGE_HEIGHT = 842

    private const val MARGIN = 18.0

    /** One cell's text, with the cell's box on the page image, in image pixels. */
    data class Run(
        val text: String,
        val left: Int,
        val top: Int,
        val right: Int,
        val bottom: Int,
        val rtl: Boolean = true
    )

    /**
     * Writes the PDF to [out].
     *
     * @param jpeg the page image, already JPEG-encoded (embedded untouched, as a
     *   `DCTDecode` stream: no re-encode, no quality loss)
     * @param imageWidth pixels the coordinates in [runs] are expressed in
     * @param imageHeight likewise
     * @return false when the text layer cannot be built (no runs, no image,
     *   more than 250 distinct characters, or a write error) — the caller then
     *   keeps the table PDF instead of shipping an image with no text
     */
    fun write(
        jpeg: ByteArray,
        imageWidth: Int,
        imageHeight: Int,
        runs: List<Run>,
        out: OutputStream
    ): Boolean {
        if (imageWidth <= 0 || imageHeight <= 0 || jpeg.isEmpty()) return false
        // Cell rectangles come from the grid and are trusted, but a record written
        // by an older build (or a page whose geometry was clamped) can put a box
        // a few pixels outside the image; the text matrix would then be off-page
        // and the layer unselectable.  Clamp first, drop what collapses.
        val ordered = runs.mapNotNull { r ->
            val text = r.text.replace("\n", " ").replace("\r", " ").trim()
            if (text.isEmpty()) return@mapNotNull null
            val l = r.left.coerceIn(0, imageWidth)
            val rt = r.right.coerceIn(0, imageWidth)
            val t = r.top.coerceIn(0, imageHeight)
            val b = r.bottom.coerceIn(0, imageHeight)
            if (rt <= l || b <= t) null
            else r.copy(text = text, left = l, top = t, right = rt, bottom = b)
        }
            // Reading order: top to bottom, and right to left inside a row, the
            // order a Persian reader (and a search result list) expects.
            .sortedWith(compareBy({ it.top }, { -it.right }))
        if (ordered.isEmpty()) return false

        val distinct = LinkedHashSet<Char>()
        for (r in ordered) for (c in r.text) distinct.add(c)
        if (distinct.size > MAX_CODES) return false
        val codeOf = HashMap<Char, Int>(distinct.size * 2)
        var next = 1
        for (c in distinct) codeOf[c] = next++

        return try {
            val bytes = build(jpeg, imageWidth, imageHeight, ordered, codeOf)
            out.write(bytes)
            out.flush()
            true
        } catch (t: Throwable) {
            false
        }
    }

    /** Codes 1..250; 0 stays `.notdef`. */
    private const val MAX_CODES = 250

    // --------------------------------------------------------------- building

    private fun build(
        jpeg: ByteArray,
        imageWidth: Int,
        imageHeight: Int,
        runs: List<Run>,
        codeOf: Map<Char, Int>
    ): ByteArray {
        val content = contentStream(imageWidth, imageHeight, runs, codeOf)
        val toUnicode = toUnicodeCMap(codeOf)

        val objects = ArrayList<ByteArray>(7)
        objects.add(ascii("<< /Type /Catalog /Pages 2 0 R >>"))
        objects.add(ascii("<< /Type /Pages /Kids [3 0 R] /Count 1 >>"))
        objects.add(
            ascii(
                "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 $PAGE_WIDTH $PAGE_HEIGHT] " +
                    "/Resources << /XObject << /Im0 4 0 R >> /Font << /F1 5 0 R >> >> " +
                    "/Contents 6 0 R >>"
            )
        )
        objects.add(
            stream(
                ascii(
                    "<< /Type /XObject /Subtype /Image /Width $imageWidth /Height $imageHeight " +
                        "/ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter /DCTDecode " +
                        "/Length ${jpeg.size} >>"
                ),
                jpeg
            )
        )
        objects.add(
            ascii(
                "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding " +
                    "/FirstChar 0 /LastChar 255 /Widths [${Array(256) { "600" }.joinToString(" ")}] " +
                    "/ToUnicode 7 0 R >>"
            )
        )
        objects.add(stream(ascii("<< /Length ${content.size} >>"), content))
        objects.add(stream(ascii("<< /Length ${toUnicode.size} >>"), toUnicode))

        val out = ByteArrayOutputStream(content.size + jpeg.size + 4096)
        out.write(ascii("%PDF-1.4\n"))
        // A comment with a high byte marks the file as binary, as every writer does.
        out.write(byteArrayOf('%'.code.toByte(), 0xE2.toByte(), 0xE3.toByte(), 0xCF.toByte(), 0xD3.toByte(), '\n'.code.toByte()))
        val offsets = IntArray(objects.size + 1)
        for (i in objects.indices) {
            offsets[i + 1] = out.size()
            out.write(ascii("${i + 1} 0 obj\n"))
            out.write(objects[i])
            out.write(ascii("\nendobj\n"))
        }
        val xref = out.size()
        out.write(ascii("xref\n0 ${objects.size + 1}\n"))
        out.write(ascii("0000000000 65535 f \n"))
        for (i in 1..objects.size) {
            out.write(ascii(String.format(Locale.ROOT, "%010d 00000 n \n", offsets[i])))
        }
        out.write(
            ascii(
                "trailer\n<< /Size ${objects.size + 1} /Root 1 0 R " +
                    "/Info << /Producer (Atieh Form OCR) >> >>\n" +
                    "startxref\n$xref\n%%EOF\n"
            )
        )
        return out.toByteArray()
    }

    private fun stream(dict: ByteArray, data: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(data.size + dict.size + 24)
        out.write(dict)
        out.write(ascii("\nstream\n"))
        out.write(data)
        out.write(ascii("\nendstream"))
        return out.toByteArray()
    }

    private fun ascii(s: String): ByteArray = s.toByteArray(StandardCharsets.US_ASCII)

    /**
     * The page's content stream: one image draw, then one invisible text run per
     * cell with its own text matrix, so a selection lands on the cell.
     */
    private fun contentStream(
        imageWidth: Int,
        imageHeight: Int,
        runs: List<Run>,
        codeOf: Map<Char, Int>
    ): ByteArray {
        val scale = min(
            (PAGE_WIDTH - 2.0 * MARGIN) / imageWidth,
            (PAGE_HEIGHT - 2.0 * MARGIN) / imageHeight
        )
        val drawW = imageWidth * scale
        val drawH = imageHeight * scale
        val x0 = (PAGE_WIDTH - drawW) / 2.0
        val y0 = PAGE_HEIGHT - MARGIN - drawH

        val sb = StringBuilder(4096)
        sb.append("q\n")
        sb.append(num(drawW)).append(" 0 0 ").append(num(drawH)).append(' ')
            .append(num(x0)).append(' ').append(num(y0)).append(" cm\n")
        sb.append("/Im0 Do\n")
        sb.append("Q\n")
        sb.append("BT\n3 Tr\n")
        for (r in runs) {
            val cellH = (r.bottom - r.top) * scale
            val size = min(12.0, max(4.0, cellH * 0.75))
            // Advance is 600/1000 em for every code, so a run of n characters is
            // 0.6*n*size wide; an RTL run is placed so it *ends* at the cell's
            // right edge and does not spill into the neighbouring column.
            val width = 0.6 * size * r.text.length
            val left = x0 + r.left * scale
            val right = x0 + r.right * scale
            val x = if (r.rtl) max(left, right - width) else left
            val baseline = y0 + (imageHeight - r.bottom) * scale + min(size * 0.2, cellH * 0.2)
            sb.append("1 0 0 1 ").append(num(x)).append(' ').append(num(baseline)).append(" Tm\n")
            sb.append("/F1 ").append(num(size)).append(" Tf\n")
            sb.append('<')
            for (c in r.text) {
                val code = codeOf[c] ?: 0
                sb.append(HEX[code shr 4]).append(HEX[code and 0x0F])
            }
            sb.append("> Tj\n")
        }
        sb.append("ET\n")
        return ascii(sb.toString())
    }

    /** Two decimals, without a locale-dependent decimal separator. */
    private fun num(v: Double): String {
        val r = Math.round(v * 100.0) / 100.0
        val whole = r.toLong()
        val frac = Math.round((r - whole) * 100.0).toInt()
        return if (frac == 0) "$whole" else "$whole.${if (frac < 10) "0$frac" else "$frac"}"
    }

    private val HEX = "0123456789ABCDEF".toCharArray()

    /**
     * `ToUnicode`: every code we emit maps back to the character it stands for,
     * which is what makes the invisible layer searchable and copyable.
     */
    private fun toUnicodeCMap(codeOf: Map<Char, Int>): ByteArray {
        val sb = StringBuilder(2048)
        sb.append("/CIDInit /ProcSet findresource begin\n12 dict begin\nbegincmap\n")
        sb.append("/CIDSystemInfo << /Registry (Adobe) /Ordering (UCS) /Supplement 0 >> def\n")
        sb.append("/CMapName /Adobe-Identity-UCS def\n/CMapType 2 def\n")
        sb.append("1 begincodespacerange\n<00> <FF>\nendcodespacerange\n")
        val entries = codeOf.entries.sortedBy { it.value }
        var i = 0
        while (i < entries.size) {
            val chunk = entries.subList(i, min(i + 100, entries.size))
            sb.append("${chunk.size} beginbfchar\n")
            for (e in chunk) {
                val code = e.value
                val unit = e.key.code
                sb.append('<').append(HEX[code shr 4]).append(HEX[code and 0x0F]).append("> <")
                sb.append(String.format(Locale.ROOT, "%04X", unit))
                sb.append(">\n")
            }
            sb.append("endbfchar\n")
            i += chunk.size
        }
        sb.append("endcmap\nCMapName currentdict /CMap defineresource pop\nend\nend\n")
        return ascii(sb.toString())
    }
}
