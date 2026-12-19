package ir.atieh.formocr.pipeline

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class OpenCvGridThresholdsTest {
    @Test fun allThresholdsAndHoughRunWithoutMutatingOriginal() {
        val page = Gray.of(800, 1200)
        for(y in 100..1100 step 25) for(x in 40..760) page[x,y] = 150
        for(x in 40..760 step 60) for(y in 100..1100) page[x,y] = 90
        val original = page.data.copyOf()
        val labels = mutableListOf<String>()
        OpenCvGridThresholds.each(page) { label, mask ->
            labels += label
            assertEquals(page.w, mask.w); assertEquals(page.h, mask.h)
            assertTrue(mask.data.any { it != 0.toByte() })
        }
        assertEquals(5, labels.size)
        assertTrue(labels.any { it.contains("C=15") })
        assertTrue(labels.any { it.contains("C=5") })
        assertTrue(labels.any { it.contains("Hough") })
        assertArrayEquals(original, page.data)
    }
}
