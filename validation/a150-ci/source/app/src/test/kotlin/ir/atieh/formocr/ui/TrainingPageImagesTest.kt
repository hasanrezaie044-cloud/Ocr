package ir.atieh.formocr.ui

import java.io.File
import org.junit.Test
import org.junit.Assert.*
import ir.atieh.formocr.data.Cell
import ir.atieh.formocr.pipeline.Gray

class TrainingPageImagesTest {
    private val root = File("/tmp/formocr-pages-test")
    @Test fun filenameUsesSamePagesDirectoryAsScanWriter() {
        assertEquals(File(root, "pages/page_123.jpg"), TrainingPageImages.resolve(root, "page_123.jpg"))
    }
    @Test fun relativeAndAbsoluteHistoryPathsRemainCompatible() {
        val expected = File(root, "pages/page_123.jpg")
        assertEquals(expected, TrainingPageImages.resolve(root, "pages/page_123.jpg"))
        assertEquals(expected, TrainingPageImages.resolve(root, expected.path))
    }
    @Test(expected = IllegalArgumentException::class) fun rejectsEscapingPaths() {
        TrainingPageImages.resolve(root, "../../outside.jpg")
    }
    @Test fun cropUsesDecodedPageScaleNotOriginalCoordinates() {
        val page = Gray(100, 100, ByteArray(10000) { (it % 100).toByte() })
        val cell = Cell(recordId = 1, rowIndex = 0, columnKey = "km", rawText = "12", normalizedText = "12",
            confidence = 1f, uncertain = false, cellLeft = 20, cellTop = 40, cellRight = 60, cellBottom = 80)
        val crop = TrainingPageImages.crop(page, 0.5f, cell)
        assertEquals(20, crop.w)
        assertEquals(20, crop.h)
        assertEquals(10, crop.data[0].toInt())
    }
}
