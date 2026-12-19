package ir.atieh.formocr.pipeline

import android.graphics.Bitmap
import org.opencv.android.OpenCVLoader
import org.opencv.core.*
import org.opencv.imgproc.Imgproc

/** Colour must be inspected BEFORE the capture is converted to grayscale. */
internal object CapturePaperCorners {
    fun saturation(bitmap: Bitmap): DocumentDetector.Quad? {
        check(OpenCVLoader.initLocal())
        val scale=minOf(1.0,720.0/maxOf(bitmap.width,bitmap.height))
        val w=maxOf(3,(bitmap.width*scale).toInt()); val h=maxOf(3,(bitmap.height*scale).toInt())
        val small=Bitmap.createScaledBitmap(bitmap,w,h,true)
        try {
            val pixels=IntArray(w*h); small.getPixels(pixels,0,w,0,0,w,h)
            val gray=ImageOps.fromArgb(pixels,w,h)
            val chroma=ByteArray(w*h) { i ->
                val p=pixels[i]; val r=p shr 16 and 255; val g=p shr 8 and 255; val b=p and 255
                (maxOf(r,g,b)-minOf(r,g,b)).toByte()
            }
            val mask=PageColorMask.mask(gray,chroma)
            return fromMask(mask)?.let { q ->
                DocumentDetector.Quad(FloatArray(4) { q.x[it]*bitmap.width/w },
                    FloatArray(4) { q.y[it]*bitmap.height/h })
            }
        } finally { if(small !== bitmap) small.recycle() }
    }

    /** Largest valid four-corner contour; reject the entire frame and nonconvex blobs. */
    fun fromMask(mask: Gray): DocumentDetector.Quad? {
        check(OpenCVLoader.initLocal())
        val src=Mat(mask.h,mask.w,CvType.CV_8UC1); val closed=Mat(); val hierarchy=Mat()
        val kernel=Imgproc.getStructuringElement(Imgproc.MORPH_RECT,Size(7.0,7.0))
        val contours=mutableListOf<MatOfPoint>()
        try {
            src.put(0,0,mask.data)
            Imgproc.morphologyEx(src,closed,Imgproc.MORPH_CLOSE,kernel)
            Imgproc.findContours(closed,contours,hierarchy,Imgproc.RETR_EXTERNAL,Imgproc.CHAIN_APPROX_SIMPLE)
            for(c in contours.sortedByDescending { Imgproc.contourArea(it) }) {
                val area=Imgproc.contourArea(c); val share=area/(mask.w.toDouble()*mask.h)
                if(share !in .08.. .95) continue
                val curve=MatOfPoint2f(*c.toArray()); val approx=MatOfPoint2f()
                try {
                    Imgproc.approxPolyDP(curve,approx,.02*Imgproc.arcLength(curve,true),true)
                    val p=approx.toArray()
                    if(p.size != 4) continue
                    val centerX=p.sumOf { it.x }/4; val centerY=p.sumOf { it.y }/4
                    val ring=p.sortedBy { kotlin.math.atan2(it.y-centerY,it.x-centerX) }
                    val start=ring.indices.minByOrNull { ring[it].x+ring[it].y }!!
                    val ordered=(0..3).map { ring[(it+start)%4] }
                    val q=DocumentDetector.Quad(ordered.map { it.x.toFloat() }.toFloatArray(),ordered.map { it.y.toFloat() }.toFloatArray())
                    if(!ImageOps.isConvexQuad(q.x,q.y)) continue
                    if(ordered.count { it.x <= 2 || it.y <= 2 || it.x >= mask.w-3 || it.y >= mask.h-3 } >= 3) continue
                    val validation=CaptureQuadValidation.validate(q,mask.w,mask.h)
                    AppLog.add(validation.logLine())
                    if(!validation.accepted) continue
                    return q
                } finally { approx.release(); curve.release() }
            }
            return null
        } finally { contours.forEach { it.release() }; kernel.release(); hierarchy.release(); closed.release(); src.release() }
    }

