package com.zynksoftware.documentscanner

import com.zynksoftware.documentscanner.common.utils.PreviewCaptureDiagnostics as Diagnostics
import org.junit.Assert.*
import org.junit.Test

class PreviewCaptureDiagnosticsTest {
    private fun sample(time:Long)=Diagnostics.Sample(listOf(0f to 0f,1f to 0f,1f to 1f,0f to 1f),2,2,90,time)
    @Test fun freezesFreshSampleAndConsumesOnlyOnce() {
        Diagnostics.record(sample(1000)); Diagnostics.freeze(1500)
        assertEquals(90,Diagnostics.consume()!!.rotation)
        assertNull(Diagnostics.consume())
    }
    @Test fun staleOrFutureSampleIsNeverCompared() {
        Diagnostics.record(sample(1000)); Diagnostics.freeze(4000); assertNull(Diagnostics.consume())
        Diagnostics.record(sample(5000)); Diagnostics.freeze(4000); assertNull(Diagnostics.consume())
    }
    @Test fun guidanceDoesNotTellNearlyFullPaperToMoveCloser() {
        assertTrue(Diagnostics.guidance(.99,.71).contains("دورتر"))
        assertTrue(Diagnostics.guidance(.4,.71).contains("نزدیک‌تر"))
        assertTrue(Diagnostics.guidance(.7,1.41).contains("آماده"))
    }
}
