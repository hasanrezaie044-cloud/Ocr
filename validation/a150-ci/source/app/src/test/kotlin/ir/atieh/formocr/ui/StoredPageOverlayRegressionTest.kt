package ir.atieh.formocr.ui

import org.junit.Assert.*
import org.junit.Test

class StoredPageOverlayRegressionTest {
    @Test fun deviceRecord82FirstAndLastRowsStayOnTheirImage() {
        val scale = CellOverlayMath.pageToDecodedScale(1754, 1600)
        val canvasScale = 312f / 1600
        for ((top, bottom) in listOf(404f to 448f, 452f to 495f, 499f to 543f, 2250f to 2297f)) {
            val rect = CellOverlayMath.Rect(128f, top, 1625f, bottom)
            val projected = CellOverlayMath.project(rect, scale, canvasScale, 206f, 580f)
            assertEquals(580f + top * 312f / 1754, projected.top, .001f)
            assertEquals(206f + 1625 * 312f / 1754, projected.right, .001f)
            assertTrue(projected.right < 206f + 312f)
        }
    }
}