    private fun colorEdges(bitmap: Bitmap): DocumentDetector.Quad? {
        check(OpenCVLoader.initLocal())
        val scale=minOf(1.0,720.0/maxOf(bitmap.width,bitmap.height))
        val w=(bitmap.width*scale).toInt().coerceAtLeast(3)
        val h=(bitmap.height*scale).toInt().coerceAtLeast(3)
        val small=Bitmap.createScaledBitmap(bitmap,w,h,true)
        try {
            val pixels=IntArray(w*h); small.getPixels(pixels,0,w,0,0,w,h)
            val combined=ColorEdges.detect(pixels,w,h)
            val gray=ImageOps.fromArgb(pixels,w,h)
            val src=Mat(h,w,CvType.CV_8UC1); val edges=Mat()
            try {
                src.put(0,0,gray.data)
                Imgproc.Canny(src,edges,60.0,140.0)
                val luminance=ByteArray(w*h); edges.get(0,0,luminance)
                for(i in luminance.indices) if(luminance[i].toInt()!=0) combined.data[i]=255.toByte()
            } finally { src.release(); edges.release() }
            AppLog.add("Edge detection: color-based (R+G+B channels combined)")
            return fromMask(combined)?.let { q -> DocumentDetector.Quad(
                FloatArray(4) { q.x[it]*bitmap.width/w },FloatArray(4) { q.y[it]*bitmap.height/h }) }
        } finally { if(small !== bitmap) small.recycle() }
    }

    suspend fun locate(bitmap: Bitmap, gray: Gray): PageLocator.Page {
        val ml = CornerDetectorOnnx.detectCorners(bitmap)?.let { points ->
            CaptureQuadValidation.ordered(points.map { it.x to it.y })
        }
        val mlValidation=ml?.let { CaptureQuadValidation.validate(it,bitmap.width,bitmap.height,ml=true) }
        mlValidation?.let { AppLog.add(it.logLine()) }
        if(ml != null && mlValidation?.accepted == true) {
            AppLog.add("Capture corner source: onnx_ml (4 corners, ratio=%.2f)".format(java.util.Locale.US,CaptureQuadValidation.ratio(ml)))
            return PageLocator.Page(ml,PageLocator.Source.OUTLINE,"Capture: onnx_ml")
        }
        if(ml != null) AppLog.add("onnx_failed → classical CV: invalid quad")
        val region = runCatching { CapturePaperRegion.detect(bitmap) }
            .onFailure { AppLog.add("Capture paper-surface fallback failed", it) }.getOrNull()
        if (region != null) {
            val touchesFrame = (0..3).any {
                region.x[it] <= 1f || region.y[it] <= 1f ||
                    region.x[it] >= bitmap.width - 2f || region.y[it] >= bitmap.height - 2f
            }
            AppLog.add("Capture corner source: paper_surface; frameContact=$touchesFrame")
            return PageLocator.Page(region, PageLocator.Source.OUTLINE,
                "Capture: paper surface outer hull (not table rules)", clipped = touchesFrame)
        }
        val color=runCatching { saturation(bitmap) }.onFailure {
            AppLog.add("Capture saturation mask failed; trying edge detection",it)
        }.getOrNull()
        if(color != null) {
            AppLog.add("Capture corner source: saturation_mask")
            return PageLocator.Page(color,PageLocator.Source.OUTLINE,"Capture: saturation_mask (اشباع≤45)")
        }
        val colorEdge = runCatching { colorEdges(bitmap) }.onFailure {
            AppLog.add("Color edge fallback failed; retaining existing CV", it)
        }.getOrNull()
        if(colorEdge != null) {
            AppLog.add("Capture corner source: color_canny")
            return PageLocator.Page(colorEdge,PageLocator.Source.OUTLINE,"Capture: color_canny")
        }
        // Existing grayscale detector tries measured outlines before its bright extent fallback.
        val result=DocumentDetector.locate(gray)
        val finalQuad=result.quad?.takeIf {
            val validation=CaptureQuadValidation.validate(it,bitmap.width,bitmap.height)
            AppLog.add(validation.logLine()); validation.accepted
        }
        if(result.quad != null && finalQuad == null) {
            AppLog.add("Capture corner source: none (all candidates rejected)")
            return PageLocator.Page(null,PageLocator.Source.NONE,"Capture: no validated quad; manual review required")
        }
        val source=when(result.kind) {
            DocumentDetector.Kind.EDGE -> "edge"
            DocumentDetector.Kind.EXTENT -> "bright_fallback"
            DocumentDetector.Kind.NONE -> "none (full_frame)"
        }
        AppLog.add("Capture corner source: $source")
        return PageLocator.Page(finalQuad,when(result.kind) {
            DocumentDetector.Kind.EDGE -> PageLocator.Source.OUTLINE
            DocumentDetector.Kind.EXTENT -> PageLocator.Source.EXTENT
            DocumentDetector.Kind.NONE -> PageLocator.Source.NONE
        },result.reason)
    }
}
