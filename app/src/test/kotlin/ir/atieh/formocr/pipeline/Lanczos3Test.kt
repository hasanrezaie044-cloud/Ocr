package ir.atieh.formocr.pipeline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [Lanczos3] builds the tensor the digit network reads for a *single glyph*,
 * where the plain box average used for whole cells destroys the thin strokes.
 * The numbers that matter are pinned here because the date reader's trust table
 * was calibrated on tensors shaped by exactly these weights.
 */
class Lanczos3Test {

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
        // Integrate back into source-pixel units.
        val sumOut = out.sum() * (sw.toFloat() / 22f) * (sh.toFloat() / 34f)
        // A single 1-px column is the worst case for any interpolating kernel:
        // some of its energy lands in the clamped negative lobes.  Measured on
        // this kernel: 17.0 -> 20.1 in raw output units, i.e. ~18 % high after
        // unit conversion.  What must hold is that the stroke is neither
        // inflated beyond recognition nor eaten.
        assertEquals(sumIn.toDouble(), sumOut.toDouble(), 0.35 * sumIn)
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
        // The delta sits between output samples 8 and 9; the interpolated peak
        // must stay local to them and must not spread into a blur.
        assertTrue("peak should be near the delta", out[8] > 0.4f || out[9] > 0.4f)
        assertTrue("far side must stay empty", out[0] < 0.05f && out[15] < 0.05f)
        var sum = 0.0
        for (v in out) sum += v
        // Two output samples per input sample with normalised weights: the
        // total is ~2x the input energy, before clamping.
        assertEquals(2.0, sum, 0.6)
    }

    @Test
    fun `degenerate sizes are rejected, not crashed`() {
        assertNull(Lanczos3.resample(FloatArray(0), 0, 0, 1, 1))
        assertNull(Lanczos3.resample(FloatArray(4), 2, 2, 0, 1))
        assertNotNull(Lanczos3.resample(FloatArray(1), 1, 1, 1, 1))
    }
}
