package ir.atieh.formocr.pipeline

import android.graphics.Bitmap
import org.opencv.android.OpenCVLoader
import org.opencv.core.*
import org.opencv.imgproc.Imgproc

/** Still-image only: connect the paper surface across printed rules before
 * fitting its outer hull. Never treat the table's internal lines as page edges. */
internal object CapturePaperRegion {
    fun detect(bitmap: Bitmap): DocumentDetector.Quad? {
        check(OpenCVLoader.initLocal())
        val scale = minOf(1.0, 900.0 / maxOf(bitmap.width, bitmap.height))
        val w = (bitmap.width * scale).toInt().coerceAtLeast(3)
        val h = (bitmap.height * scale).toInt().coerceAtLeast(3)
        val small = Bitmap.createScaledBitmap(bitmap, w, h, true)
        try {
            val pixels = IntArray(w * h)
            small.getPixels(pixels, 0, w, 0, 0, w, h)
            val gray = ImageOps.fromArgb(pixels, w, h)
            val q = detectGray(gray) ?: return null
            return DocumentDetector.Quad(
                FloatArray(4) { q.x[it] * (bitmap.width - 1f) / (w - 1) },
                FloatArray(4) { q.y[it] * (bitmap.height - 1f) / (h - 1) }
            )
        } finally { if (small !== bitmap) small.recycle() }
    }

    /** Shared native core for instrumentation fixtures; no preview dependencies. */
    fun detectGray(gray: Gray): DocumentDetector.Quad? {
        check(OpenCVLoader.initLocal())
        val src = Mat(gray.h, gray.w, CvType.CV_8UC1)
        val blurred = Mat(); val mask = Mat(); val hierarchy = Mat()
        val kernel = Imgproc.getStructuringElement(Imgproc.MORPH_RECT, Size(9.0, 9.0))
        val contours = mutableListOf<MatOfPoint>()
        var best: DocumentDetector.Quad? = null
        var bestArea = 0.0
        try {
            src.put(0, 0, gray.data)
            Imgproc.GaussianBlur(src, blurred, Size(5.0, 5.0), 0.0)
            for (level in listOf(140.0, 160.0, 180.0, 200.0)) {
                contours.forEach { it.release() }; contours.clear()
                Imgproc.threshold(blurred, mask, level, 255.0, Imgproc.THRESH_BINARY)
                Imgproc.morphologyEx(mask, mask, Imgproc.MORPH_CLOSE, kernel)
                Imgproc.findContours(mask, contours, hierarchy, Imgproc.RETR_EXTERNAL, Imgproc.CHAIN_APPROX_SIMPLE)
                for (contour in contours) {
                    val area = Imgproc.contourArea(contour)
                    if (area / (gray.w.toDouble() * gray.h) !in .15.. .95 || area <= bestArea) continue
                    val indices = MatOfInt(); val hull = MatOfPoint2f(); val approx = MatOfPoint2f()
                    try {
                        Imgproc.convexHull(contour, indices)
                        val points = contour.toArray()
                        hull.fromArray(*indices.toArray().map { points[it] }.toTypedArray())
                        val hullArea = Imgproc.contourArea(hull)
                        if (hullArea <= 0 || area / hullArea < .90) continue
                        Imgproc.approxPolyDP(hull, approx, .02 * Imgproc.arcLength(hull, true), true)
                        val corners = approx.toArray()
                        if (corners.size != 4) continue
                        val q = CaptureQuadValidation.ordered(corners.map { it.x to it.y }) ?: continue
                        if (!CaptureQuadValidation.validate(q, gray.w, gray.h).accepted) continue
                        best = q; bestArea = area
                    } finally { indices.release(); hull.release(); approx.release() }
                }
            }
            return best
        } finally {
            contours.forEach { it.release() }; kernel.release(); hierarchy.release()
            mask.release(); blurred.release(); src.release()
        }
    }
}
