package ir.atieh.formocr.pipeline

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.zip.ZipFile

@RunWith(AndroidJUnit4::class)
class NumericTraceTest {
    @Test fun oneShotCaptureExportsActualReaderInputWithoutChangingResult() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        NumericTrace.clear(context)
        val page = Gray.of(160, 100)
        val crop = Gray.of(80, 40)
        for (y in 10..29) for (x in 37..42) crop[x,y] = 0
        val recognizer = DigitRecognizer(context)
        val zip = File(context.cacheDir, "trace_test.zip")
        try {
            assertNull(NumericTrace.start(context, page, page))
            NumericTrace.arm(context, true)
            val session = NumericTrace.start(context, page, page)
            assertNotNull(session)
            assertFalse(NumericTrace.armed(context))
            assertNull(NumericTrace.start(context, page, page))
            assertTrue(recognizer.available)
            val reader = NumericReader(recognizer)
            val column = TableColumn.of(Column.KM)
            val rect = CellRect(20f,20f,100f,60f)
            val originalPixels = crop.data.copyOf()
            val ordinary = reader.read(crop, column,1)
            val traced = reader.read(crop,column,1,session!!.observer(1,40,column,rect,crop))
            assertEquals(ordinary, traced)
            assertArrayEquals(originalPixels,crop.data)
            NumericTrace.export(context, Uri.fromFile(zip))
            ZipFile(zip).use { contents ->
                assertNotNull(contents.getEntry("reference.png"))
                assertNotNull(contents.getEntry("prepared.png"))
                val entry = contents.getEntry("cell_1_tensor.f32be")!!
                val expected = CellPreparer.toModelInput(crop)!!
                contents.getInputStream(entry).use { stream ->
                    val data = java.io.DataInputStream(stream)
                    expected.forEach { assertEquals(it, data.readFloat(), 0f) }
                    assertEquals(-1, data.read())
                }
                val metadata = contents.getInputStream(contents.getEntry("cell_1.json")).bufferedReader().use { it.readText() }
                assertTrue(metadata.contains("reader_normalized"))
                assertTrue(metadata.contains("raw_model"))
            }
        } finally { recognizer.close(); zip.delete(); NumericTrace.clear(context) }
    }
}
