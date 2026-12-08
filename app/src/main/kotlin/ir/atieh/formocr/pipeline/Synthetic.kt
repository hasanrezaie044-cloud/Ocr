package ir.atieh.formocr.pipeline

/**
 * Draws glyphs into a [Gray] so the engines can be exercised without a photo.
 *
 * This is a diagnostic aid, not a font engine.  It draws strokes as short line
 * segments on a white page; the shapes are close enough to Persian numerals and
 * to a date layout for Tesseract to be given a fair chance, and the digit
 * network is only checked for producing output at all.
 *
 * Everything is plain arithmetic on the byte buffer: no Android graphics, no
 * assets, so the tests can run off-device as well.
 */
object Synthetic {

    /** A single numeral, centred on a white page. */
    fun glyph(ch: Char, w: Int, h: Int): Gray {
        val page = Gray.of(w, h, 255)
        val pad = minOf(w, h) / 6
        val x0 = pad.toFloat()
        val y0 = pad.toFloat()
        val x1 = (w - pad).toFloat()
        val y1 = (h - pad).toFloat()
        when (ch) {
            '۳' -> {
                // Three: two stacked bowls, approximated by two open curves.
                arc(page, x0, y0, x1, (y0 + y1) / 2f, 3f)
                arc(page, x0, (y0 + y1) / 2f, x1, y1, 3f)
            }
            '۱' -> line(page, x0 + (x1 - x0) * 0.2f, y0, x0 + (x1 - x0) * 0.2f, y1, 4f)
            '۰' -> ellipse(page, x0, y0, x1, y1, 4f)
            else -> line(page, x0, y1, x1, y0, 3f)
        }
        return page
    }

    /** A line of text, drawn left to right at a fixed size. */
    fun text(s: String, h: Int, w: Int): Gray {
        val page = Gray.of(w, h, 255)
        val size = (h * 0.55f)
        var x = h * 0.3f
        val top = (h - size) / 2f
        val bottom = top + size
        for (ch in s) {
            when {
                ch.isDigit() -> {
                    glyphInto(page, ch, x, top, x + size * 0.7f, bottom)
                    x += size * 0.95f
                }
                ch == '/' -> {
                    line(page, x + size * 0.1f, bottom, x + size * 0.5f, top, 3f)
                    x += size * 0.7f
                }
                else -> x += size * 0.4f
            }
        }
        return page
    }

    private fun glyphInto(g: Gray, ch: Char, x0: Float, y0: Float, x1: Float, y1: Float) {
        val mid = (y0 + y1) / 2f
        when (ch) {
            '۰' -> ellipse(g, x0, y0, x1, y1, 3f)
            '۱' -> line(g, x0 + (x1 - x0) * 0.3f, y0, x0 + (x1 - x0) * 0.3f, y1, 4f)
            '۲' -> { arc(g, x0, y0, x1, mid, 3f); line(g, x0, y1, x1, y1, 3f) }
            '۳' -> { arc(g, x0, y0, x1, mid, 3f); arc(g, x0, mid, x1, y1, 3f) }
            '۴' -> { line(g, x0, y0, x1, mid, 3f); line(g, x1, y0, x1, y1, 3f) }
            '۵' -> ellipse(g, x0, y0, (x0 + x1) / 2f, mid, 3f)
            '۶' -> { line(g, x1, y0, x0, mid, 3f); ellipse(g, x0, mid, x1, y1, 3f) }
            '۷' -> { line(g, x0, y0 + (y1 - y0) * 0.2f, x1, y0 + (y1 - y0) * 0.2f, 3f)
                     line(g, x1, y0, x1, y1, 3f) }
            '۸' -> { ellipse(g, x0, y0, x1, mid, 3f); ellipse(g, x0, mid, x1, y1, 3f) }
            '۹' -> { ellipse(g, x0, y0, x1, mid, 3f); line(g, x1, mid, x1, y1, 3f) }
        }
    }

    private fun ink(g: Gray, x: Int, y: Int, radius: Int) {
        for (dy in -radius..radius) {
            for (dx in -radius..radius) {
                if (dx * dx + dy * dy > radius * radius) continue
                val xx = x + dx
                val yy = y + dy
                if (xx in 0 until g.w && yy in 0 until g.h) g[xx, yy] = 0
            }
        }
    }

    private fun line(g: Gray, xa: Float, ya: Float, xb: Float, yb: Float, width: Float) {
        val steps = (maxOf(kotlin.math.abs(xb - xa), kotlin.math.abs(yb - ya)) * 2).toInt() + 2
        for (i in 0..steps) {
            val t = i.toFloat() / steps
            ink(g, (xa + (xb - xa) * t).toInt(), (ya + (yb - ya) * t).toInt(), width.toInt())
        }
    }

    private fun ellipse(g: Gray, x0: Float, y0: Float, x1: Float, y1: Float, width: Float) {
        val cx = (x0 + x1) / 2f
        val cy = (y0 + y1) / 2f
        val rx = (x1 - x0) / 2f
        val ry = (y1 - y0) / 2f
        val steps = ((rx + ry) * 2).toInt().coerceAtLeast(16)
        for (i in 0 until steps) {
            val a = 2.0 * Math.PI * i / steps
            ink(
                g,
                (cx + rx * kotlin.math.cos(a)).toInt(),
                (cy + ry * kotlin.math.sin(a)).toInt(),
                width.toInt()
            )
        }
    }

    /** Two arcs making a "3"-like stack of bowls. */
    private fun arc(g: Gray, x0: Float, y0: Float, x1: Float, y1: Float, width: Float) {
        val cx = (x0 + x1) / 2f
        val cy = (y0 + y1) / 2f
        val rx = (x1 - x0) / 2f
        val ry = (y1 - y0) / 2f
        val steps = ((rx + ry)).toInt().coerceAtLeast(12)
        // Right-hand half of the ellipse, top to bottom, twice.
        for (i in 0..steps) {
            val a = -Math.PI / 2 + Math.PI * i / steps
            ink(g, (cx + rx * kotlin.math.cos(a)).toInt(), (cy + ry * kotlin.math.sin(a)).toInt(), width.toInt())
        }
    }
}
