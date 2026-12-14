package ir.atieh.formocr.pipeline

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs
import kotlin.math.roundToInt

@RunWith(AndroidJUnit4::class)
class OpenCvDeskewTest {
    @Test fun slantedPrintedRulesAreRotatedAndEvidenceIsNotOverwritten() {
        for (slope in listOf(-.02, .02)) {
            val page = Gray.of(1600, 1000)
            for (row in 0 until 35) for (x in 80 until 1520) {
                val y = (130 + row * 20 + slope * (x - 800)).roundToInt()
                for (dy in -1..1) page[x, y + dy] = 0
            }
            val evidence = page.data.copyOf()
            val result = OpenCvDeskew.apply(page)
            assertNotSame(page, result)
            assertArrayEquals(evidence, page.data)
            assertTrue(result.w >= page.w && result.h >= page.h)
            // The central printed rule must have the same y across the table.
            fun darkest(x: Int): Int {
                val target = (470 + (result.h - page.h) / 2.0).roundToInt()
                val y = (target - 6..target + 6).minByOrNull { y -> result[x, y] }!!
                assertTrue("must find actual ink, not matching white pixels", result[x, y] < 100)
                return y
            }
            assertTrue(abs(darkest(300) - darkest(result.w - 300)) <= 2)
            assertEquals(255, result[0, 0])
        }
    }
    @Test fun blankAndAlreadyLevelPagesAreNotResampled() {
        val blank = Gray.of(1600, 1000)
        assertSame(blank, OpenCvDeskew.apply(blank))
        val level = Gray.of(1600, 1000)
        for (row in 0 until 35) for (x in 80 until 1520) level[x, 130 + row * 20] = 0
        assertSame(level, OpenCvDeskew.apply(level))
    }
}
