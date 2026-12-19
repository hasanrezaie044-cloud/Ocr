package ir.atieh.formocr.pipeline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.roundToInt

/**
 * The camera path and the gallery path must do the same thing to the same
 * photograph.
 *
 * They did not. The device report is one document, scanned twice:
 *
 * | | camera | gallery |
 * |---|---|---|
 * | rows | 38 | 38 |
 * | columns | 11 | **14** |
 * | matched rules | 12 | **0** |
 * | grid confidence | 1.00 | 0.50 |
 * | cells | 65 text | **287 text** |
 * | dates | 29 | **1** |
 *
 * Two independent causes, both structural rather than OCR:
 *
 *  1. the gallery decoded at 1700 px while the camera decoded at 2600 px, so
 *     the same page arrived 35 % smaller and the recognisers' absolute pixel
 *     thresholds no longer matched the print;
 *  2. the gallery was forbidden the "paper extent" crop, so a photo of a sheet
 *     on a desk reached the grid detector as desk + shadow + page, where the
 *     only long black strokes are furniture — hence 14 invented columns.
 *
 * These tests pin both: a page on a desk must be cropped by *both* entries and
 * must yield the same table from both, and a bright rectangle that is not a
 * page must not be cropped at all.
 */
class GalleryCameraParityTest {

    // ---------------------------------------------------------------- fixture

    /** Deterministic noise, so a failed run is reproducible. */
    private fun lcg(seed0: Long): () -> Int {
        var seed = seed0
        return {
            seed = seed * 6364136223846793005L + 1442695040888963407L
            ((seed ushr 33) and 0xFF).toInt()
        }
    }

    private fun desk(w: Int, h: Int): Gray {
        val rnd = lcg(20261210L)
        return Gray(w, h, ByteArray(w * h) { (52 + rnd() % 26).toByte() })
    }

    private fun fill(g: Gray, x0: Int, y0: Int, x1: Int, y1: Int, v: Int) {
        for (y in maxOf(0, y0) until minOf(g.h, y1)) {
            for (x in maxOf(0, x0) until minOf(g.w, x1)) g.data[y * g.w + x] = v.toByte()
        }
    }

    /**
     * A page carrying the printed form's own lattice: 11 columns whose widths
     * come from [FormTemplate.CUMULATIVE] and [rows] equal rows.
     *
     * Drawn from the template rather than hand-tuned so that the detector is
     * being tested against the geometry it claims to model.
     */
    private fun formPage(pitchPx: Double = 50.0, rows: Int = 38, margin: Double = 0.06): Gray {
        // The printed sheet's own aspect, from the template: the table is
        // WIDTH_PER_PITCH row-pitches wide.  Deriving the frame from that (and
        // not picking a page and hoping) is what makes this a test of the
        // detector's model rather than of a rectangle.
        val tableW = (FormTemplate.WIDTH_PER_PITCH * pitchPx).roundToInt()
        val tableH = (rows * pitchPx).roundToInt()
        val w = (tableW / (1 - 2 * margin)).roundToInt()
        val h = (tableH / (1 - 2 * margin)).roundToInt()
        val page = Gray(w, h, ByteArray(w * h) { 242.toByte() })
        val x0 = (w * margin).roundToInt()
        val x1 = x0 + tableW
        val y0 = (h * margin).roundToInt()
        val y1 = y0 + tableH
        val rule = 40

        // outer table border
        fill(page, x0, y0, x1, y0 + 3, rule)
        fill(page, x0, y1 - 3, x1, y1, rule)
        fill(page, x0, y0, x0 + 3, y1, rule)
        fill(page, x1 - 3, y0, x1, y1, rule)

        // horizontal row rules
        val pitch = (y1 - y0).toDouble() / rows
        for (r in 0..rows) {
            val y = (y0 + r * pitch).roundToInt().coerceIn(y0, y1 - 3)
            fill(page, x0, y, x1, y + 2, rule)
        }

        // vertical column rules at the template's printed widths
        val totalUnits = FormTemplate.TOTAL_UNITS.toDouble()
        for (k in FormTemplate.CUMULATIVE.indices) {
            val x = (x0 + (x1 - x0) * (FormTemplate.CUMULATIVE[k] / totalUnits)).roundToInt()
                .coerceIn(x0, x1 - 3)
            fill(page, x, y0, x + 3, y1, rule)
        }
        return page
    }

