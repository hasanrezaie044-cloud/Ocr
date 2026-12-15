package ir.atieh.formocr.pipeline

import org.junit.Assert.*
import org.junit.Test

class NumericTraceSelectionTest {
    @Test fun onlyBoundedNumericExamplesAreSelected() {
        val chosen = (1..40).flatMap { r ->
            listOf("serial", "hours", "km", "toll", "origin", "date", "rownum").filter {
                NumericTrace.selected(r,40,it)
            }.map { r to it }
        }
        assertEquals(16, chosen.size)
        assertTrue(chosen.all { it.first in listOf(1,2,3,40) })
        assertFalse(NumericTrace.selected(1,40,"date"))
        assertFalse(NumericTrace.selected(4,40,"km"))
    }
}
