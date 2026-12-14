package ir.atieh.formocr.pipeline

import org.junit.Assert.*
import org.junit.Test

class WholeCellDateTest {
    @Test fun shortCropsAreExactlyDoubledAndRemainBinary() {
        val cell = Gray.of(90, 30, 200)
        for (y in 10..20) for (x in 15..16) cell[x, y] = 30
        val binary = GaussianAdaptiveThreshold.apply(cell)
        val prepared = WholeCellDate.prepare(cell)
        assertEquals(180, prepared.w)
        assertEquals(60, prepared.h)
        assertTrue(GaussianAdaptiveThreshold.isBinary(prepared))
        for (y in 0 until prepared.h) for (x in 0 until prepared.w) {
            assertEquals(binary[x / 2, y / 2], prepared[x, y])
        }
        assertEquals(40, WholeCellDate.prepare(Gray.of(90, 40)).h)
    }
    @Test fun exactlyEightDigitsAreRequiredAndQuestionMarksAreNeverGuessed() {
        assertEquals("1405/08/02", WholeCellDate.canonical("۱۴۰۵۰۸۰۲"))
        assertEquals("1405/08/02", WholeCellDate.canonical("1405/08/02"))
        for (raw in listOf("1?0?/0?/0?", "1405082", "14051302", "140508020", "")) {
            assertNull(raw, WholeCellDate.canonical(raw))
        }
    }
}
