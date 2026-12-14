package com.zynksoftware.documentscanner.ui.components.scansurface

import org.junit.Assert.*
import org.junit.Test

class PreviewFrameRateTest {
    @Test fun thirtyFpsDoesNotRequestLowerResolution() {
        val monitor = PreviewFrameRate()
        val readings = (0..180).mapNotNull { monitor.sample(1_000_000_000L + it*33_333_334L) }
        assertTrue(readings.size >= 2)
        readings.forEach { assertEquals(30.0, it.fps, .1); assertFalse(it.sustainedLow) }
    }
    @Test fun onlySustainedLowCaptureCadenceRequestsFallback() {
        val monitor = PreviewFrameRate()
        val readings = (0..40).mapNotNull { monitor.sample(1_000_000_000L + it*100_000_000L) }
        assertEquals(2, readings.size)
        assertFalse(readings[0].sustainedLow)
        assertTrue(readings[1].sustainedLow)
        assertEquals(10.0, readings[1].fps, .01)
    }
    @Test fun duplicateCaptureTimestampsDoNotInflateFps() {
        val monitor = PreviewFrameRate()
        var reading: PreviewFrameRate.Reading? = null
        for(i in 0..20) {
            val timestamp = 1_000_000_000L + i*100_000_000L
            monitor.sample(timestamp)?.let { reading = it }
            assertNull(monitor.sample(timestamp))
            assertNull(monitor.sample(timestamp-1))
        }
        assertEquals(10.0, reading!!.fps, .01)
    }
    @Test fun resetDropsOldSessionAndItsLowFpsHistory() {
        val monitor = PreviewFrameRate()
        for(i in 0..40) monitor.sample(1_000_000_000L+i*100_000_000L)
        monitor.reset()
        val readings = (0..20).mapNotNull { monitor.sample(1_000_000_000L+it*100_000_000L) }
        assertEquals(1, readings.size)
        assertFalse(readings.first().sustainedLow)
    }
}
