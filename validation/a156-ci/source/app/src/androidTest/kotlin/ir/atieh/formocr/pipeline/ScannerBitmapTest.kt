package ir.atieh.formocr.pipeline

import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ScannerBitmapTest {
    @Test
    fun rawScannerPhotoUsesExistingPagePipelineRatherThanAlreadyRectifiedShortcut() {
        val bitmap = Bitmap.createBitmap(600, 800, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.WHITE)
        try {
            val expected = ScanPipeline.run(Gray.of(600, 800).apply { data.fill(255.toByte()) })
            val actual = kotlinx.coroutines.runBlocking { ScanPipeline.run(bitmap) }
            assertEquals(expected.quadSource, actual.quadSource)
            assertEquals(expected.clipped, actual.clipped)
            assertEquals(expected.rectified.w, actual.rectified.w)
            assertEquals(expected.rectified.h, actual.rectified.h)
            assertArrayEquals(expected.rectified.data, actual.rectified.data)
            assertArrayEquals(expected.ocr.data, actual.ocr.data)
            assertFalse(bitmap.isRecycled)
        } finally {
            bitmap.recycle()
        }
    }
}
