package ir.atieh.formocr.pipeline

import org.junit.Assert.*
import org.junit.Test

class ScanOutputTest {
    @Test fun grayPaperBecomesWhiteWithoutHardThresholdingFaintDot() {
        val g=Gray.of(320,480,185);g[90,90]=135
        val out=ScanPaperTone.apply(g)
        assertEquals(255,out[200,200]);assertTrue(out[90,90] in 100..220)
        assertEquals(185,g[200,200]);assertEquals(135,g[90,90])
    }
    @Test fun shadowGradientBecomesNearWhiteWhilePrintedInkRemains() {
        val g=Gray.of(320,480)
        for(y in 0 until g.h) for(x in 0 until g.w) g[x,y]=150+x*70/g.w
        for(x in 40..280) g[x,220]=30
        val out=ScanPaperTone.apply(g)
        for(x in 40..280 step 20) { assertTrue(out[x,80]>=245);assertTrue(out[x,220]<40) }
    }
    @Test fun darkDeskIsNotInventedWhitePaper() {
        val g=Gray.of(100,200,25);assertArrayEquals(g.data,ScanPaperTone.apply(g).data)
    }
    @Test fun orderingOfFaintAndDarkInkIsPreserved() {
        val g=Gray.of(320,480,190);g[90,90]=150;g[91,90]=100;g[92,90]=35
        val out=ScanPaperTone.apply(g)
        assertTrue(out[90,90]>out[91,90]);assertTrue(out[91,90]>out[92,90]);assertTrue(out[90,90]<240)
    }
    @Test fun onePixelSourceIsCopiedSafely() {
        val g=Gray.of(1,1,123);val out=ScanPaperTone.apply(g)
        assertNotSame(g,out);assertEquals(123,out[0,0])
    }
    @Test fun actualExportContractWritesProcessedDerivativeNotEvidence() {
        val g=Gray.of(320,480,180);val before=g.data.copyOf();var reads=0;var writes=0
        val returned=ScanOutput.export({reads++;g},{out ->
            writes++;assertEquals(g.w,out.w);assertEquals(g.h,out.h)
            assertTrue(out[100,100]>240);"encoded-derivative"
        })
        assertEquals("encoded-derivative",returned);assertEquals(1,reads);assertEquals(1,writes)
        assertArrayEquals(before,g.data)
    }
    @Test fun originalExportIsExplicitlyUnchanged() {
        val g=Gray.of(320,480,180)
        ScanOutput.export({g},{out -> assertSame(g,out)},ScanMode.ORIGINAL)
    }
    @Test fun failedSourceReadNeverPublishesOutput() {
        var wrote=false
        try { ScanOutput.export({error("bad source")},{_:Gray->wrote=true});fail("Must throw") }
        catch(_:IllegalStateException) { assertFalse(wrote) }
    }
}
