package ir.atieh.formocr.pipeline

import kotlin.math.sin
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The live lock has to answer "is this paper?" before it says «آماده».
 *
 * The three screenshots of 2026-12-13 are the specification: a phone held over a
 * patterned carpet, the green outline sitting on a fold, the quad growing to
 * cover the frame, and a shutter that was offered on a scene with no sheet in it.
 * These tests build the two scenes in miniature — paper on a busy background, and
 * the busy background itself — and pin the difference.
 */
class PaperGateTest {

    private fun frame(w: Int = 320, h: Int = 240, fill: (Int, Int) -> Int): Gray {
        val g = Gray.of(w, h)
        for (y in 0 until h) for (x in 0 until w) {
            g.data[y * w + x] = fill(x, y).coerceIn(0, 255).toByte()
        }
        return g
    }

    /** A patterned carpet: two crossing sinusoids, ~75..165 luma. */
    private fun carpetAt(x: Int, y: Int): Int =
        120 + (45 * sin(x / 3.0)).toInt() + (30 * sin(y / 5.0)).toInt()

    private fun paperOnCarpet(w: Int = 320, h: Int = 240, inset: Int = 30): Gray = frame(w, h) { x, y ->
        if (x in inset until w - inset && y in inset until h - inset) {
            if (y % 7 == 0 && x > inset + 4) 212 else 218
        } else {
            carpetAt(x, y)
        }
    }

    private fun quad(x0: Float, y0: Float, x1: Float, y1: Float) = floatArrayOf(
        x0, y0, x1, y0, x1, y1, x0, y1
    )

    @Test
    fun `a sheet on a patterned carpet is accepted`() {
        val v = PaperGate.inspect(paperOnCarpet(), quad(30f, 30f, 289f, 209f))
        assertTrue("a bright flat page must pass: ${v.lineFa()}", v.ok)
        assertTrue("paper is one tone", v.flatness > 0.55f)
    }

    @Test
    fun `the carpet itself, filling the frame, is refused`() {
        val carpet = frame { x, y -> carpetAt(x, y) }
        val v = PaperGate.inspect(carpet, quad(12f, 12f, 307f, 227f))
        assertFalse("textured background must not lock: ${v.lineFa()}", v.ok)
    }

    @Test
    fun `a narrow band of the scene is refused`() {
        // Screenshot 2: the outline is a horizontal band across the paper.
        val v = PaperGate.inspect(paperOnCarpet(), quad(8f, 100f, 311f, 112f))
        assertFalse("a 25:1 sliver is not a page: ${v.lineFa()}", v.ok)
    }

    @Test
    fun `a quad covering the whole frame is refused`() {
        val v = PaperGate.inspect(paperOnCarpet(), quad(0f, 0f, 319f, 239f))
        assertFalse("the frame is not the page: ${v.lineFa()}", v.ok)
    }

    @Test
    fun `a thumbnail-sized quad is refused`() {
        val v = PaperGate.inspect(paperOnCarpet(), quad(150f, 110f, 168f, 128f))
        assertFalse("too small to read: ${v.lineFa()}", v.ok)
    }

    @Test
    fun `a printed form with rules is still paper`() {
        // The gate must never reject the scene it exists to protect: a real form
        // is white paper carrying thin dark rules, ~15 % ink, not a flat tone.
        val g = frame { x, y ->
            val inside = x in 30 until 289 && y in 30 until 209
            when {
                !inside -> carpetAt(x, y)
                y % 12 == 0 || x % 40 == 0 -> 60
                else -> 226
            }
        }
        val v = PaperGate.inspect(g, quad(30f, 30f, 289f, 209f))
        assertTrue("a ruled form is paper: ${v.lineFa()}", v.ok)
    }
}
