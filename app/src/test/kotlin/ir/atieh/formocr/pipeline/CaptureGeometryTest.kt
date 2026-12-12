package ir.atieh.formocr.pipeline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import kotlin.math.abs

/**
 * The analysis-frame → still-capture mapping.
 *
 * The device log is the specification here: analysis frames arrive at 1088×1088
 * while the still is 4080×3060.  Before this existed the mapping returned null
 * whenever the two aspect ratios differed, which on that phone was *always*, so a
 * preview that had locked onto the sheet never told the capture anything — and a
 * capture whose own detection failed then fell back to cropping the bright blob.
 */
class CaptureGeometryTest {

    private val frameW = 1088
    private val frameH = 1088
    private val captureW = 4080
    private val captureH = 3060

    @Test
    fun aSquareAnalysisFrameMapsToTheMiddleOfA43Capture() {
        val qx = floatArrayOf(0f, 1087f, 1087f, 0f)
        val qy = floatArrayOf(0f, 0f, 1087f, 1087f)
        val mapped = CaptureGeometry.mapFrameQuad(qx, qy, frameW, frameH, captureW, captureH)
        assertNotNull(mapped)
        val (quad, model) = mapped!!
        // The analysis frame covers the full height and the middle 3060 px of
        // the 4080 px capture: a 510 px band is cropped from each side.
        assertEquals(CaptureGeometry.Model.CENTRE_CROP, model.model)
        val k = 3060.0 / 1088.0
        assertEquals(510.0, quad.x[0].toDouble(), 1.5)
        assertEquals(510.0 + 1087.0 * k, quad.x[1].toDouble(), 1.5)
        assertEquals(0.0, quad.y[0].toDouble(), 1.5)
        assertEquals(1087.0 * k, quad.y[2].toDouble(), 1.5)
        // Aspect ratio is preserved by the mapping, which is the property that
        // matters: a square in the analysis frame must not become a rectangle.
        val analysisW = qx[1] - qx[0]
        val analysisH = qy[3] - qy[0]
        val captureQw = quad.x[1] - quad.x[0]
        val captureQh = quad.y[3] - quad.y[0]
        assertEquals(
            (analysisW / analysisH).toDouble(),
            (captureQw / captureQh).toDouble(),
            0.02
        )
    }

    @Test
    fun matchingAspectRatiosUseThePlainScale() {
        val qx = floatArrayOf(10f, 630f, 630f, 10f)
        val qy = floatArrayOf(10f, 10f, 470f, 470f)
        val mapped = CaptureGeometry.mapFrameQuad(qx, qy, 640, 480, 4080, 3060)
        assertNotNull(mapped)
        val (quad, model) = mapped!!
        assertEquals(CaptureGeometry.Model.SAME_FIELD, model.model)
        assertEquals(4080.0 / 640.0 * 10, quad.x[0].toDouble(), 1.0)
        assertEquals(3060.0 / 480.0 * 470, quad.y[3].toDouble(), 1.0)
    }

    @Test
    fun aWideAnalysisFrameIsCroppedAtTheTopAndBottomOfTheCapture() {
        // 16:9 analysis on a 4:3 still: the middle band is used.
        val qx = floatArrayOf(0f, 1279f, 1279f, 0f)
        val qy = floatArrayOf(0f, 0f, 719f, 719f)
        val mapped = CaptureGeometry.mapFrameQuad(qx, qy, 1280, 720, 4080, 3060)
        val (quad, model) = mapped!!
        assertEquals(CaptureGeometry.Model.CENTRE_CROP_HEIGHT, model.model)
        // full height at that width = 4080 / (1280/720) = 2295; centred in 3060
        assertEquals((3060 - 2295) / 2.0, quad.y[0].toDouble(), 2.0)
        assertEquals(0.0, quad.x[0].toDouble(), 1.0)
    }

    @Test
    fun degenerateInputIsRefusedRatherThanGuessed() {
        assertEquals(null, CaptureGeometry.mapFrameQuad(floatArrayOf(0f, 1f, 2f), floatArrayOf(0f, 1f, 2f), 100, 100, 200, 200))
        assertEquals(null, CaptureGeometry.mapFrameQuad(floatArrayOf(0f, 1f, 2f, 3f), floatArrayOf(0f, 1f, 2f, 3f), 0, 100, 200, 200))
        assertEquals(null, CaptureGeometry.mapFrameQuad(floatArrayOf(0f, 1f, 2f, 3f), floatArrayOf(0f, 1f, 2f, 3f), 100, 100, 0, 200))
    }

    @Test
    fun theEventLogLineCarriesBothAspectRatios() {
        val line = CaptureGeometry.describe(frameW, frameH, captureW, captureH)
        assertNotNull(line)
        org.junit.Assert.assertTrue(line.contains("1088"))
        org.junit.Assert.assertTrue(line.contains("4080"))
        assert(abs(1.0 - (captureW.toDouble() / captureH)) > 0.01)
    }
}
