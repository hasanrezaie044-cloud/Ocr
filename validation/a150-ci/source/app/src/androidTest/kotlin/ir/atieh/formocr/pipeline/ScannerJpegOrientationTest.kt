package ir.atieh.formocr.pipeline

import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import android.content.Context
import java.io.File
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Asymmetric JPEG with four corner markers: no crop, stretch or double rotation. */
@RunWith(AndroidJUnit4::class)
class ScannerJpegOrientationTest {
    @Test fun allEightExifOrientationsPreserveFullFrameAndCornerIdentity() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val colors = intArrayOf(Color.RED, Color.GREEN, Color.BLUE, Color.YELLOW)
        val cases = listOf(
            intArrayOf(0, 1, 2, 3), intArrayOf(1, 0, 3, 2),
            intArrayOf(2, 3, 0, 1), intArrayOf(3, 2, 1, 0),
            intArrayOf(0, 3, 2, 1), intArrayOf(3, 0, 1, 2),
            intArrayOf(2, 1, 0, 3), intArrayOf(1, 2, 3, 0)
        )
        for (orientation in 1..8) {
            val file = File.createTempFile("capture_orientation_", ".jpg", context.cacheDir)
            val raw = Bitmap.createBitmap(80, 120, Bitmap.Config.ARGB_8888)
            try {
                for (y in 0 until 120) for (x in 0 until 80) {
                    val index = if (y < 60) { if (x < 40) 0 else 1 } else { if (x < 40) 3 else 2 }
                    raw.setPixel(x, y, colors[index])
                }
                file.outputStream().use { assertTrue(raw.compress(Bitmap.CompressFormat.JPEG, 100, it)) }
                ExifInterface(file).apply {
                    setAttribute(ExifInterface.TAG_ORIENTATION, orientation.toString())
                    saveAttributes()
                }
                val actual = loadScannerBitmap(context, Uri.fromFile(file))
                try {
                    assertEquals("width, EXIF=$orientation", if (orientation >= 5) 120 else 80, actual.width)
                    assertEquals("height, EXIF=$orientation", if (orientation >= 5) 80 else 120, actual.height)
                    val positions = listOf(5 to 5, actual.width - 6 to 5,
                        actual.width - 6 to actual.height - 6, 5 to actual.height - 6)
                    positions.forEachIndexed { i, (x, y) ->
                        val value = actual.getPixel(x, y)
                        val expected = colors[cases[orientation - 1][i]]
                        assertTrue("corner=$i, EXIF=$orientation",
                            kotlin.math.abs(Color.red(value) - Color.red(expected)) < 20 &&
                            kotlin.math.abs(Color.green(value) - Color.green(expected)) < 20 &&
                            kotlin.math.abs(Color.blue(value) - Color.blue(expected)) < 20)
                    }
                } finally { actual.recycle() }
            } finally { raw.recycle(); file.delete() }
        }
    }
}
