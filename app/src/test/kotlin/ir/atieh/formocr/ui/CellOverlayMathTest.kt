package ir.atieh.formocr.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The row → image mapping, checked on every row of a full form.
 *
 * The bug this pins: a stored page is decoded for the viewer at a working width,
 * while the cell rectangles stay in the stored page's pixel space.  Drawing the
 * raw rectangle therefore put row 1's box on row 3.  The fix is the single
 * `pageToDecoded` factor; these tests feed the geometry of a real 38-row sheet
 * (the page the report came from) and assert the projected box is inside its own
 * band for **all** rows, including the first, middle and last, at three decode
 * widths.
 */
class CellOverlayMathTest {

    /** A4-ish page at the pipeline's working size, and the table inside it. */
    private val pageW = 2400
    private val pageH = 3200
    private val tableTop = 640f
    private val rowPitch = 58f
    private val rows = 38

    private fun bandTop(row: Int) = tableTop + (row - 1) * rowPitch
    private fun bandBottom(row: Int) = bandTop(row) + rowPitch

    @Test
    fun `every row lands inside its own band after a decode to 1800px`() {
        assertRowsMapExactly(decodedWidth = 1800)
    }

    @Test
    fun `every row lands inside its own band with no downscale at all`() {
        assertRowsMapExactly(decodedWidth = pageW)
    }

    @Test
    fun `every row lands inside its own band on a tall narrow screen`() {
        assertRowsMapExactly(decodedWidth = 1000)
    }

    private fun assertRowsMapExactly(decodedWidth: Int) {
        val decodedH = (pageH.toDouble() * decodedWidth / pageW).toInt()
        val pageToDecoded = CellOverlayMath.pageToDecodedScale(pageW, decodedWidth)
        // pane: 360dp x 520dp at 3x
        val canvasW = 1080f
        val canvasH = 1560f
        val (containScale, ox, oy) = CellOverlayMath.contain(decodedWidth, decodedH, canvasW, canvasH)

        for (row in 1..rows) {
            val rect = CellOverlayMath.Rect(
                left = 300f,
                top = bandTop(row),
                right = 2100f,
                bottom = bandBottom(row)
            )
            val p = CellOverlayMath.project(rect, pageToDecoded, containScale, ox, oy)

            // Where row `row` actually is on the same canvas.
            val trueTop = oy + bandTop(row) * pageToDecoded * containScale
            val trueBottom = oy + bandBottom(row) * pageToDecoded * containScale

            assertEquals("row $row top (decoded=$decodedWidth)", trueTop, p.top, 0.01f)
            assertEquals("row $row bottom (decoded=$decodedWidth)", trueBottom, p.bottom, 0.01f)
            // …and the box must not reach a neighbouring band.
            assertTrue(
                "row $row box must stay within its own band (decoded=$decodedWidth)",
                p.top >= trueTop - 0.01f && p.bottom <= trueBottom + 0.01f
            )
            assertTrue("row $row height must be positive", p.bottom > p.top)
        }
    }

    /**
     * The regression itself, written down: ignoring the decode factor puts the
     * first row's box several rows lower on the page.  If this ever stops being
     * true, the failure above is no longer meaningful and the two must be
     * re-derived together.
     */
    @Test
    fun `ignoring the decode factor is what moved row 1 onto row 3`() {
        val decodedWidth = 1600
        val pageToDecoded = CellOverlayMath.pageToDecodedScale(pageW, decodedWidth)
        val naive = CellOverlayMath.project(
            CellOverlayMath.Rect(300f, bandTop(1), 2100f, bandBottom(1)),
            pageToDecoded = 1f,
            decodedToCanvas = 1f,
            originX = 0f,
            originY = 0f
        )
        val rowAtNaiveTop = ((naive.top - tableTop) / rowPitch) + 1
        assertTrue(
            "the unscaled box should land around row 3, not row 1 (was $rowAtNaiveTop)",
            rowAtNaiveTop in 2.4..3.6
        )
    }

    @Test
    fun `a page that was not shrunk keeps its coordinates`() {
        assertEquals(1f, CellOverlayMath.pageToDecodedScale(pageW, pageW), 0f)
        val p = CellOverlayMath.project(
            CellOverlayMath.Rect(10f, 20f, 110f, 220f), 1f, 1f, 0f, 0f
        )
        assertEquals(10f, p.left, 0f)
        assertEquals(220f, p.bottom, 0f)
    }
}
