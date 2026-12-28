package ir.atieh.formocr.research

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.DataInputStream
import kotlin.math.abs
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Must actually run on arm64 Android before claiming native feature parity. */
@RunWith(AndroidJUnit4::class)
class BinaryDateOpenCvParityTest {
    @Test fun androidOpenCvMatchesFrozenPythonFramesFeaturesAndMargins() {
        val assets = InstrumentationRegistry.getInstrumentation().context.assets
        val model = assets.open("date-research/research-model.d23s").use { BinaryDateSvm.read(it) }
        val extractor = AndroidBinaryGlyphFeatures()
        DataInputStream(assets.open("date-research/parity.drp").buffered()).use { data ->
            assertEquals(0x44525031, data.readInt())
            assertEquals(1, data.readInt())
            val count = data.readInt()
            assertEquals("Frozen fixture count changed; regenerate and review", 127, count)
            repeat(count) { index ->
                val width = data.readInt()
                val height = data.readInt()
                require(width in 1..4096 && height in 1..4096)
                val pixels = ByteArray(width * height).also { data.readFully(it) }
                val hasInk = data.readBoolean()
                val preserved = pixels.copyOf()
                val actual = extractor.extract(width, height, pixels)
                assertArrayEquals("Input mutated: case $index", preserved, pixels)
                if (!hasInk) {
                    assertNull("Blank case $index", actual)
                } else {
                    val frame = ByteArray(1024).also { data.readFully(it) }
                    val features = FloatArray(BinaryDateSvm.FEATURES) { data.readFloat() }
                    val expectedMargin = data.readDouble()
                    assertNotNull("Missing ink: case $index", actual)
                    val extracted = requireNotNull(actual)
                    assertArrayEquals("Native resize/frame mismatch: case $index", frame, extracted.frame)
                    assertArrayEquals("Native HOG mismatch: case $index", features, extracted.hog, 1e-4f)
                    val prediction = model.predict(extracted.hog)
                    assertEquals("SVM margin: case $index", expectedMargin, prediction.margin, 1e-4)
                    assertEquals("Class: case $index", if (expectedMargin > 0) '3' else '2', prediction.digit)
                    assertEquals("Experimental acceptance: case $index", abs(expectedMargin) >= 0.15, prediction.accepted(0.15))
                }
            }
            assertEquals("Trailing fixture bytes", -1, data.read())
        }
    }
}
