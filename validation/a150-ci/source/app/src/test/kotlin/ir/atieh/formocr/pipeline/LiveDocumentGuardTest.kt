package ir.atieh.formocr.pipeline

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveDocumentGuardTest {
    private fun quad(left: Float, top: Float, right: Float, bottom: Float) =
        DocumentDetector.Quad(floatArrayOf(left, right, right, left), floatArrayOf(top, top, bottom, bottom))

    @Test fun acceptsFullyVisiblePage() {
        assertTrue(LiveDocumentGuard.isVisible(quad(300f, 100f, 700f, 900f), 1000, 1000, 500, 1000))
    }
    @Test fun rejectsSensorEdgeAndPreviewCrop() {
        assertFalse(LiveDocumentGuard.isVisible(quad(300f, 100f, 700f, 997f), 1000, 1000, 500, 1000))
        assertFalse(LiveDocumentGuard.isVisible(quad(100f, 100f, 700f, 900f), 1000, 1000, 500, 1000))
    }
    @Test fun rejectsBeforePreviewLayout() {
        assertFalse(LiveDocumentGuard.isVisible(quad(300f, 100f, 700f, 900f), 1000, 1000, 0, 0))
    }
}
