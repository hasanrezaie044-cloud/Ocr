package ir.atieh.formocr.pipeline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Which corners of a detected page are *measured* and which are *guessed*.
 *
 * The crop screen uses this to colour its handles: a corner where both adjacent
 * edges have gradient is drawn teal, a corner the line stage merely extrapolated
 * is drawn amber and named in the hint line.  Without it the screen has to say
 * «گوشه‌ها را بکشید» and the user ends up re-checking four corners when one was
 * wrong — the training complaint that started this round, in miniature.
 */
class CornerConfidenceTest {

    private fun desk(w: Int = 480, h: Int = 360, value: Int = 170): Gray = Gray.of(w, h, value)

    private fun drawLine(g: Gray, x0: Float, y0: Float, x1: Float, y1: Float, value: Int, radius: Int = 1) {
        val steps = max(abs(x1 - x0), abs(y1 - y0)).roundToInt().coerceAtLeast(1)
        for (s in 0..steps) {
            val t = s.toFloat() / steps
            val cx = x0 + (x1 - x0) * t
            val cy = y0 + (y1 - y0) * t
            for (dy in -radius..radius) {
                for (dx in -radius..radius) {
                    if (dx * dx + dy * dy > radius * radius + 1) continue
                    val x = (cx + dx).roundToInt()
                    val y = (cy + dy).roundToInt()
                    if (x in 0 until g.w && y in 0 until g.h) g[x, y] = value
                }
            }
        }
    }

    private fun fill(g: Gray, x0: Int, y0: Int, x1: Int, y1: Int, value: Int) {
        for (y in y0 until y1) for (x in x0 until x1) g[x, y] = value
    }

    private fun quadOf(xs: FloatArray, ys: FloatArray) = DocumentDetector.Quad(xs, ys)

    @Test
    fun aPageWithAllFourBordersScoresEveryCornerWell() {
        val g = desk()
        fill(g, 60, 45, 420, 315, 245)
        for (i in 0 until 4) {
            val j = (i + 1) % 4
            val x0 = floatArrayOf(60f, 419f, 419f, 60f)[i]
            val y0 = floatArrayOf(45f, 45f, 314f, 314f)[i]
            val x1 = floatArrayOf(60f, 419f, 419f, 60f)[j]
            val y1 = floatArrayOf(45f, 45f, 314f, 314f)[j]
            drawLine(g, x0, y0, x1, y1, 70)
        }
        val q = quadOf(
            floatArrayOf(60f, 419f, 419f, 60f),
            floatArrayOf(45f, 45f, 314f, 314f)
        )
        val c = DocumentDetector.cornerConfidence(g, q)
        assertEquals(4, c.size)
        for (i in 0 until 4) {
            assertTrue("گوشهٔ $i: ${c[i]}", c[i] > 0.6f)
        }
    }

    @Test
    fun theCornersOfAMissingBottomBorderScoreLow() {
        // Bottom edge absent *and* the page is the same brightness as the desk,
        // so nothing but ink marks that side: the bottom two corners have no
        // edge under them at all, while the top two are printed.
        val g = desk(value = 240)
        fill(g, 60, 45, 420, 315, 240)
        drawLine(g, 60f, 45f, 419f, 45f, 70)
        drawLine(g, 60f, 45f, 60f, 314f, 70)
        drawLine(g, 419f, 45f, 419f, 314f, 70)
        val q = quadOf(
            floatArrayOf(60f, 419f, 419f, 60f),
            floatArrayOf(45f, 45f, 314f, 314f)
        )
        val c = DocumentDetector.cornerConfidence(g, q)
        val top = max(c[0], c[1])
        val bottom = max(c[2], c[3])
        assertTrue("بالا=$top پایین=$bottom", top > bottom + 0.2f)
        assertTrue("پایین=$bottom", bottom < 0.55f)
    }

    @Test
    fun aDetectedQuadCarriesConfidenceForEveryCorner() {
        val g = desk()
        fill(g, 60, 45, 420, 315, 245)
        drawLine(g, 60f, 45f, 419f, 45f, 70)
        drawLine(g, 419f, 45f, 419f, 314f, 70)
        drawLine(g, 419f, 314f, 60f, 314f, 70)
        drawLine(g, 60f, 314f, 60f, 45f, 70)
        val result = DocumentDetector.locate(g)
        assertNotNull("کادر پیدا نشد: ${result.reason}", result.quad)
        assertEquals(4, result.cornerConfidence.size)
        for (v in result.cornerConfidence) {
            assertTrue("مقدار=$v", v in 0f..1f)
        }
    }

    @Test
    fun confidenceIsAlwaysFourValuesOrNoneAtAll() {
        // Whatever the frame, the list is either empty (no quad) or exactly four
        // values -- the screen indexes it by corner and must never run off it.
        val frames = listOf(desk(value = 128), desk(value = 250), Gray.of(120, 90, 30))
        for (g in frames) {
            val r = DocumentDetector.locate(g)
            if (r.quad == null) assertTrue("بدون کادر باید خالی باشد", r.cornerConfidence.isEmpty())
            else assertEquals(4, r.cornerConfidence.size)
        }
    }
}
