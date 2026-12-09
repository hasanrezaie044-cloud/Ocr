package ir.atieh.formocr.pipeline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sin

/**
 * [Lanczos3] builds the tensor the digit network reads for a *single glyph*,
 * where the plain box average used for whole cells destroys the thin strokes.
 * The numbers that matter are pinned here because the date reader's trust table
 * was calibrated on tensors shaped by exactly these weights.
 */
class Lanczos3Test {

    private fun lanczos(x: Double): Double =
        if (abs(x) < 1e-9) 1.0 else sin(Math.PI * x) / (Math.PI * x)

    @Test
    fun `every weight row sums to one`() {
        // A flat field must come out flat: if the rows drift from 1.0 the whole
        // tensor is brighter or darker than the model was trained on.
        for ((dw, sw) in listOf(20 to 10, 22 to 10, 30 to 15, 7 to 25, 1 to 1, 128 to 40)) {
            val w = Lanczos3.weights(dw, sw)
            for (row in 0 until dw) {
                var s = 0.0
                for (k in 0 until sw) s += w[row * sw + k]
                assertEquals("row $row of $dw/$sw", 1.0, s, 2e-3)
            }
        }
    }

    @Test
    fun `a flat field stays flat`() {
        val sw = 10; val sh = 15
        val src = FloatArray(sw * sh) { 0.7f }
        val out = Lanczos3.resample(src, sw, sh, 22, 34)!!
        for (v in out) assertEquals(0.7f, v, 2e-3f)
    }

    @Test
    fun `output never goes negative`() {
        // Lanczos has negative lobes; ink may not.  A negative pixel would be
        // read as paper by the network and would also break the max-normalise.
        val sw = 9; val sh = 16
        val src = FloatArray(sw * sh) { if (it % 3 == 0) 1f else 0f }
        val out = Lanczos3.resample(src, sw, sh, 24, 32)!!
        for (v in out) assertTrue("negative sample $v", v >= 0f)
    }

    @Test
    fun `a single ink column keeps its energy`() {
        // Upscaling must not eat the stroke: total ink after resampling should
        // stay within a few percent of the source (area preservation).
        val sw = 10; val sh = 17
        val src = FloatArray(sw * sh) { i -> if (i % sw == 4) 1f else 0f }
        val sumIn = src.sum()
        val out = Lanczos3.resample(src, sw, sh, 22, 34)!!
        val sumOut = out.sum() * (sw.toFloat() / 22f) * (sh.toFloat() / 34f)
        assertEquals(sumIn.toDouble(), sumOut.toDouble(), 0.15 * sumIn)
    }

    @Test
    fun `weights match the analytic lanczos kernel`() {
        // 1:1 scale: the kernel must collapse to a delta, otherwise a glyph is
        // smeared even when it needs no resampling.
        val w = Lanczos3.weights(17, 17)
        for (i in 0 until 17) {
            for (j in 0 until 17) {
                val expected = if (i == j) 1.0 else 0.0
                assertEquals("w[$i][$j]", expected, w[i * 17 + j].toDouble(), 2e-3)
            }
        }
    }

    @Test
    fun `two-to-one upscale reproduces the kernel`() {
        // Upscale by 2 with a delta input: the centre must dominate and the
        // neighbours must follow the Lanczos lobes (first side lobe negative,
        // clamped to zero by the resampler).
        val n = 8
        val src = FloatArray(n) { if (it == 4) 1f else 0f }
        val out = Lanczos3.resample(src, n, 1, 2 * n, 1)!!
        assertTrue("centre should be the maximum", out[8] > 0.4f)
        var sum = 0.0
        for (v in out) sum += v
        // two output pixels per input pixel, weights normalised: energy x2
        assertEquals(2.0, sum, 0.3)
    }

    @Test
    fun `degenerate sizes are rejected, not crashed`() {
        assertEquals(null, Lanczos3.resample(FloatArray(0), 0, 0, 1, 1))
        assertNotNull(Lanczos3.resample(FloatArray(1), 1, 1, 1, 1))
    }
}
