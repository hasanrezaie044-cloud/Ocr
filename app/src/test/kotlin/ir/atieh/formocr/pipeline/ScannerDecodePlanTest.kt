package ir.atieh.formocr.pipeline

import org.junit.Assert.*
import org.junit.Test

class ScannerDecodePlanTest {
    private val mb = 1024L * 1024
    @Test fun samsung4kKeeps3200InsteadOfHalvingTo1920() {
        val p = ScannerDecodePlan.compute(3840, 2160, 512 * mb)
        assertEquals(1, p.sample)
        assertEquals(3200, p.width)
        assertEquals(1800, p.height)
        assertTrue(p.peakBytes <= 512 * mb / 3)
    }
    @Test fun fullHdIsNeverEnlarged() {
        val p = ScannerDecodePlan.compute(1920, 1080, 512 * mb)
        assertEquals(1, p.sample)
        assertEquals(1920, p.width)
        assertEquals(1080, p.height)
    }
    @Test fun portraitHasSamePixelBudget() {
        val p = ScannerDecodePlan.compute(2160, 3840, 512 * mb)
        assertEquals(1800, p.width)
        assertEquals(3200, p.height)
    }
    @Test fun lowHeapStillBoundsDecodeAndDoesNotUpscale() {
        val p = ScannerDecodePlan.compute(3840, 2160, 128 * mb)
        assertEquals(2, p.sample)
        assertEquals(1920, p.width)
        assertEquals(1080, p.height)
        assertTrue(p.peakBytes <= 128 * mb / 3)
    }
    @Test fun largeSensorUsesBoundedSubsample() {
        val p = ScannerDecodePlan.compute(12000, 9000, 512 * mb)
        assertTrue(p.sample >= 4)
        assertTrue(p.width <= 3200)
        assertTrue(p.peakBytes <= 512 * mb / 3)
        assertEquals(4.0 / 3, p.width.toDouble() / p.height, .002)
    }
    @Test(expected = IllegalArgumentException::class) fun invalidDimensionsRejected() {
        ScannerDecodePlan.compute(0, 2160, 512 * mb)
    }
}
