package com.zynksoftware.documentscanner

import com.zynksoftware.documentscanner.common.utils.CaptureBrightness
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CaptureBrightnessTest {
    @Test fun whiteCaptureIsRejected() {
        val mean = CaptureBrightness.meanLuminance(IntArray(64) { -1 })
        assertEquals(255.0, mean, 0.001)
        assertFalse(CaptureBrightness.isAcceptable(mean))
        assertFalse(CaptureBrightness.isAcceptable(246.0))
    }

    @Test fun blackCaptureIsRejected() {
        val mean = CaptureBrightness.meanLuminance(IntArray(64) { 0xff000000.toInt() })
        assertEquals(0.0, mean, 0.001)
        assertFalse(CaptureBrightness.isAcceptable(mean))
    }

    @Test fun thresholdBoundariesMatchRequestedPolicy() {
        assertFalse(CaptureBrightness.isAcceptable(9.99))
        assertTrue(CaptureBrightness.isAcceptable(10.0))
        assertTrue(CaptureBrightness.isAcceptable(240.0))
        assertFalse(CaptureBrightness.isAcceptable(240.01))
    }

    @Test fun mixedDocumentBrightnessIsAccepted() {
        val mean = CaptureBrightness.meanLuminance(intArrayOf(-1, 0xff000000.toInt()))
        assertEquals(127.5, mean, 0.001)
        assertTrue(CaptureBrightness.isAcceptable(mean))
    }

    @Test fun invalidMeasurementsAreRejected() {
        assertFalse(CaptureBrightness.isAcceptable(Double.NaN))
        assertFalse(CaptureBrightness.isAcceptable(Double.POSITIVE_INFINITY))
        assertFalse(CaptureBrightness.isAcceptable(Double.NEGATIVE_INFINITY))
    }

    @Test fun channelWeightsFollowLuminanceNotSimpleAverage() {
        assertEquals(76.245, CaptureBrightness.meanLuminance(intArrayOf(0xffff0000.toInt())), 0.001)
    }
}
