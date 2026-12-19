package ir.atieh.formocr.pipeline

import org.junit.Assert.*
import org.junit.Test

class PrintedColumnsTest {
    private val expected = IntArray(12) { 50 + it*90 }
    private fun sheet(missing: Int = -1): Gray {
        val page = Gray.of(1100,1000)
        for (y in 0 until page.h) for (x in 0 until page.w) page[x,y] = 255
        for (k in expected.indices) if (k != missing) {
            for (y in 100..900) for (x in expected[k]-1..expected[k]+1) page[x,y] = 0
        }
        return page
    }

    @Test fun `measured columns correct drift without changing source`() {
        val image = sheet()
        val shifted = IntArray(12) { expected[it] - (11-it)*2 }
        val result = FormGridDetector.measuredColumnBounds(image,shifted,100,900)
        assertNotNull(result)
        for (k in expected.indices) assertTrue(k.toString(), kotlin.math.abs(result!![k]-expected[k]) <= 2)
        assertEquals(0,image[expected[0],500])
        assertEquals(255,image[expected[0]+10,500])
    }

    @Test fun `missing printed rule rejects whole refinement`() {
        assertNull(FormGridDetector.measuredColumnBounds(sheet(5),expected,100,900))
    }

    @Test fun `invalid frame rejects refinement`() {
        assertNull(FormGridDetector.measuredColumnBounds(sheet(),expected,-1,900))
        assertNull(FormGridDetector.measuredColumnBounds(sheet(),expected,100,1000))
    }
}
