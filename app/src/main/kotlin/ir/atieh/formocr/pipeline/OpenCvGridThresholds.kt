package ir.atieh.formocr.pipeline

import org.opencv.android.OpenCVLoader
import org.opencv.core.*
import org.opencv.imgproc.Imgproc
import kotlin.math.abs

/** Grid-only retries; does not change page finding, camera capture or OCR preprocessing. */
internal object OpenCvGridThresholds {
    private val initialized by lazy { OpenCVLoader.initLocal() }
    fun each(page: Gray, consume: (String, Gray) -> Unit) {
        check(initialized)
        val source = Mat(page.h, page.w, CvType.CV_8UC1)
        val mask = Mat(); val horizontal = Mat(); val vertical = Mat(); val cleaned = Mat(); val edges = Mat(); val lines = Mat()
        val kernel = Imgproc.getStructuringElement(Imgproc.MORPH_RECT, Size(50.0, 1.0))
        val verticalKernel = Imgproc.getStructuringElement(Imgproc.MORPH_RECT, Size(1.0, 20.0))
        try {
            source.put(0, 0, page.data)
            for(c in listOf(10.0, 15.0, 5.0, null)) {
                if(c == null) Imgproc.threshold(source, mask, 0.0, 255.0, Imgproc.THRESH_BINARY_INV or Imgproc.THRESH_OTSU)
                else Imgproc.adaptiveThreshold(source, mask, 255.0, Imgproc.ADAPTIVE_THRESH_GAUSSIAN_C, Imgproc.THRESH_BINARY_INV, 15, c)
                // A wider opening removes text strokes; retain vertical ink for column fitting.
                Imgproc.morphologyEx(mask, horizontal, Imgproc.MORPH_OPEN, kernel)
                Imgproc.morphologyEx(mask, vertical, Imgproc.MORPH_OPEN, verticalKernel)
                Core.bitwise_or(horizontal, vertical, cleaned)
                val bytes = ByteArray(page.w * page.h)
                cleaned.get(0, 0, bytes)
                consume(if(c == null) "Otsu" else "Gaussian C=$c", Gray(page.w, page.h, bytes))
            }
            Imgproc.Canny(source, edges, 50.0, 150.0)
            Imgproc.HoughLinesP(edges, lines, 1.0, Math.PI / 1800.0, 40, page.w * .30, page.w * .03)
            val ys = mutableListOf<Int>()
            val candidates = (0 until lines.rows()).mapNotNull { lines.get(it, 0) }
                .filter { abs(it[3]-it[1]) <= abs(it[2]-it[0]) * .025 }
                .sortedBy { (it[1]+it[3])/2 }
            for(line in candidates) {
                val y = ((line[1]+line[3])/2).toInt()
                if(ys.any { abs(it-y) <= 5 }) continue
                ys += y
                Imgproc.line(mask, Point(line[0], line[1]), Point(line[2], line[3]), Scalar(255.0), 2)
            }
            val bytes = ByteArray(page.w * page.h); mask.get(0, 0, bytes)
            consume("Otsu + Canny(50,150)/Hough (${ys.size} clustered lines)", Gray(page.w, page.h, bytes))
        } finally { verticalKernel.release(); cleaned.release(); vertical.release(); kernel.release(); lines.release(); edges.release(); horizontal.release(); mask.release(); source.release() }
    }
}
