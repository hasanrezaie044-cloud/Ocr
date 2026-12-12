package ir.atieh.formocr.pipeline.layout

import ir.atieh.formocr.pipeline.Gray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The features the phone computes must be the features the model was trained on.
 *
 * This is the one place where a silent divergence would invalidate every number
 * in the training report: the network is trained on eight numbers per position,
 * and if the Kotlin that produces them on a real photo differs from the Python
 * that produced them on the corpus, the model is being asked a question it was
 * never taught.  So the geometry here is drawn by hand and the expected answers
 * are arithmetic, not recordings.
 */
class LayoutFeaturesTest {

    private fun page(w: Int = LayoutFeatures.WORK_WIDTH, h: Int = 600): Gray {
        val g = Gray.of(w, h, 255)
        // One vertical rule at x = 200..201, spanning the page.
        for (y in 0 until h) {
            for (x in 200..201) g[x, y] = 0
        }
        // One horizontal rule at y = 300..301.
        for (y in 300..301) {
            for (x in 0 until w) g[x, y] = 0
        }
        return g
    }

    @Test
    fun maskFindsInkAndRejectsPaper() {
        val mask = LayoutFeatures.inkMask(page())
        assertEquals(LayoutFeatures.WORK_WIDTH, mask.w)
        val inkShare = mask.data.count { (it.toInt() and 0xFF) != 0 }.toFloat() / mask.data.size
        assertTrue("ink share $inkShare", inkShare in 0.001f..0.02f)
        assertEquals(1, mask[200, 100])
        assertEquals(0, mask[50, 50])
    }

    @Test
    fun aVerticalRuleProducesAColumnPeakAndNotARowPeak() {
        val mask = LayoutFeatures.inkMask(page())
        val cols = LayoutFeatures.features(mask, LayoutFeatures.Axis.COLUMNS)
        val rows = LayoutFeatures.features(mask, LayoutFeatures.Axis.ROWS)
        assertEquals(LayoutFeatures.WORK_WIDTH, cols.size)
        assertEquals(LayoutFeatures.FEATURE_COUNT, cols[200].size)

        // The rule covers the whole column.
        assertTrue("coverage ${cols[200][0]}", cols[200][0] > 0.9f)
        assertTrue("longest run ${cols[200][3]}", cols[200][3] > 0.9f)
        // Paper covers nothing, and is not a long run.
        assertTrue(cols[100][0] < 0.02f)
        assertTrue(cols[100][3] < 0.02f)
        // A rule is one unbroken run, so its fragmentation is near zero; text
        // would be near one.  This is the feature that replaced a constant.
        assertTrue("fragmentation ${cols[200][4]}", cols[200][4] <= 0.05f)

        // The horizontal rule is one row of ink over the page's whole width.
        // Feature 0 is coverage; feature 1 averages three neighbouring
        // positions, so a single-pixel rule reads low there by construction.
        assertTrue(rows[300][0] > 0.9f)
        assertTrue(rows[100][0] < 0.02f)
    }

    @Test
    fun positionIsNormalisedAcrossTheWidth() {
        val mask = LayoutFeatures.inkMask(page())
        val cols = LayoutFeatures.features(mask, LayoutFeatures.Axis.COLUMNS)
        assertEquals(0f, cols.first()[6])
        assertEquals(1f, cols.last()[6])
        assertTrue(kotlin.math.abs(cols[200][6] - 200f / 799f) < 1e-4f)
    }

    @Test
    fun everyFeatureVectorHasTheDeclaredLength() {
        val mask = LayoutFeatures.inkMask(page())
        for (axis in LayoutFeatures.Axis.entries) {
            val f = LayoutFeatures.features(mask, axis)
            assertEquals(LayoutFeatures.FEATURE_COUNT, f[0].size)
        }
    }

    @Test
    fun aTinyPageIsRescaledInsteadOfCrashingTheBlur() {
        // The mask is computed at WORK_WIDTH whatever it is handed, because the
        // model only ever saw 800-wide pages.
        val small = Gray.of(40, 30, 255)
        for (y in 10..11) for (x in 0 until 40) small[x, y] = 0
        val mask = LayoutFeatures.inkMask(small)
        assertEquals(LayoutFeatures.WORK_WIDTH, mask.w)
        assertTrue(mask.data.count { (it.toInt() and 0xFF) != 0 } > 0)
        assertTrue(LayoutFeatures.features(mask, LayoutFeatures.Axis.COLUMNS).isNotEmpty())
    }
}
