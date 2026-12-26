package ir.atieh.formocr.pipeline

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.roundToInt
import kotlin.math.abs

class ScanDewarpTest {
    private fun sheet(amplitude: Double = 9.0, count: Int = 18): Gray {
        val g = Gray.of(600, 900, 220)
        for (i in 0 until count) for (x in 12 until 588) {
            val bend = amplitude * (2.0 * x / 599 - 1).let { it * it }
            val y = (75 + i * 42 + bend).roundToInt()
            if (y in 0 until g.h) g[x,y] = 30
        }
        // Faint isolated dot, not a rule candidate.
        g[130, 98] = 140
        return g
    }
    @Test fun curvesFlattenWithoutChangingDimensionsOrInput() {
        val src=sheet(); val before=src.data.copyOf(); val r=ScanDewarp.apply(src)
        assertTrue(r.reason,r.applied); assertEquals(src.w,r.page.w); assertEquals(src.h,r.page.h)
        assertArrayEquals(before,src.data)
        for (i in 0 until 18) {
            val ys=(25..575 step 25).map { x ->
                (70+i*42..95+i*42).minByOrNull { y -> r.page[x,y] }!!
            }
            assertTrue("Residual rule curvature: $ys",ys.maxOrNull()!!-ys.minOrNull()!!<=2)
        }
    }
    @Test fun straightPageIsExactIdentity() {
        val src=sheet(0.0); val r=ScanDewarp.apply(src)
        assertFalse(r.applied); assertSame(src,r.page)
    }
    @Test fun blankPageAbstains() { val g=Gray.of(600,900); assertSame(g,ScanDewarp.apply(g).page) }
    @Test fun tooFewRulesAbstain() { assertFalse(ScanDewarp.apply(sheet(count=3)).applied) }
    @Test fun originalModeNeverWarpsOrEnhances() { val g=sheet(); assertSame(g,ScanPresentation.render(g,ScanMode.ORIGINAL)) }
    @Test fun firstAndLastPixelRowsAreRetained() {
        val g=sheet(); for(x in 0 until g.w) { g[x,0]=111;g[x,g.h-1]=127 }
        val r=ScanDewarp.apply(g);assertTrue(r.applied)
        for(x in 0 until g.w) { assertEquals(111,r.page[x,0]);assertEquals(127,r.page[x,g.h-1]) }
    }
    @Test fun brokenRulesDoNotInventGeometry() {
        val g=sheet();for(y in 0 until g.h) for(x in 400 until 450) g[x,y]=220
        assertFalse(ScanDewarp.apply(g).applied)
    }
    @Test fun inkMassAndFaintDotSurviveInterpolation() {
        val g=sheet();val r=ScanDewarp.apply(g);assertTrue(r.applied)
        fun mass(p:Gray)=p.data.sumOf { (220-(it.toInt() and 255)).coerceAtLeast(0).toLong() }
        assertTrue(abs(mass(r.page)-mass(g)).toDouble()/mass(g)<0.04)
        assertTrue((90..110).minOf { r.page[130,it] }<190)
    }
    @Test fun thickRulesDoNotBecomeCrossingDuplicateTracks() {
        val g=sheet()
        val thick=g.copy()
        for(y in 1 until g.h-1) for(x in 0 until g.w) if(g[x,y]==30) {
            thick[x,y-1]=30; thick[x,y+1]=30
        }
        val r=ScanDewarp.apply(thick)
        assertTrue(r.reason,r.applied)
        assertEquals(18,r.rules)
    }
    @Test fun paperMarginsOutsideTableDoNotDisableDewarp() {
        val g=sheet()
        for(y in 0 until g.h) {
            for(x in 0 until 45) g[x,y]=220
            for(x in 555 until g.w) g[x,y]=220
        }
        val r=ScanDewarp.apply(g)
        assertTrue(r.reason,r.applied)
        assertEquals(18,r.rules)
    }
}
