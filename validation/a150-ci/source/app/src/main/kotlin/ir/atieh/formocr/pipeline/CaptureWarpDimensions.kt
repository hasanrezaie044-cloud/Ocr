package ir.atieh.formocr.pipeline

import kotlin.math.*

/** Mean measured edges, no paper-size classification and no forced ISO ratio. */
internal object CaptureWarpDimensions {
    data class Size(val width:Int,val height:Int,val skewed:Boolean)
    fun compute(quad: DocumentDetector.Quad, limit:Int=ScanPipeline.MAX_WARP_LONG_EDGE): Size {
        require(limit>=2400)
        val d=CaptureQuadValidation.lengths(quad)
        require(d.all { it.isFinite() && it>=1 })
        val w=(d[0]+d[1])/2; val h=(d[2]+d[3])/2
        val skew=abs(d[0]-d[1])/max(d[0],d[1])>.3 || abs(d[2]-d[3])/max(d[2],d[3])>.3
        // Both requested branches use means. Uniform scaling preserves measured aspect.
        // For extremely wide landscape pages the memory cap takes precedence over 2400 height.
        val scale=minOf(maxOf(1.0,2400.0/h),limit.toDouble()/max(w,h))
        fun aligned(v:Double)=((v*scale/4).roundToInt()*4).coerceIn(4,limit/4*4)
        return Size(aligned(w),aligned(h),skew)
    }
}
