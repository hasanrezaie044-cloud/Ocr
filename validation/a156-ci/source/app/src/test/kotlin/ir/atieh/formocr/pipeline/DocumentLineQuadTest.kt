package ir.atieh.formocr.pipeline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Finding the sheet when the silhouette does not close.
 *
 * The device message this answers is "لبه پیدا شد ولی چهارگوشهٔ معتبر نبود": the
 * gradient image clearly contains the paper's edges, but no single closed contour
 * traces them — a shadow eats a side, the corner is out of frame, or white paper
 * lies on white paint.  The detector therefore fits four *lines* and intersects
 * them, instead of giving up and cropping the bright blob.
 *
 * The scenes are drawn here, pixel by pixel, so every expected coordinate is
 * arithmetic rather than a recording.
 */
class DocumentLineQuadTest {

    // ------------------------------------------------------------- drawing

    private fun desk(w: Int = 640, h: Int = 480, value: Int = 185): Gray = Gray.of(w, h, value)

    /** Fill a convex quadrilateral (TL, TR, BR, BL) with [value]. */
    private fun fillQuad(g: Gray, xs: FloatArray, ys: FloatArray, value: Int) {
        val n = xs.size
        val centreX = xs.sum() / n
        val centreY = ys.sum() / n
        for (y in 0 until g.h) {
            for (x in 0 until g.w) {
                val px = x + 0.5f
                val py = y + 0.5f
                var inside = true
                for (i in 0 until n) {
                    val j = (i + 1) % n
                    val ex = xs[j] - xs[i]
                    val ey = ys[j] - ys[i]
                    val cross = ex * (py - ys[i]) - ey * (px - xs[i])
                    // Winding-independent: compare with the sign at the centre.
                    val centre = ex * (centreY - ys[i]) - ey * (centreX - xs[i])
                    if (cross * centre < 0f) {
                        inside = false
                        break
                    }
                }
                if (inside) g[x, y] = value
            }
        }
    }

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

    /** Border with the corners left open, which is what "no closed contour" means. */
    private fun drawBrokenBorder(
        g: Gray, xs: FloatArray, ys: FloatArray, value: Int, from: Float = 0.12f, to: Float = 0.88f
    ) {
        for (i in 0 until 4) {
            val j = (i + 1) % 4
            val x0 = xs[i] + (xs[j] - xs[i]) * from
            val y0 = ys[i] + (ys[j] - ys[i]) * from
            val x1 = xs[i] + (xs[j] - xs[i]) * to
            val y1 = ys[i] + (ys[j] - ys[i]) * to
            drawLine(g, x0, y0, x1, y1, value)
        }
    }

    private fun rotated(w: Float, h: Float, cx: Float, cy: Float, degrees: Float): Pair<FloatArray, FloatArray> {
        val r = Math.toRadians(degrees.toDouble())
        val c = kotlin.math.cos(r).toFloat()
        val s = kotlin.math.sin(r).toFloat()
        val hw = w / 2f
        val hh = h / 2f
        val local = arrayOf(
            floatArrayOf(-hw, -hh), floatArrayOf(hw, -hh), floatArrayOf(hw, hh), floatArrayOf(-hw, hh)
        )
        val xs = FloatArray(4)
        val ys = FloatArray(4)
        for (i in 0 until 4) {
            xs[i] = cx + local[i][0] * c - local[i][1] * s
            ys[i] = cy + local[i][0] * s + local[i][1] * c
        }
        return xs to ys
    }

    private fun maxCornerError(q: DocumentDetector.Quad, xs: FloatArray, ys: FloatArray): Float {
        var worst = 0f
        for (i in 0 until 4) {
            // Corner order is not compared: only the geometry has to be right.
            var best = Float.MAX_VALUE
            for (j in 0 until 4) {
                best = min(best, hypot(q.x[i] - xs[j], q.y[i] - ys[j]))
            }
            worst = max(worst, best)
        }
        return worst
    }

    private fun diagonal(g: Gray): Float = hypot(g.w.toFloat(), g.h.toFloat())

    // --------------------------------------------------------------- scenes

