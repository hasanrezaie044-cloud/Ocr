package ir.atieh.formocr.pipeline

import kotlin.math.*

/** ISO A-series shape, not a physical-size classifier. Pixel scale comes from the capture. */
internal object IsoPaperWarp {
    data class Size(val width: Int, val height: Int, val detectedRatio: Double)
    fun size(quad: DocumentDetector.Quad, limit: Int = ScanPipeline.MAX_WARP_LONG_EDGE): Size {
        fun side(a: Int,b: Int) = hypot((quad.x[a]-quad.x[b]).toDouble(),(quad.y[a]-quad.y[b]).toDouble())
        val w=(side(0,1)+side(3,2))/2
        val h=(side(0,3)+side(1,2))/2
        require(w >= 60 && h >= 60)
        val portrait=w <= h
        val short=if(portrait) w else h
        val scale=minOf(1.0,limit/(short*sqrt(2.0)))
        val s=maxOf(1,(short*scale).roundToInt())
        val l=maxOf(1,(s*sqrt(2.0)).roundToInt())
        return Size(if(portrait) s else l,if(portrait) l else s,w/h)
    }
}
