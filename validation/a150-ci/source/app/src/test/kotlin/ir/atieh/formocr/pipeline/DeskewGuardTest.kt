package ir.atieh.formocr.pipeline

import org.junit.Assert.*
import org.junit.Test

class DeskewGuardTest {
    @Test fun requiresFiveLinesAndAtMostThreeDegrees() {
        for(n in 0..4) assertFalse(DeskewGuard.accepts(n, 1.0))
        assertTrue(DeskewGuard.accepts(5, 3.0))
        assertTrue(DeskewGuard.accepts(5, -3.0))
        for(angle in listOf(-4.72, 3.01, -3.01, Double.NaN, Double.POSITIVE_INFINITY))
            assertFalse(DeskewGuard.accepts(20, angle))
    }
}
