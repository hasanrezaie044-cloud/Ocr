package ir.atieh.formocr.pipeline

import kotlin.math.ln
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class CtcDecoderTest {

    @Test
    fun `prefix beam can prefer a sequence over framewise argmax`() {
        val probabilities = arrayOf(
            floatArrayOf(0.337f, 0.328f, 0.335f),
            floatArrayOf(0.154f, 0.048f, 0.799f),
            floatArrayOf(0.306f, 0.677f, 0.017f),
            floatArrayOf(0.474f, 0.032f, 0.494f)
        )
        val frames = probabilities.map { row ->
            FloatArray(DigitRecognizer.N_CLASSES) { index ->
                if (index < row.size) ln(row[index]) else -20f
            }
        }.toTypedArray()

        val decoded = CtcDecoder.prefixBeam(frames)

        assertNotNull(decoded)
        assertEquals("۱۰", decoded!!.text)
        assertEquals(decoded.text.length, decoded.perCharConfidence.size)
    }

    @Test
    fun `prefix beam retains repeated digits separated by blank frames`() {
        val frames = intArrayOf(1, 0, 1, 0, 1).map { preferred ->
            FloatArray(DigitRecognizer.N_CLASSES) { if (it == preferred) 8f else -8f }
        }.toTypedArray()

        assertEquals("۰۰۰", CtcDecoder.prefixBeam(frames)!!.text)
    }

    @Test
    fun `prefix beam refuses an all-blank cell`() {
        val frames = Array(4) {
            FloatArray(DigitRecognizer.N_CLASSES) { if (it == 0) 8f else -8f }
        }

        assertNull(CtcDecoder.prefixBeam(frames))
    }
}
