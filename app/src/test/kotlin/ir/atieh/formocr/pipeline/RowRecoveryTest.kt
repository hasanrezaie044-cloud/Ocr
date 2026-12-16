package ir.atieh.formocr.pipeline

import org.junit.Assert.*
import org.junit.Test

class RowRecoveryTest {
    @Test fun measuredBlankBandsSurviveFaintTextThresholding() {
        val lines=(0..40).map { 20+it*48 }
        val kept=RowRecovery.trimTrailingWhitespace(lines) { a,b ->
            RowRecovery.preservesMeasuredBand(lines,a,b,48.0)
        }
        assertEquals(lines,kept)
        assertFalse(RowRecovery.preservesMeasuredBand(lines,lines.last(),lines.last()+96,48.0))
        assertFalse(RowRecovery.preservesMeasuredBand(lines,25,67,Double.NaN))
    }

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
    @Test fun fortyMeasuredRowsAreNeverExpandedEvenWithLargeFinalGap() {
        val lines = (0..39).map { 20 + it*20 } + 860
        assertEquals(40, lines.size-1)
        assertEquals(lines, RowRecovery.interpolate(lines))
        for(count in listOf(41,42,50)) {
            val many = (0 until count).map { 20 + it*20 } + (count*20+60)
            assertEquals(many, RowRecovery.interpolate(many))
        }
    }
    @Test fun interpolationRequiresContentInEveryProposedBand() {
        val lines = (0..38).map { 20+it*20 } + 820
        assertEquals(lines, RowRecovery.interpolate(lines) { a,_ -> a < 780 })
        assertEquals(40, RowRecovery.interpolate(lines) { _,_ -> true }.size-1)
    }
    @Test fun fortyRealRowsAndThreeWhitespaceRowsTrimToForty() {
        val lines = (0..43).map { 20+it*20 }
        assertEquals(lines.take(41), RowRecovery.trimTrailingWhitespace(lines) { a,_ -> a < 820 })
        assertEquals(lines, RowRecovery.trimTrailingWhitespace(lines) { _,_ -> true })
    }
    @Test fun verticalRulesAndDustAreNotCellContentButTextIs() {
        val ink = Gray.of(120,100,0)
        val rules = listOf(10,50,100)
        for(x in rules) for(y in 0 until 100) ink[x,y] = 255
        for(x in 10..100) { ink[x,20]=255; ink[x,80]=255 }
        ink[30,40]=255
        assertFalse(RowRecovery.hasCellContent(ink,rules,20,80))
        for(y in 35..43) for(x in 27..32) ink[x,y]=255
        assertTrue(RowRecovery.hasCellContent(ink,rules,20,80))
    }
}
