package ir.atieh.formocr.export

import ir.atieh.formocr.data.Cell

/**
 * hOCR 1.2 — the OCR result as XHTML with a box around every line and word.
 *
 * Why this format on top of the plain text and the searchable PDF the app
 * already writes: text loses *where* the words were, and the PDF's invisible
 * layer is only readable by a PDF reader.  hOCR is what the rest of the world
 * uses to line the two back up — Tesseract emits it natively, and every
 * annotation tool, every "show me the words you were unsure about" review
 * screen, and every downstream OCR correction pipeline reads it.
 *
 * The format is a small, strict XHTML dialect: a `div.ocr_page` per page, a
 * `div.ocr_carea` per block, a `p.ocr_line` per line, a `span.ocrx_word` per
 * word, each carrying its geometry in a `title` attribute as `bbox x0 y0 x1 y1`.
 * Ids are positional (`word_1_1_1_2` = page, block, line, word) so a consumer
 * can navigate without a DOM.
 *
 * Written by hand rather than through an HTML library: the document is forty
 * lines of string building, the escaping rules are five characters, and a
 * dependency that pulls a DOM into an offline scanner is a poor trade.
 */
object Hocr {

    /** A rectangle in the page image's pixels, top-left origin. */
    data class Box(val x0: Int, val y0: Int, val x1: Int, val y1: Int) {
        val width: Int get() = (x1 - x0).coerceAtLeast(1)
        val height: Int get() = (y1 - y0).coerceAtLeast(1)

        companion object {
            /** The smallest box that contains both — what a line's bbox is. */
            fun union(a: Box, b: Box): Box = Box(
                minOf(a.x0, b.x0), minOf(a.y0, b.y0),
                maxOf(a.x1, b.x1), maxOf(a.y1, b.y1)
            )
        }
    }

    /**
     * One recognised word.  [confidence] is 0..100 when the engine reports one
     * (Tesseract does per word) and null when it does not — the difference is
     * recorded rather than invented, because `x_wconf 0` and "unknown" are not
     * the same claim.
     */
    data class Word(val text: String, val box: Box, val confidence: Int? = null)

    data class Line(val words: List<Word>) {
        val box: Box? = words.map { it.box }.reduceOrNull { a, b -> Box.union(a, b) }
    }

    data class Area(val lines: List<Line>) {
        val box: Box? = lines.mapNotNull { it.box }.reduceOrNull { a, b -> Box.union(a, b) }
    }

    data class Page(
        val imageName: String,
        val width: Int,
        val height: Int,
        val areas: List<Area>,
        /** Human title; the file name is fine. */
        val title: String = imageName
    )

    /**
     * The recognised cells of one page, as the page's geometry.
     *
     * One `ocr_line` per table row and one `ocrx_word` per cell, because the
     * cell is the unit this app recognises — a word-level claim would be
     * invented.  Cells inside a row are written right to left, the order a
     * Persian table is read in; every word also carries its own box, so a
     * consumer that prefers geometry over sequence is not misled.
     *
     * Cells without a stored rectangle are skipped: hOCR's whole point is the
     * box, and a word with no box is a word in the wrong place.  Cells with no
     * text are skipped too — an empty box says nothing.
     */
    fun fromCells(cells: List<Cell>, width: Int, height: Int, imageName: String): Page {
        val areas = ArrayList<Area>()
        val rows = cells
            .filter {
                it.cellLeft != null && it.cellTop != null && it.cellRight != null &&
                    it.cellBottom != null && it.effectiveText.isNotBlank()
            }
            .groupBy { it.rowIndex }
            .toSortedMap()
        for ((_, row) in rows) {
            val words = row.sortedByDescending { it.cellLeft ?: 0 }.mapNotNull { c ->
                val l = (c.cellLeft ?: return@mapNotNull null).coerceIn(0, width)
                val t = (c.cellTop ?: return@mapNotNull null).coerceIn(0, height)
                val r = (c.cellRight ?: return@mapNotNull null).coerceIn(0, width)
                val b = (c.cellBottom ?: return@mapNotNull null).coerceIn(0, height)
                if (r <= l || b <= t) return@mapNotNull null
                // A rectangle this tall is not a word: it is a merged region the
                // grid joined across dozen of rows, and writing it as an
                // `ocrx_word` claims a word the size of a third of the page.
                // The value is still in the CSV and the table PDF; here it is
                // left out rather than placed wrongly.
                if ((b - t) > height * MAX_BOX_HEIGHT_SHARE) return@mapNotNull null
                Word(
                    text = c.effectiveText.trim(),
                    box = Box(l, t, r, b),
                    // The engine's 0..1 score becomes hOCR's 0..100; a cell with
                    // no score keeps null rather than claiming zero confidence.
                    confidence = if (c.confidence > 0f) (c.confidence * 100f).toInt().coerceIn(1, 100) else null
                )
            }
            if (words.isNotEmpty()) areas.add(Area(listOf(Line(words))))
        }
        return Page(imageName = imageName, width = width, height = height, areas = areas)
    }

