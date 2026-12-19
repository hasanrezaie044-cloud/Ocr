package com.zynksoftware.documentscanner.common.utils

import org.junit.Assert.assertEquals
import org.junit.Test

class StillCaptureSizeTest {
    @Test fun landscapeQualityPreferencesBecomePortraitCaptureTargets() {
        for ((w, h) in listOf(1280 to 720, 1920 to 1080, 3840 to 2160)) {
            val result = StillCaptureSize.portrait(w, h)
            assertEquals(h to w, result)
            assertEquals(w.toLong() * h, result.first.toLong() * result.second)
        }
    }
    @Test fun portraitInputIsNotSwappedAgain() {
        assertEquals(1080 to 1920, StillCaptureSize.portrait(1080, 1920))
    }
    @Test(expected = IllegalArgumentException::class) fun invalidSizeRejected() {
        StillCaptureSize.portrait(0, 1920)
    }
}