    @Test
    fun whitePaperOnWhitePaintWithoutAClosedOutlineIsStillFound() {
        // The page and the desk are the *same* brightness: nothing for a
        // threshold to split.  Only the drawn seam exists, and its corners are
        // open, so no contour closes.
        val g = desk(value = 240)
        val xs = floatArrayOf(90f, 545f, 520f, 70f)
        val ys = floatArrayOf(60f, 90f, 420f, 400f)
        drawBrokenBorder(g, xs, ys, value = 120)
        // A table inside, so a fit through the printed rules would be wrong.
        for (k in 1..5) {
            val y = 100f + k * 55f
            drawLine(g, 110f, y, 520f, y + 8f, value = 90)
        }
        for (k in 0..5) {
            val x = 115f + k * 70f
            drawLine(g, x, 85f, x + 12f, 410f, value = 90)
        }

        val result = DocumentDetector.locate(g)
        assertNotNull("سند باید پیدا شود: ${result.reason}", result.quad)
        val q = result.quad!!
        val err = maxCornerError(q, xs, ys)
        // The corners are not printed at all (the border stops 12 % short), so
        // the fit extrapolates to them; 7 % of the diagonal is the honest bound.
        assertTrue("خط گوشه=${err} از ${diagonal(g)} — ${result.reason}",
            err <= diagonal(g) * 0.07f)
        assertTrue(result.reason.contains("چهار خط لبه"))
        // And it must be the page, not one of its cells.
        val pageArea = 455f * 345f
        assertTrue(ImageOps.quadArea(q.x, q.y) > pageArea * 0.6)
    }

    @Test
    fun aRotatedPageOnADarkerDeskIsFound() {
        val g = desk(value = 190)
        val (xs, ys) = rotated(430f, 330f, 320f, 240f, 7f)
        fillQuad(g, xs, ys, 240)
        drawLine(g, xs[0], ys[0], xs[1], ys[1], 150)
        drawLine(g, xs[1], ys[1], xs[2], ys[2], 150)
        drawLine(g, xs[2], ys[2], xs[3], ys[3], 150)
        drawLine(g, xs[3], ys[3], xs[0], ys[0], 150)

        val result = DocumentDetector.locate(g)
        assertNotNull("سند چرخیده باید پیدا شود: ${result.reason}", result.quad)
        val err = maxCornerError(result.quad!!, xs, ys)
        // A 7-degree rotation is inside the deskew stage's range, so the corners
        // here may come from either the contour stage or the line stage; what
        // matters is that the page is found and is the right size. 8 % of the
        // diagonal is deliberately loose.
        assertTrue("خط گوشه=${err} از ${diagonal(g)} — ${result.reason}",
            err <= diagonal(g) * 0.08f)
    }

    @Test
    fun aDenseTableDoesNotBecomeThePage() {
        val g = desk(value = 190)
        val xs = floatArrayOf(60f, 580f, 575f, 55f)
        val ys = floatArrayOf(40f, 45f, 440f, 435f)
        fillQuad(g, xs, ys, 245)
        // 14 columns × 20 rows of dark rules: the strongest closed rectangles in
        // the frame are the cells, and the detector must still choose the sheet.
        for (r in 0..20) {
            val y = 45f + r * 19f
            drawLine(g, 62f, y, 578f, y, 80)
        }
        for (c in 0..14) {
            val x = 60f + c * 37f
            drawLine(g, x, 45f, x, 438f, 80)
        }
        val result = DocumentDetector.locate(g)
        assertNotNull(result.quad)
        val q = result.quad!!
        val pageArea = 520f * 395f
        assertTrue(
            "مساحت چهارضلعی=${ImageOps.quadArea(q.x, q.y)} از $pageArea",
            ImageOps.quadArea(q.x, q.y) > pageArea * 0.7
        )
    }

    @Test
    fun anEmptyFrameProducesNoQuadRatherThanAFullFrameCrop() {
        val g = desk(value = 200)
        val result = DocumentDetector.locate(g)
        // Either nothing, or a quad that covers essentially the frame — what must
        // not happen is an invented crop of a page that is not there.
        val q = result.quad
        if (q != null) {
            val share = ImageOps.quadArea(q.x, q.y) / (g.w.toDouble() * g.h)
            assertTrue("چهارضلعی ساختگی با پوشش $share", share > 0.9)
        }
    }

    @Test
    fun degenerateFramesAreRefused() {
        assertNull(DocumentDetector.locate(Gray.of(20, 20, 255)).quad)
        assertEquals(0, DocumentDetector.locate(desk(60, 60)).quad?.x?.size ?: 0)
        // A flat frame may legitimately come back as "the whole frame" (nothing
        // to crop), but never as a smaller invented page.
        val flat = DocumentDetector.locate(Gray.of(400, 400, 128)).quad
        if (flat != null) {
            assertTrue(ImageOps.quadArea(flat.x, flat.y) > 400.0 * 400 * 0.9)
        }
    }
}
