package ir.atieh.formocr.pipeline

import kotlin.math.abs

/** Convex polygon clipping (not bounding-box IoU). */
internal object QuadOverlap {
    data class P(val x:Double,val y:Double)
    private fun cross(a:P,b:P,c:P)=(b.x-a.x)*(c.y-a.y)-(b.y-a.y)*(c.x-a.x)
    private fun area(p:List<P>)=if(p.size<3) 0.0 else abs(p.indices.sumOf { i ->
        val j=(i+1)%p.size; p[i].x*p[j].y-p[j].x*p[i].y })/2
    fun iou(a:DocumentDetector.Quad,b:DocumentDetector.Quad):Double {
        fun points(q:DocumentDetector.Quad)=(0..3).map { P(q.x[it].toDouble(),q.y[it].toDouble()) }
        val pa=points(a); val pb=points(b)
        if(area(pa)<=0 || area(pb)<=0) return 0.0
        var clipped=pa
        val signed=pb.indices.sumOf { i -> val j=(i+1)%4; pb[i].x*pb[j].y-pb[j].x*pb[i].y }
        val sign=if(signed>=0) 1 else -1
        for(i in pb.indices) {
            val start=pb[i]; val end=pb[(i+1)%4]
            val input=clipped; val output=mutableListOf<P>()
            if(input.isEmpty()) return 0.0
            var prev=input.last(); var prevD=cross(start,end,prev)*sign
            for(p in input) {
                val d=cross(start,end,p)*sign
                if((d>=0)!=(prevD>=0)) {
                    val t=prevD/(prevD-d)
                    output.add(P(prev.x+t*(p.x-prev.x),prev.y+t*(p.y-prev.y)))
                }
                if(d>=0) output.add(p)
                prev=p; prevD=d
            }
            clipped=output
        }
        val inter=area(clipped)
        return (inter/(area(pa)+area(pb)-inter)).coerceIn(0.0,1.0)
    }
}

internal object CaptureOverlapDiagnostic {
    fun compare(q:DocumentDetector.Quad?,width:Int,height:Int) {
        val sample=com.zynksoftware.documentscanner.common.utils.PreviewCaptureDiagnostics.consume()
        if(q==null || sample==null) {
            AppLog.add("Preview-capture IoU skipped: no fresh shutter-time preview or no capture quad"); return
        }
        // Back camera only. Rotate the raw analysis coordinates exactly as capture EXIF is applied.
        val points=sample.points.map { (x,y) -> when(sample.rotation) {
            0 -> x.toDouble() to y.toDouble()
            90 -> (sample.height-1-y).toDouble() to x.toDouble()
            180 -> (sample.width-1-x).toDouble() to (sample.height-1-y).toDouble()
            270 -> y.toDouble() to (sample.width-1-x).toDouble()
            else -> return
        } }
        val rotated=CaptureQuadValidation.ordered(points) ?: return
        val swap=sample.rotation==90 || sample.rotation==270
        val fw=if(swap) sample.height else sample.width; val fh=if(swap) sample.width else sample.height
        val mapped=CaptureGeometry.mapFrameQuad(rotated.x,rotated.y,fw,fh,width,height) ?: return
        // Existing centre-crop hypothesis; diagnostic ONLY, never override capture corners.
        val value=QuadOverlap.iou(mapped.first,q)
        AppLog.add("Preview-capture mapping: ${mapped.second.model} (approximate; sensor crop not calibrated)")
        if(value<.5) AppLog.add("Preview-capture corner mismatch: IoU=%.2f".format(java.util.Locale.US,value))
        else AppLog.add("Preview-capture corners: IoU=%.2f".format(java.util.Locale.US,value))
    }
}
