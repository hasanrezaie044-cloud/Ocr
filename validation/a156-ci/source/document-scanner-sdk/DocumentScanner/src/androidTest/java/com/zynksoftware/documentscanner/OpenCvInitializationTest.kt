package com.zynksoftware.documentscanner

import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.zynksoftware.documentscanner.common.extensions.toBitmap
import com.zynksoftware.documentscanner.common.extensions.toMat
import com.zynksoftware.documentscanner.ui.DocumentScanner
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** Requires an arm64 device/emulator with the packaged OpenCV native runtime. */
@RunWith(AndroidJUnit4::class)
class OpenCvInitializationTest {
    @Test
    fun scannerInitializationAllowsBitmapMatRoundTripWithoutBlackOutput() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        // Exercise the same initialization entry point used before scanner startup.
        DocumentScanner.init(context)
        val source = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)
        source.eraseColor(Color.WHITE)
        source.setPixel(16, 16, Color.RED)
        val mat = source.toMat()
        try {
            val result = mat.toBitmap()
            try {
                assertEquals(Bitmap.Config.ARGB_8888, result.config)
                assertTrue(result.isMutable)
                assertEquals(Color.WHITE, result.getPixel(0, 0))
                assertEquals(Color.RED, result.getPixel(16, 16))
            } finally {
                result.recycle()
            }
        } finally {
            mat.release()
            source.recycle()
        }
    }
}
