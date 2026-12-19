package ir.atieh.formocr.pipeline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Enhancement geometry and binary-first OCR policy regression tests. */
class EnhancerTest {

    /** A page with printing on it: rules, digits, and a lighting gradient. */
    private fun page(w: Int = 260, h: Int = 360): Gray {
        val g = Gray.of(w, h, 255)
        // horizontal rules
        for (y in 40 until h - 40 step 20) {
            for (x in 20 until w - 20) g[x, y] = 40
        }
        // a few dark marks, like digits sitting between the rules
        for (y in 50 until h - 40 step 20) {
            for (x in 60 until 120 step 3) g[x, y] = 25
        }
        // uneven lighting: darker to the right
        for (y in 0 until h) {
            for (x in 0 until w) {
                val v = g[x, y].toInt() and 0xFF
                val shade = 1.0 - 0.35 * x / w
                g[x, y] = (v * shade).toInt().coerceIn(0, 255)
            }
        }
        return g
    }

    @Test
    fun `original and black white modes are allowed to feed OCR`() {
        assertTrue(ScanMode.ORIGINAL.isOcrSafe)
        assertTrue(ScanMode.BLACK_WHITE.isOcrSafe)
        assertFalse(ScanMode.SMART.isOcrSafe)
        assertFalse(ScanMode.MAGIC_COLOR.isOcrSafe)
    }

    @Test
    fun `original returns the page untouched`() {
        val g = page()
        val out = Enhancer.present(g, ScanMode.ORIGINAL)
        assertTrue("original must be the same buffer", out === g)
    }

    @Test
    fun `smart and magic preserve the page size`() {
        val g = page()
        for (mode in listOf(ScanMode.SMART, ScanMode.MAGIC_COLOR)) {
            val out = Enhancer.present(g, mode)
            assertEquals(g.w, out.w)
            assertEquals(g.h, out.h)
        }
    }

    @Test
    fun `enhancement keeps stroke energy inside the safe band`() {
        // The measured band on the reference set was 0.97-1.19.  Losing a fifth
        // of the edge energy means strokes were eaten; gaining more than half
        // means contrast was invented.  Both would silently change what the
        // recognisers see.
        val g = page()
        for (mode in listOf(ScanMode.SMART, ScanMode.MAGIC_COLOR)) {
            val out = Enhancer.present(g, mode)
            val verdict = Enhancer.checkForOcr(g, out)
            assertTrue(
                "${mode.labelFa}: ${verdict.reason}",
                verdict.safe
            )
        }
    }

    @Test
    fun `smart removes the lighting gradient`() {
        // The left third and the right third of the original differ by ~35 % in
        // brightness.  After flattening they should be much closer.
        val g = page()
        val out = Enhancer.present(g, ScanMode.SMART)
        fun meanPaper(img: Gray, fromX: Int, toX: Int): Double {
            var s = 0.0
            var n = 0
            for (y in 50 until img.h - 50) {
                for (x in fromX until toX) {
                    val v = img[x, y].toInt() and 0xFF
                    if (v > 140) { s += v; n++ }
                }
            }
            return if (n == 0) 0.0 else s / n
        }
        val beforeLeft = meanPaper(g, 10, 60)
        val beforeRight = meanPaper(g, g.w - 60, g.w - 10)
        val afterLeft = meanPaper(out, 10, 60)
        val afterRight = meanPaper(out, out.w - 60, out.w - 10)
        val beforeGap = kotlin.math.abs(beforeLeft - beforeRight)
        val afterGap = kotlin.math.abs(afterLeft - afterRight)
        assertTrue(
            "gradient should shrink: before=$beforeGap after=$afterGap",
            afterGap < beforeGap * 0.6
        )
    }

    @Test
    fun `magic is not darker than smart overall`() {
        // Sharpening must not be implemented as a contrast boost that drags the
        // paper down; the paper level is the reference the recognisers see.
        val g = page()
        fun mean(img: Gray): Double {
            var s = 0L
            for (b in img.data) s += (b.toInt() and 0xFF)
            return s.toDouble() / img.data.size
        }
        val smart = Enhancer.present(g, ScanMode.SMART)
        val magic = Enhancer.present(g, ScanMode.MAGIC_COLOR)
        assertTrue(mean(magic) >= mean(smart) - 2.0)
    }

    @Test
    fun `a destructive enhancement is reported unsafe`() {
        // A blank page has no structure to preserve; comparing it against a page
        // full of printing must not be called safe.
        val printed = page()
        val blank = Gray.of(printed.w, printed.h, 127)
        val verdict = Enhancer.checkForOcr(printed, blank)
        assertFalse(verdict.safe)
    }

    @Test
    fun `binary high edge energy is accepted and preferred for OCR`() {
        val source = page()
        val binary = Enhancer.present(source, ScanMode.BLACK_WHITE)
        assertTrue(binary.data.all { it == 0.toByte() || it == 255.toByte() })
        assertTrue(Enhancer.checkForOcr(source, binary).safe)
        val choice = OcrPrep.choose(source)
        assertEquals("black_white", choice.name)
        assertTrue(choice.candidates.single { it.name == "black_white" }.safe)
        assertTrue(choice.image.data.all { it == 0.toByte() || it == 255.toByte() })
    }

    @Test
    fun `labels are Persian and distinct`() {
        val labels = ScanMode.entries.map { it.labelFa }
        assertEquals(labels.size, labels.distinct().size)
        for (l in labels) assertNotNull(l)
    }
}
