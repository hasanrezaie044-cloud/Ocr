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
     * The regression itself, written down.
     *
     * Projecting with `pageToDecoded = 1` while the pane is showing a *shrunk*
     * page puts the box at the wrong place: converting that canvas position back
     * into page space lands several rows below the band it came from.  Asserting
     * the direction (not a magic number) is what keeps this a real test of the
     * mapping rather than a test of one device's arithmetic.
     */
    @Test
    fun `ignoring the decode factor moves a box down the page`() {
        val decodedWidth = 1600
        val decodedH = (pageH.toDouble() * decodedWidth / pageW).toInt()
        val pageToDecoded = CellOverlayMath.pageToDecodedScale(pageW, decodedWidth)
        val (containScale, _, oy) = CellOverlayMath.contain(decodedWidth, decodedH, 1080f, 1560f)

        val intended = CellOverlayMath.project(
            CellOverlayMath.Rect(300f, bandTop(1), 2100f, bandBottom(1)),
            pageToDecoded, containScale, 0f, oy
        )
        val naive = CellOverlayMath.project(
            CellOverlayMath.Rect(300f, bandTop(1), 2100f, bandBottom(1)),
            pageToDecoded = 1f, decodedToCanvas = containScale, originX = 0f, originY = oy
        )
        // Where does the naive box actually point, in page rows?
        val pageY = (naive.top - oy) / (containScale * pageToDecoded)
        val naiveRow = ((pageY - tableTop) / rowPitch) + 1

        assertTrue("naive projection should drift (row $naiveRow)", naiveRow > 1.5f)
        assertTrue(
            "the correct projection stays on row 1",
            kotlin.math.abs(
                (((intended.top - oy) / (containScale * pageToDecoded)) - tableTop) / rowPitch + 1 - 1f
            ) < 0.01f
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
