package ir.atieh.formocr.pipeline

import android.graphics.Bitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ScannerBitmapTest {
    @Test
    fun correctedScannerPageIsNotCroppedOrWarpedAgain() {
        val bitmap = Bitmap.createBitmap(600, 800, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(android.graphics.Color.WHITE)
        try {
            val result = ScanPipeline.run(bitmap)
            assertEquals(PageLocator.Source.DOCUMENT_SCANNER, result.quadSource)
            assertNull(result.quad)
            assertFalse(result.clipped)
            assertEquals(600, result.rectified.w)
            assertEquals(800, result.rectified.h)
            assertEquals(255, result.rectified.data[0].toInt() and 255)
            assertFalse(bitmap.isRecycled)
        } finally {
            bitmap.recycle()
        }
    }
}
