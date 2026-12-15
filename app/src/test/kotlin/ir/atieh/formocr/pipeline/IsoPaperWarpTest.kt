package ir.atieh.formocr.pipeline

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.sqrt

class IsoPaperWarpTest {
    private fun quad(w: Float,h: Float) = DocumentDetector.Quad(floatArrayOf(0f,w,w,0f),floatArrayOf(0f,0f,h,h))
    @Test fun aSeriesUsesDetectedPixelWidthNotFixedA4Dimensions() {
        val small=IsoPaperWarp.size(quad(1480f,2100f))
        val large=IsoPaperWarp.size(quad(2100f,2970f))
        assertEquals(1480,small.width)
        assertEquals(2100,large.width)
        assertTrue(small.height < large.height)
        assertEquals(1/sqrt(2.0),small.width.toDouble()/small.height,.001)
    }
    @Test fun squareProjectionIsForcedToIsoAndLandscapeIsSupported() {
        val square=IsoPaperWarp.size(quad(1000f,1010f))
        assertEquals(1000,square.width)
        assertEquals(1414,square.height)
        val landscape=IsoPaperWarp.size(quad(2100f,1480f))
        assertEquals(sqrt(2.0),landscape.width.toDouble()/landscape.height,.001)
    }
    @Test fun smallCapturesAreNotLiftedToOld2400FloorAndLargeOnesRemainBounded() {
        assertEquals(400,IsoPaperWarp.size(quad(400f,566f)).width)
        assertTrue(IsoPaperWarp.size(quad(5000f,7000f)).height <= ScanPipeline.MAX_WARP_LONG_EDGE+1)
    }
    @Test fun perspectiveUsesExactIsoSizeOnlyWhenExplicitlyRequested() {
        val page=Gray.of(400,600)
        val quad=DocumentDetector.Quad(floatArrayOf(20f,380f,380f,20f),floatArrayOf(20f,20f,580f,580f))
        val size=IsoPaperWarp.size(quad)
        val warped=Perspective.rectify(page,quad,exactSize=size.width to size.height)!!
        assertEquals(size.width,warped.w)
        assertEquals(size.height,warped.h)
        assertTrue(Perspective.rectify(page,quad)!!.h > warped.h)
    }
}