    /**
     * Tallest box that can still be a word, as a share of the page height.
     *
     * Measured on a real scan (form 21, 2333×2013): the grid's union-find joins
     * slots across a partially-detected vertical rule and hands back a "cell"
     * 1292 px tall — 64 % of the page.  Four such cells appeared in one export,
     * and each one stretched its line's bbox across the whole table.  A printed
     * value is a few tens of pixels; a quarter of the page is generous and still
     * excludes every malformed merge seen so far.
     */
    private const val MAX_BOX_HEIGHT_SHARE = 0.25

    /** The whole document as one hOCR file (one XHTML page, all pages inside). */
    fun build(pages: List<Page>, language: String = "fa"): String {
        val sb = StringBuilder(4096)
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        sb.append("<!DOCTYPE html PUBLIC \"-//W3C//DTD XHTML 1.0 Transitional//EN\" ")
        sb.append("\"http://www.w3.org/TR/xhtml1/DTD/xhtml1-transitional.dtd\">\n")
        sb.append("<html xmlns=\"http://www.w3.org/1999/xhtml\" xml:lang=\"").append(esc(language))
        sb.append("\" lang=\"").append(esc(language)).append("\">\n<head>\n")
        sb.append("<title>").append(esc(pages.firstOrNull()?.title ?: "OCR")).append("</title>\n")
        sb.append("<meta http-equiv=\"Content-Type\" content=\"text/html;charset=utf-8\" />\n")
        sb.append("<meta name=\"ocr-system\" content=\"formocr\" />\n")
        sb.append("<meta name=\"ocr-capabilities\" content=\"ocr_page ocr_carea ocr_line ocrx_word\" />\n")
        sb.append("</head>\n<body>\n")
        pages.forEachIndexed { p, page ->
            pageDiv(sb, page, p + 1)
        }
        sb.append("</body>\n</html>\n")
        return sb.toString()
    }

    private fun pageDiv(sb: StringBuilder, page: Page, p: Int) {
        sb.append("<div class=\"ocr_page\" id=\"page_").append(p).append("\" title=\"")
        sb.append("image &quot;").append(esc(page.imageName)).append("&quot;; ")
        sb.append("bbox 0 0 ").append(page.width).append(' ').append(page.height)
        sb.append("; ppageno ").append(p - 1).append("\">\n")
        page.areas.forEachIndexed { a, area ->
            sb.append("<div class=\"ocr_carea\" id=\"block_").append(p).append('_').append(a + 1)
            sb.append("\" title=\"")
            // A block with no words still needs a box; the page is the honest one.
            sb.append(bbox(area.box ?: Box(0, 0, page.width, page.height)))
            sb.append("\">\n")
            area.lines.forEachIndexed { l, line ->
                sb.append("<p class=\"ocr_line\" id=\"line_").append(p).append('_').append(a + 1)
                sb.append('_').append(l + 1).append("\" title=\"")
                line.box?.let { sb.append(bbox(it)) }
                sb.append("\">")
                line.words.forEachIndexed { w, word ->
                    if (w > 0) sb.append(' ')
                    sb.append("<span class=\"ocrx_word\" id=\"word_").append(p).append('_')
                    sb.append(a + 1).append('_').append(l + 1).append('_').append(w + 1)
                    sb.append("\" title=\"").append(bbox(word.box))
                    word.confidence?.let { sb.append("; x_wconf ").append(it.coerceIn(0, 100)) }
                    sb.append("\">").append(esc(word.text)).append("</span>")
                }
                sb.append("</p>\n")
            }
            sb.append("</div>\n")
        }
        sb.append("</div>\n")
    }

    private fun bbox(b: Box): String = "bbox ${b.x0} ${b.y0} ${b.x1} ${b.y1}"

    /**
     * XHTML text escaping.  Persian text needs none of it; a form's cell that
     * contains `&` or `<` does, and an unescaped one produces a file no parser
     * will open — which is a silent data loss, not a rendering artefact.
     */
    fun esc(text: String): String {
        val sb = StringBuilder(text.length + 8)
        for (c in text) {
            when (c) {
                '&' -> sb.append("&amp;")
                '<' -> sb.append("&lt;")
                '>' -> sb.append("&gt;")
                '"' -> sb.append("&quot;")
                '\'' -> sb.append("&#39;")
                else -> sb.append(c)
            }
        }
        return sb.toString()
    }
}
