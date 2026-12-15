package ir.atieh.formocr.pipeline

import org.junit.Assert.*
import org.junit.Test

class CaptureAcceptanceTest {
    @Test fun failedCameraWarpNeverBecomesScan() {
        assertTrue(CaptureAcceptance.needsReview(true, false, false))
        assertTrue(CaptureAcceptance.needsReview(true, false, true))
    }
    @Test fun clippedCameraNeedsExplicitReviewEvenIfWarpSucceeded() {
        assertTrue(CaptureAcceptance.needsReview(true, true, true))
    }
    @Test fun validUnclippedCameraRemainsAutomatic() {
        assertFalse(CaptureAcceptance.needsReview(true, true, false))
    }
    @Test fun galleryPolicyIsNotChanged() {
        assertFalse(CaptureAcceptance.needsReview(false, false, false))
        assertFalse(CaptureAcceptance.needsReview(false, true, true))
    }
}