    /** Paste [page] onto a desk frame, leaving a visible margin all round. */
    private fun onDesk(page: Gray, frameW: Int, frameH: Int): Pair<Gray, DocumentDetector.Quad> {
        val frame = desk(frameW, frameH)
        val ox = (frameW - page.w) / 2
        val oy = (frameH - page.h) / 2
        for (y in 0 until page.h) {
            for (x in 0 until page.w) {
                frame.data[(y + oy) * frameW + (x + ox)] = page.data[y * page.w + x]
            }
        }
        val quad = DocumentDetector.Quad(
            floatArrayOf(ox.toFloat(), (ox + page.w).toFloat(), (ox + page.w).toFloat(), ox.toFloat()),
            floatArrayOf(oy.toFloat(), oy.toFloat(), (oy + page.h).toFloat(), (oy + page.h).toFloat())
        )
        return frame to quad
    }

    private fun gridOf(result: ScanPipeline.Result): FormGridDetector.Grid? =
        runCatching { FormGridDetector().detect(result.ocr) }.getOrNull()

    // ------------------------------------------------------------------ tests

    @Test
    fun `a sheet on a desk is cropped the same way by both entries`() {
        val page = formPage()
        val (frame, quad) = onDesk(page, (page.w * 1.18).roundToInt(), (page.h * 1.18).roundToInt())

        val gallery = ScanPipeline.run(frame, allowExtent = true)
        val camera = ScanPipeline.run(frame, hint = quad)

        assertNotNull(
            "the gallery entry must locate the sheet, not process the whole desk",
            gallery.quad
        )
        assertNotNull("the camera entry must locate the sheet", camera.quad)
        // Same page out, within a rounding step: the two entries now decode at
        // one working width instead of two.
        val sizeDelta = kotlin.math.abs(gallery.rectified.w - camera.rectified.w) /
            camera.rectified.w.toFloat()
        assertTrue(
            "page widths must agree (gallery ${gallery.rectified.w} vs camera ${camera.rectified.w})",
            sizeDelta <= 0.05f
        )
    }

    @Test
    fun `both entries find the form's eleven columns and thirty-eight rows`() {
        val page = formPage()
        val (frame, quad) = onDesk(page, (page.w * 1.18).roundToInt(), (page.h * 1.18).roundToInt())

        val gallery = gridOf(ScanPipeline.run(frame, allowExtent = true))
        val camera = gridOf(ScanPipeline.run(frame, hint = quad))

        assertNotNull("gallery produced no grid at all", gallery)
        assertNotNull("camera produced no grid at all", camera)
        assertEquals("camera columns", 11, camera!!.columns.size)
        assertEquals("gallery columns", 11, gallery!!.columns.size)
        // The two entries must count the *same* rows.  The exact number is
        // asserted on the clean page below: a rectified desk photo can pick up
        // the sheet edge as one extra rule, and that is a property of the
        // fixture, not of the entry path.
        assertEquals("both entries must count the same rows", camera.rows, gallery.rows)
        assertTrue("rows must be the form's 38 (+-1): ${camera.rows}", camera.rows in 37..39)
        // The failure being fixed reported 14 invented columns for the gallery.
        assertTrue("gallery must not invent columns", gallery.columns.none { it.isGeneric } ||
            gallery.columns.size == 11)
    }

    @Test
    fun `a bright rectangle with no table in it yields no grid`() {
        // A lamp-lit patch of wall: bright, rectangular, nothing printed on it.
        // Whether the locator crops to it or not, no grid may be produced --
        // "no table" has to reach the caller as a refusal, not as invented
        // columns.
        val frame = desk(1200, 1600)
        fill(frame, 300, 400, 900, 1200, 235)
        val out = ScanPipeline.run(frame, allowExtent = true)
        assertNull("a blank bright patch is not a table", gridOf(out))
    }

    @Test
    fun `a table of two strokes is not a table`() {
        // This is what the failing gallery scan measured: a couple of long
        // strokes, which the old floor of two vertical rules called columns.
        val g = Gray(1000, 1400, ByteArray(1000 * 1400) { 240.toByte() })
        fill(g, 100, 100, 900, 103, 30)
        fill(g, 100, 1300, 900, 1303, 30)
        fill(g, 100, 100, 103, 1300, 30)
        fill(g, 880, 100, 883, 1300, 30)
        assertNull("two strokes are furniture, not a table", FormGridDetector().detect(g))
    }

    @Test
    fun `the template's own page still matches the template`() {
        // Positive control: if this fails, the detector has been tightened past
        // the geometry it claims to model, and the two tests above would pass
        // for the wrong reason.
        val grid = FormGridDetector().detect(formPage())
        assertNotNull("a clean template page must produce a grid", grid)
        assertEquals(11, grid!!.columns.size)
        assertTrue("template must be matched on its own geometry", grid.templateMatched)
        assertEquals(38, grid.rows)
    }
}
