package ir.atieh.formocr.pipeline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The right-angle orientation retry is scored by this object.  These tests
 * pin the scoring rules that decide between a true upright page, an
 * upside-down one, and a lattice that is simply not the form.  They are the
 * difference between exporting 38 rows of a real scan and exporting six
 * rows of garbage.
 */
class OrientationRulesTest {

    @Test
    fun `a plausible upright grid beats an upside-down one on every axis`() {
        val upright = OrientationRules.score(38, 0.9f, 10, 1.3f)
        val upsideDown = OrientationRules.score(38, 0.9f, 80, 0.7f)
        assertTrue(
            "upright ($upright) must beat upside-down ($upsideDown) even with 8x the rule hits",
            upright > upsideDown
        )
    }

    @Test
    fun `a plausible grid always outranks an implausible one`() {
        val plausible = OrientationRules.score(38, 0.0f, 0, 1.0f)
        val garbage = OrientationRules.score(6, 0.95f, 80, 1.4f)
        assertTrue(
            "plausible lattice ($plausible) must beat a confident six-row misread ($garbage)",
            plausible > garbage
        )
    }

    @Test
    fun `null grid scores zero`() {
        assertEquals(0f, OrientationRules.score(null, 0.99f, 80, 2f), 0.001f)
    }

    @Test
    fun `plausibility window brackets the form with margin`() {
        assertTrue(OrientationRules.isPlausible(38))
        assertTrue(OrientationRules.isPlausible(22))
        assertTrue(OrientationRules.isPlausible(46))
        assertTrue(!OrientationRules.isPlausible(21))
        assertTrue(!OrientationRules.isPlausible(47))
        assertTrue(!OrientationRules.isPlausible(6))
    }

    @Test
    fun `rule-hit bonus is capped so it cannot outvote plausibility`() {
        val scoreCapped = OrientationRules.score(38, 0.5f, 5000, 1.3f)
        assertEquals(1000f + 50f + 80f, scoreCapped, 0.001f)
    }

    private fun banded(topInkRun: Int, bottomInkRun: Int, w: Int = 600, h: Int = 800): Gray {
        val g = Gray(w, h, ByteArray(w * h) { 240.toByte() })
        // Black horizontal stripes: ink where ink should be.
        for (y in 0 until h) {
            val inTop = y < h * 0.15
            val inBottom = y >= (h * 0.85).toInt()
            if (inTop && y % 3 < 1 && y < topInkRun) {
                for (x in 0 until w) g.data[y * w + x] = 20.toByte()
            } else if (inBottom && y % 3 < 1 && (h - y) < bottomInkRun) {
                for (x in 0 until w) g.data[y * w + x] = 20.toByte()
            }
        }
        return g
    }

    @Test
    fun `header-heavy page scores above one and footer-heavy below`() {
        val upright = OrientationRules.headerFooterInkRatio(banded(96, 20))
        val inverted = OrientationRules.headerFooterInkRatio(banded(20, 96))
        assertTrue("upright ratio $upright should exceed 1", upright > 1.0f)
        assertTrue("inverted ratio $inverted should be under 1", inverted < 1.0f)
        assertTrue("inverted must fall under the upside-down penalty line", inverted < 0.9f)
    }

    @Test
    fun `empty bottom band does not crash and reports upright-ish`() {
        val g = Gray(600, 800, ByteArray(600 * 800) { 235.toByte() })
        assertEquals(2f, OrientationRules.headerFooterInkRatio(g), 0.001f)
    }
}
