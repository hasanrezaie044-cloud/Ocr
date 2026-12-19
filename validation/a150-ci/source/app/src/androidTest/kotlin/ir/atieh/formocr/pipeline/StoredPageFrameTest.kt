package ir.atieh.formocr.pipeline

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import ir.atieh.formocr.ui.CellOverlayMath
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class StoredPageFrameTest {
    @Test fun storedJpegRetainsGeometryDimensionsAfterViewerDecode() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        // Device record 82: OCR frame 1754x2469; viewer width 1600.
        val page = Gray.of(1754, 2469)
        for (y in 404..448) for (x in 128..1625) page[x, y] = 0
        val file = ImageLoader.saveJpeg(context, page, "frame_test_${System.nanoTime()}.jpg")
        try {
            val loaded = ImageLoader.fromStoredPage(file, 1600)!!
            assertEquals(1754, loaded.originalWidth)
            assertEquals(2469, loaded.originalHeight)
            assertTrue(loaded.gray.w <= 1600)
            val scale = CellOverlayMath.pageToDecodedScale(loaded.originalWidth, loaded.gray.w)
            val band = CellOverlayMath.project(CellOverlayMath.Rect(128f, 404f, 1625f, 448f), scale, 1f, 0f, 0f)
            assertTrue(band.right < loaded.gray.w)
            // The projected marker must lie in the decoded black stripe, not the following row.
            val cx = ((band.left + band.right) / 2).toInt()
            val cy = ((band.top + band.bottom) / 2).toInt()
            assertTrue(loaded.gray[cx, cy] < 40)
        } finally { file.delete() }
    }
}
