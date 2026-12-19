package ir.atieh.formocr.pipeline

import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Native contour integration: run on Android, not plain JVM CI. */
@RunWith(AndroidJUnit4::class)
class CapturePaperCornersTest {
    @Test fun lowSaturationPaperIsFoundOnBrightColoredBackgroundAtTwoSizes() {
        for(width in listOf(140,220)) {
            val bitmap=Bitmap.createBitmap(400,500,Bitmap.Config.ARGB_8888)
            try {
                bitmap.eraseColor(Color.rgb(240,200,160))
                for(y in 80 until 80+(width*1.414).toInt()) for(x in 80 until 80+width)
                    bitmap.setPixel(x,y,Color.rgb(245,245,245))
                val q=CapturePaperCorners.saturation(bitmap)
                assertNotNull(q)
                assertEquals(80f,q!!.x[0],8f)
                assertEquals((80+width).toFloat(),q.x[1],8f)
            } finally { bitmap.recycle() }
        }
    }
    @Test fun wholeWhiteFrameIsNotInventedAsAFourCornerSheet() {
        assertNull(CapturePaperCorners.fromMask(Gray.of(400,500)))
    }
}
