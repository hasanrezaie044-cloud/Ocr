package ir.atieh.formocr.pipeline

import org.junit.Assert.*
import org.junit.Test

class CaptureScanner120Test {
    private fun quad(w:Float=700f,h:Float=1000f,x:Float=20f,y:Float=20f)=DocumentDetector.Quad(
        floatArrayOf(x,x+w,x+w,x),floatArrayOf(y,y,y+h,y+h))
    @Test fun heatmapFourPeaksMapToOriginalPixelCoordinates() {
        val data=FloatArray(4*25)
        intArrayOf(0,4,24,20).forEachIndexed { c,i -> data[c*25+i]=.9f }
        val points=CaptureHeatmapDecoder.decode(data,5,5,701,1001)!!
        assertEquals(listOf(0.0 to 0.0,700.0 to 0.0,700.0 to 1000.0,0.0 to 1000.0),points)
    }
    @Test fun heatmapRejectsWeakNonfiniteAndDuplicatePeaks() {
        assertNull(CaptureHeatmapDecoder.decode(FloatArray(100),5,5,700,1000))
        val data=FloatArray(100); for(c in 0..3) data[c*25]=.9f
        assertNull(CaptureHeatmapDecoder.decode(data,5,5,700,1000))
        data[2]=Float.NaN
        assertNull(CaptureHeatmapDecoder.decode(data,5,5,700,1000))
    }
    @Test fun validatesPortraitAndLandscape() {
        assertTrue(CaptureQuadValidation.validate(quad(),800,1100,true).accepted)
        assertTrue(CaptureQuadValidation.validate(quad(1000f,700f),1100,800,true).accepted)
    }
    @Test fun rejectsSquareOutOfBoundsAndImbalancedQuads() {
        assertFalse(CaptureQuadValidation.validate(quad(700f,700f),800,800).accepted)
        assertFalse(CaptureQuadValidation.validate(quad(x=-1f),800,1100).accepted)
        val q=quad(); q.x[1]=400f
        assertFalse(CaptureQuadValidation.validate(q,800,1100).accepted)
    }
    @Test fun rejectsCrossedAndDegenerateQuads() {
        val q=quad(); q.x[1]=q.x[3]; q.y[1]=q.y[3]
        assertFalse(CaptureQuadValidation.validate(q,800,1100).accepted)
    }
    @Test fun ordersCornersClockwiseFromTopLeft() {
        val q=CaptureQuadValidation.ordered(listOf(720.0 to 1020.0,20.0 to 20.0,20.0 to 1020.0,720.0 to 20.0))!!
        assertArrayEquals(quad().x,q.x,0f); assertArrayEquals(quad().y,q.y,0f)
    }
    @Test fun dimensionsPreserveMeasuredAspectRatherThanIso() {
        val s=CaptureWarpDimensions.compute(quad(1800f,2400f))
        assertEquals(1800,s.width); assertEquals(2400,s.height)
        assertEquals(.75,s.width.toDouble()/s.height,.001)
    }
    @Test fun dimensionsUpscaleUniformlyAlignAndCap() {
        val s=CaptureWarpDimensions.compute(quad())
        assertEquals(1680,s.width); assertEquals(2400,s.height)
        val huge=CaptureWarpDimensions.compute(quad(4000f,6000f))
        assertTrue(huge.height<=3200); assertEquals(0,huge.height%4); assertEquals(0,huge.width%4)
        val landscape=CaptureWarpDimensions.compute(quad(1000f,700f))
        assertTrue(landscape.width>landscape.height)
    }
    private val corners=listOf(CurveBorder.P(20.0,20.0),CurveBorder.P(720.0,20.0),CurveBorder.P(720.0,1020.0),CurveBorder.P(20.0,1020.0))
    private fun samples(bow:Double)=corners.indices.map { i ->
        val a=corners[i]; val b=corners[(i+1)%4]
        (0..4).map { j -> val t=j/4.0
            CurveBorder.P(a.x*(1-t)+b.x*t,a.y*(1-t)+b.y*t+if(i==0) bow*4*t*(1-t) else 0.0) }
    }
    @Test fun curveSamplesSeparateStraightFromCoherentBow() {
        assertFalse(CurveBorder.fromSamples(corners,samples(0.0)).curved)
        val curved=CurveBorder.fromSamples(corners,samples(35.0))
        assertTrue(curved.curved); assertEquals(.05,curved.deviation,.0001)
        assertEquals(55.0,CurveBorder.map(curved,.5,0.0).y,.001)
        assertEquals(corners[0],CurveBorder.map(curved,0.0,0.0))
    }
    @Test fun singleSpuriousMidpointDoesNotTriggerDewarp() {
        val s=samples(0.0).map { it.toMutableList() }; s[0][2]=CurveBorder.P(370.0,55.0)
        assertFalse(CurveBorder.fromSamples(corners,s).curved)
    }
    @Test fun curveDetectionSamplesActualImageAndRemaps() {
        val q=quad(140f,200f,20f,20f)
        val image=Gray.of(180,240,40)
        for(x in 20..160) { val t=(x-20)/140.0; val top=(20+8*4*t*(1-t)).toInt()
            for(y in top..220) image[x,y]=245 }
        val b=CurveBorder.detect(image,q)
        assertTrue(b.curved)
        val out=CurveBorder.rectify(image,b,140,200)
        assertNotNull(out); assertEquals(140,out!!.w)
        assertEquals(245,out[70,100])
        assertFalse(CurveBorder.detect(Gray.of(180,240),q).curved)
    }
    @Test fun colorEdgesSeeEqualLuminanceBoundaryAndRejectFlatImage() {
        val w=30; val h=30
        val pixels=IntArray(w*h) { if(it%w<15) 0xffff0000.toInt() else 0xff008200.toInt() }
        val edges=ColorEdges.detect(pixels,w,h)
        assertTrue(edges.data.count { it.toInt()!=0 }>20)
        assertEquals(0,ColorEdges.detect(IntArray(w*h) { -1 },w,h).data.count { it.toInt()!=0 })
    }
    @Test fun guidanceUsesCorrectDistanceAndAllowsLandscape() {
        assertTrue(CaptureGuidance.message(.99,.71).contains("دورتر"))
        assertTrue(CaptureGuidance.message(.4,.71).contains("نزدیک‌تر"))
        assertTrue(CaptureGuidance.message(.7,.99).contains("تیره"))
        assertTrue(CaptureGuidance.message(.7,1.41).contains("آماده"))
    }
    @Test fun polygonIouIsNotBoundingBoxApproximation() {
        assertEquals(1.0,QuadOverlap.iou(quad(),quad()),.0001)
        assertEquals(0.0,QuadOverlap.iou(quad(),quad(x=1000f)),.0001)
        assertEquals(1.0/3,QuadOverlap.iou(quad(),quad(x=370f)),.0001)
    }
}
