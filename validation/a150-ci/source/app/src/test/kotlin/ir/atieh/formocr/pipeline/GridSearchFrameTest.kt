package ir.atieh.formocr.pipeline

import org.junit.Assert.*
import org.junit.Test

class GridSearchFrameTest {
    @Test fun addsTwentyPixelSearchMarginWithoutScalingOrClippingOuterRules() {
        val source = Gray.of(100, 80)
        for (y in 0 until 80) { source[0, y] = 0; source[99, y] = 0 }
        val padded = GridSearchFrame.expand(source)
        assertEquals(140, padded.w)
        assertEquals(120, padded.h)
        for (y in 0 until padded.h) for (x in 0 until padded.w) {
            if (x < 20 || x >= 120 || y < 20 || y >= 100) assertEquals(255, padded[x, y])
            else assertEquals(source[x - 20, y - 20], padded[x, y])
        }
        assertEquals(0, padded[20, 20])
        assertEquals(0, padded[119, 99])
    }
}
