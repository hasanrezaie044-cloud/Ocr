package ir.atieh.formocr.pipeline

import org.junit.Assert.*
import org.junit.Test

class RowRecoveryTest {
    @Test fun variableCountsAreAcceptedWithoutBeingPaddedToForty() {
        for(count in listOf(20, 25, 31, 35, 36, 38, 40, 42, 50, 80)) {
            assertTrue(RowRecovery.accepted(count))
            val lines = (0..count).map { 20 + it*20 }
            assertEquals(lines, RowRecovery.interpolate(lines))
        }
        assertFalse(RowRecovery.accepted(19))
    }
    @Test fun missingInternalRulesAreRecoveredFromMeasuredPitch() {
        val complete = (0..40).map { 20 + it*20 }
        for(missing in listOf(setOf(8), setOf(8, 9, 20, 33))) {
            val measured = complete.filterIndexed { i, _ -> i !in missing }
            assertEquals(complete, RowRecovery.interpolate(measured))
        }
    }
    @Test fun doesNotInventOuterBordersOrSplitUnrelatedLargeGaps() {
        val measured = listOf(20, 40, 60, 91, 111, 131)
        assertEquals(measured, RowRecovery.interpolate(measured))
        val regular = (0..30).map { it*20+20 }
        assertEquals(regular.first(), RowRecovery.interpolate(regular).first())
        assertEquals(regular.last(), RowRecovery.interpolate(regular).last())
    }
    @Test fun threeMeasuredRulesCanExtendOnlyToIndependentVerticalExtent() {
        assertEquals((0..30).map { 20 + it*20 }, RowRecovery.extend(listOf(200, 220, 240), 20, 620, 700))
        assertEquals(listOf(200, 220, 240), RowRecovery.extend(listOf(200,220,240), 7, 633, 700))
    }
    @Test fun warningsNeverRejectAndLearnedCountOverridesDefaultHint() {
        assertTrue(RowRecovery.warning(31)!!.contains("31"))
        assertNotNull(RowRecovery.warning(38))
        assertNull(RowRecovery.warning(40))
        assertNull(RowRecovery.warning(50, 50))
        assertNotNull(RowRecovery.warning(48, 50))
    }
}
