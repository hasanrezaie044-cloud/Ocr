package ir.atieh.formocr.pipeline

import org.junit.Assert.*
import org.junit.Test

class WholeCellDateFallbackTest {
    @Test fun acceptsEightDigitsWithoutDroppingUnknownCharacters() {
        assertEquals("1405/06/02", WholeCellDateFallback.canonical("۱۴۰۵۰۶۰۲"))
        for(text in listOf("1?050602", "?14050602", "1405060", "14051302", "14050632", "", "1405/06/02"))
            assertNull(text, WholeCellDateFallback.canonical(text))
    }
    @Test fun retriesActualDoubleSizeCropWhenFirstReadingIsAmbiguous() {
        val sizes = mutableListOf<Pair<Int,Int>>()
        val result = WholeCellDateFallback.read(Gray.of(193,49)) {
            sizes += it.w to it.h
            if(sizes.size == 1) "1?0?0?0?" else "14050602"
        }
        assertEquals(listOf(193 to 49, 386 to 98), sizes)
        assertEquals("1405/06/02", result.canonical)
        assertTrue(result.doubled)
        assertEquals("1?0?0?0?", result.attempts.first())
    }
    @Test fun skipsRetryWhenWholeCellAlreadyReadUnambiguously() {
        var calls = 0
        val result = WholeCellDateFallback.read(Gray.of(193,49)) { calls++; "14050628" }
        assertEquals(1, calls)
        assertFalse(result.doubled)
        assertEquals("1405/06/28", result.canonical)
    }
    @Test fun leavesDateEmptyAfterAmbiguousRetryWithoutInferringDay() {
        var calls = 0
        val result = WholeCellDateFallback.read(Gray.of(193,49)) { calls++; "140506?2" }
        assertEquals(2, calls)
        assertNull(result.canonical)
        assertEquals("140506?2", result.raw)
    }
}
