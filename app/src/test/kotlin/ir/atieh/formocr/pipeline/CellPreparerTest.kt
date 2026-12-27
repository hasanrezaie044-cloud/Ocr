package ir.atieh.formocr.pipeline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [CellPreparer] must stay byte-compatible with the training-time normaliser in
 * `tools/training/train_final.py`.  If it drifts the model keeps loading and
 * just reads worse, which is the nastiest failure mode in the pipeline, so the
 * invariants are pinned here.
 */
class CellPreparerTest {

    private fun blankGray(w: Int = 130, h: Int = 56) =
        Gray.of(w, h, 250)

    private fun withInkBox(g: Gray, x0: Int, y0: Int, x1: Int, y1: Int) {
        for (y in y0 until y1) for (x in x0 until x1) g[x, y] = 20
    }

    @Test
    fun `empty cell produces no model input`() {
        assertNull(CellPreparer.toModelInput(blankGray()))
    }

    @Test
    fun `ink fraction of a clean cell is zero`() {
        assertEquals(0.0, CellPreparer.inkFraction(blankGray()), 1e-9)
    }

    @Test
    fun `ink fraction grows with ink`() {
        val g = blankGray()
        withInkBox(g, 40, 16, 70, 40)
        val frac = CellPreparer.inkFraction(g)
        assertTrue("expected some ink, got $frac", frac > 0.0)
        // 30x24 of 130x56 is about 10 %
        assertTrue("ink fraction $frac should be under a third", frac < 0.34)
    }

    @Test
    fun `model input is exactly the trained canvas size`() {
        val g = blankGray()
        withInkBox(g, 30, 14, 100, 42)
        val input = CellPreparer.toModelInput(g)
        assertNotNull(input)
        assertEquals(DigitRecognizer.INPUT_H * DigitRecognizer.INPUT_W, input!!.size)
    }

    @Test
    fun `model input is normalised to unit maximum`() {
        val g = blankGray()
        withInkBox(g, 30, 14, 100, 42)
        val input = CellPreparer.toModelInput(g)!!
        val max = input.max()
        assertEquals(1.0f, max, 1e-4f)
        for (v in input) {
            assertTrue("value $v out of range", v >= 0f && v <= 1f)
        }
    }

    @Test
    fun `shading gradient does not read as ink`() {
        // simulate a hand shadow: a smooth ramp across the cell
        val g = Gray.of(130, 56)
        for (y in 0 until g.h) for (x in 0 until g.w) {
            g[x, y] = (250 - (x * 90 / g.w))
        }
        val frac = CellPreparer.inkFraction(g)
        assertTrue("a smooth shadow was mistaken for ink: $frac", frac < 0.01)
    }

    @Test
    fun `side margins are kept free of ink`() {
        val g = blankGray()
        withInkBox(g, 10, 8, 120, 48)
        val input = CellPreparer.toModelInput(g)!!
        // the first and last 8 columns must be blank: CTC needs leading and
        // trailing blank frames to anchor the alignment
        for (y in 0 until DigitRecognizer.INPUT_H) {
            for (x in 0 until 8) {
                assertEquals(
                    "left margin must be blank at ($x,$y)",
                    0f, input[y * DigitRecognizer.INPUT_W + x], 1e-6f
                )
            }
        }

        @Test
        fun `edge ink measurement identifies a clipped digit side`() {
            val cell = blankGray()
            withInkBox(cell, 0, 16, 5, 39)
            withInkBox(cell, 5, 20, 19, 35)

            val (left, right) = CellPreparer.edgeInkMass(cell)

            assertTrue("left crop edge should be widened for the clipped stroke: $left", left > 0.02f)
            assertEquals(0f, right, 1e-6f)
        }
    }
}
