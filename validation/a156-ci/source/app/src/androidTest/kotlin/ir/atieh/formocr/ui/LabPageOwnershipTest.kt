package ir.atieh.formocr.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import ir.atieh.formocr.FormOcrApp
import ir.atieh.formocr.pipeline.Gray
import ir.atieh.formocr.pipeline.training.SampleStorage
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Run on device; JVM CI cannot exercise Bitmap recycling or Samsung Camera HAL. */
@RunWith(AndroidJUnit4::class)
class LabPageOwnershipTest {
    @Test fun elevenLoadsRecyclePreviousPreviewAndCloseReleasesLast() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val app = instrumentation.targetContext.applicationContext as FormOcrApp
        val saved = SampleStorage.savePng(app.filesDir, Gray.of(400,580), "lab-ownership-${System.nanoTime()}")
        lateinit var vm: TrainingViewModel
        instrumentation.runOnMainSync { vm = TrainingViewModel(app) }
        var previous: android.graphics.Bitmap? = null
        try {
            repeat(11) {
                val page = vm.loadPageFromFile(saved.path)
                assertNotNull(page)
                previous?.let { assertTrue("old preview recycled", it.isRecycled) }
                assertFalse(page!!.bitmap.isRecycled)
                previous = page.bitmap
            }
            instrumentation.runOnMainSync { vm.releaseLabPage() }
            assertTrue(previous!!.isRecycled)
            instrumentation.runOnMainSync { vm.releaseLabPage() } // idempotent
        } finally {
            instrumentation.runOnMainSync { vm.releaseLabPage() }
            File(app.filesDir, saved.path).delete()
        }
    }
}
