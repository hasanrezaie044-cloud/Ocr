package ir.atieh.formocr.pipeline

import org.opencv.android.OpenCVLoader
import org.opencv.core.*
import org.opencv.imgproc.Imgproc
import kotlin.math.*

/** Line-based residual rotation, independent of the paper's perspective quad. */
internal object OpenCvDeskew {
    private val initialized by lazy { OpenCVLoader.initLocal() }
    fun apply(page: Gray): Gray {
        check(initialized) { "OpenCV initialization failed for table deskew" }
        val binary = OpenCvMagicColor.apply(page)
        val src = Mat(page.h, page.w, CvType.CV_8UC1)
        val edges = Mat()
        val lines = Mat()
        val original = Mat(page.h, page.w, CvType.CV_8UC1)
        val result = Mat()
        var rotation: Mat? = null
        try {
            src.put(0, 0, binary.data)
            Imgproc.Canny(src, edges, 50.0, 150.0)
            Imgproc.HoughLinesP(edges, lines, 1.0, Math.PI / 1800.0,
                max(30, page.w / 15), page.w * .20, page.w * .025)
            val angles = mutableListOf<Pair<Double, Double>>()
            for (i in 0 until lines.rows()) {
                val line = lines.get(i, 0) ?: continue
                val dx = line[2] - line[0]
                val dy = line[3] - line[1]
                var angle = Math.toDegrees(atan2(dy, dx))
                if (angle > 90) angle -= 180.0
                if (angle < -90) angle += 180.0
                if (abs(angle) <= 12.0) angles += angle to hypot(dx, dy)
            }
            if (angles.isEmpty()) {
                AppLog.add("Deskew: skipped (only 0 lines, angle=unknown°)")
                return page
            }
            val sorted = angles.sortedBy { it.first }
            val half = sorted.sumOf { it.second } / 2
            var accumulated = 0.0
            val angle = sorted.first { accumulated += it.second; accumulated >= half }.first
            if (!DeskewGuard.accepts(angles.size, angle)) {
                AppLog.add("Deskew: skipped (only ${angles.size} lines, angle=${angle}°)")
                return page
            }
            AppLog.add("صاف‌کردن OpenCV: زاویه=%.3f°، خط=%d".format(angle, angles.size))
            if (abs(angle) <= .3) return page
            // Expanded white canvas preserves corner cells, not a clipped fixed-size rotation.
            val radians = Math.toRadians(angle)
            val width = ceil(page.w * abs(cos(radians)) + page.h * abs(sin(radians))).toInt()
            val height = ceil(page.h * abs(cos(radians)) + page.w * abs(sin(radians))).toInt()
            val matrix = Imgproc.getRotationMatrix2D(Point(page.w / 2.0, page.h / 2.0), angle, 1.0)
            rotation = matrix
            matrix.put(0, 2, matrix.get(0, 2)[0] + (width - page.w) / 2.0)
            matrix.put(1, 2, matrix.get(1, 2)[0] + (height - page.h) / 2.0)
            original.put(0, 0, page.data)
            Imgproc.warpAffine(original, result, matrix, Size(width.toDouble(), height.toDouble()),
                Imgproc.INTER_LINEAR, Core.BORDER_CONSTANT, Scalar(255.0))
            val output = Gray.of(width, height)
            check(result.get(0, 0, output.data) == output.data.size)
            return output
        } finally {
            rotation?.release()
            result.release(); original.release(); lines.release(); edges.release(); src.release()
        }
    }
}
