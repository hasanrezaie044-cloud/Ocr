package ir.atieh.formocr.pipeline

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CapturePaperRegionTest {
    private fun scene(touching: Boolean): Gray {
        val g = Gray.of(416, 900, 35)
        val left = if (touching) 0 else 35
        val right = if (touching) 415 else 380
        for (y in 160..760) for (x in left..right) g.data[y * g.w + x] = 210.toByte()
        // Interior printed grid must not shrink the result to the table rectangle.
        for (y in 240..720 step 12) for (x in left + 20..right - 20) g.data[y * g.w + x] = 80
        for (x in left + 20..right - 20 step 28) for (y in 240..720) g.data[y * g.w + x] = 80
        return g
    }
    @Test fun outerPaperNotInternalTable() {
        val g = scene(false); val q = CapturePaperRegion.detectGray(g)
        assertNotNull(q)
        assertTrue(q!!.y.minOrNull()!! < 180f)
        assertTrue(q.y.maxOrNull()!! > 740f)
        assertTrue(q.x.minOrNull()!! < 45f)
    }
    @Test fun borderContactStillReturnsVisiblePaperForManualReview() {
        assertNotNull(CapturePaperRegion.detectGray(scene(true)))
    }
    @Test fun uniformBackgroundDoesNotInventPaper() {
        assertNull(CapturePaperRegion.detectGray(Gray.of(416, 900, 220)))
        assertNull(CapturePaperRegion.detectGray(Gray.of(416, 900, 30)))
    }
}
