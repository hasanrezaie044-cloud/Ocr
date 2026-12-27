package ir.atieh.formocr.pipeline

import org.junit.Assert.assertEquals
import org.junit.Test

class KmCropGuardTest {
    private fun ink(g: Gray, x0: Int, y0: Int, x1: Int, y1: Int) {
        for (y in y0 until y1) for (x in x0 until x1) g[x,y] = 20
    }
    private fun number() = Gray.of(140,60,250).also { ink(it,80,19,95,43) }
    private fun right(g: Gray) = KmCropGuard.right(g,0,100,0,60)

    @Test fun recoversOnlyPixelsUpToIsolatedBoundaryMark() {
        assertEquals(107, right(number().also { ink(it,99,28,105,34) }))
        assertEquals(100, right(number()))
        assertEquals(100, right(Gray.of(140,60,250)))
    }
    @Test fun refusesRulesLargeNeighboursDetachedMarksAndNoise() {
        for (g in listOf(
            number().also { ink(it,99,0,102,60) },
            number().also { ink(it,0,29,140,32) },
            number().also { ink(it,100,18,115,44) },
            number().also { ink(it,104,28,109,33) },
            number().also { ink(it,99,2,105,7) },
            number().also { ink(it,99,25,103,29); ink(it,104,34,108,38) }
        )) assertEquals(100, right(g))
    }
    @Test fun blankAndDotOnlyCannotBypassDateInkGate() {
        for (g in listOf(Gray.of(150,44,255), Gray.of(150,44,255).also { ink(it,72,21,76,25) })) {
            assertEquals(false, DateReader(null).looksLikeDate(g))
            assertEquals(null, DateReader(null).read(g, TableColumn.of(Column.DATE), 1).value)
        }
    }
}
