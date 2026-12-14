package ir.atieh.formocr.ui

import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import ir.atieh.formocr.FormOcrApp
import ir.atieh.formocr.data.Record
import ir.atieh.formocr.pipeline.Gray
import ir.atieh.formocr.pipeline.ImageLoader
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class SavedScanReviewTest {
    @Test
    fun permanentJpegReopensIntoImageTabState() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val app = instrumentation.targetContext.applicationContext as FormOcrApp
        val page = Gray.of(320, 480).apply { data.fill(200.toByte()) }
        val file = ImageLoader.saveJpeg(app, page, "review_test_${System.nanoTime()}.jpg")
        val dao = app.database.formDao()
        val id = dao.save(Record(capturedAt = System.currentTimeMillis(), imagePath = file.name), emptyList())
        val store = ViewModelStore()
        lateinit var vm: AppViewModel
        try {
            assertEquals(File(app.filesDir, "pages").canonicalPath, file.parentFile!!.canonicalPath)
            assertTrue(file.length() > 0L)
            val decoded = ImageLoader.fromFile(file)
            assertNotNull(decoded)
            assertEquals(320, decoded!!.originalWidth)
            instrumentation.runOnMainSync {
                vm = AppViewModel(app)
                store.put("review-test", vm)
                vm.open(id)
            }
            withTimeout(15_000) { vm.displayImage.filterNotNull().first() }
            instrumentation.runOnMainSync {
                assertNotNull(vm.openImage.value)
                assertEquals(decoded.gray.w, vm.openImage.value!!.w)
                assertEquals(decoded.gray.h, vm.openImage.value!!.h)
                assertEquals(
                    CellOverlayMath.pageToDecodedScale(decoded.originalWidth, decoded.gray.w),
                    vm.openImageScale.value, 0.0001f
                )
                vm.closeDocument()
                assertEquals(null, vm.openImage.value)
                vm.open(id)
            }
            withTimeout(15_000) { vm.displayImage.filterNotNull().first() }
            assertNotNull(vm.openImage.value)
        } finally {
            instrumentation.runOnMainSync { store.clear() }
            dao.deleteRecord(id)
            file.delete()
        }
    }
    @Test fun downscaledPageKeepsFileDimensionsForExactRowAndLabCoordinates() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val page = Gray.of(1000, 1400, 200)
        val file = ImageLoader.saveJpeg(context, page, "coordinate_test_${System.nanoTime()}.jpg")
        try {
            val loaded = ImageLoader.fromFile(file, targetWidth = 500)!!
            assertEquals(1000, loaded.originalWidth)
            assertEquals(1400, loaded.originalHeight)
            assertEquals(500, loaded.gray.w)
            assertEquals(700, loaded.gray.h)
            assertEquals(.5f, CellOverlayMath.pageToDecodedScale(loaded.originalWidth, loaded.gray.w), .0001f)
            assertEquals(file.canonicalFile,
                ir.atieh.formocr.pipeline.SavedPageFiles.resolve(context.filesDir, file.name))
        } finally { file.delete() }
    }
}
