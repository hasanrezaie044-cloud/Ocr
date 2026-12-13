package ir.atieh.formocr.pipeline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The two halves of the fix for hallucinated cells: the crop is enlarged before
 * the recogniser sees it, and a reading the recogniser itself is unsure about is
 * thrown away instead of exported.
 *
 * A real scan is the reason both exist — 14 px of print in a 35 px row produced
 * "S md" and "صل ا فا امرد" on cells the model had nothing to read in.
 */
class TextReaderConfidenceTest {

    /** A line reader with a scripted answer, so the gate can be tested without a model. */
    private class FakeReader(private val answer: LineReader.Scored?) : LineReader {
        var seenHeight = -1
        override val available: Boolean get() = true
        override val label: String get() = "fake"
        override fun readLine(cell: Gray): String? = answer?.text
        override fun readScored(cell: Gray): LineReader.Scored? {
            seenHeight = cell.h
            return answer
        }
    }

    /**
     * Three upright strokes, the shape of "۱۱۱".
     *
     * A solid block is not usable here: `CellPreparer.hasMeaningfulInk` filters
     * out components that look like rule residue or a placeholder dot, and the
     * test would then measure the guard instead of the gate.
     */
    private fun inked(w: Int = 160, h: Int = 35): Gray {
        val g = Gray.of(w, h, fill = 255)
        val top = (h * 0.2).toInt()
        val bottom = (h * 0.8).toInt()
        for (bar in 0 until 3) {
            val x0 = w / 4 + bar * (w / 5)
            for (x in x0 until x0 + 5) for (y in top until bottom) g[x, y] = 0
        }
        return g
    }

    private fun read(reader: LineReader, cell: Gray = inked()): TextReader.Result =
        TextReader(engine = null, paddle = reader).read(cell, TableColumn.generic(1), 0, emptyList())

    @Test
    fun `a low confidence reading is preserved for review not silently discarded`() {
        val r = read(FakeReader(LineReader.Scored("صل ا فا امرد", 0.31f)))
        assertEquals("صل ا فا امرد", r.value?.raw)
        assertTrue(!r.blank)
        assertTrue(r.value?.uncertain == true)
        assertTrue(r.value?.note?.contains("Verify OCR candidates") == true)
    }

    @Test
    fun `a confident reading is kept`() {
        val r = read(FakeReader(LineReader.Scored("فولاد", 0.93f)))
        assertEquals("فولاد", r.value?.normalized)
        assertTrue(!r.blank)
    }

    @Test
    fun `both sides of confidence threshold remain visible for review`() {
        assertEquals("اصفهان", read(FakeReader(LineReader.Scored("اصفهان", 0.60f))).value?.normalized)
        assertEquals("اصفهان", read(FakeReader(LineReader.Scored("اصفهان", 0.59f))).value?.normalized)
    }

    @Test
    fun `an unscored reading is kept rather than deleted`() {
        // "not reported" is not "unsure": a user-trained reader that does not
        // score yet must not silently empty the table.
        val r = read(FakeReader(LineReader.Scored("فولاد", null)))
        assertEquals("فولاد", r.value?.normalized)
    }

    @Test
    fun `the recogniser is handed an enlarged crop`() {
        val reader = FakeReader(LineReader.Scored("فولاد", 0.9f))
        read(reader, inked(h = 35))
        assertTrue("a 35 px row must arrive at >= 48 px, saw ${reader.seenHeight}", reader.seenHeight >= 48)
    }

    @Test
    fun `a blank cell is never sent to the recogniser`() {
        val reader = FakeReader(LineReader.Scored("S md", 0.9f))
        val r = read(reader, Gray.of(160, 35, fill = 255))
        assertNull(r.value)
        assertTrue(r.blank)
        assertEquals("the engine was never called", -1, reader.seenHeight)
    }
}
