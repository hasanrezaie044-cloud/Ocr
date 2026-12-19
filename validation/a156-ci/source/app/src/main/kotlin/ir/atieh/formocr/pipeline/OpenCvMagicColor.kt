package ir.atieh.formocr.pipeline

import org.opencv.android.OpenCVLoader
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.imgproc.Imgproc

/** Native OCR preprocessing, independent of the SDK's bypassed crop/edit flow. */
internal object OpenCvMagicColor {
    private val initialized: Boolean by lazy { OpenCVLoader.initLocal() }

    fun apply(page: Gray): Gray {
        require(page.w > 0 && page.h > 0)
        if (GaussianAdaptiveThreshold.isBinary(page)) return page
        check(initialized) { "OpenCV initialization failed for OCR preprocessing" }
        // The app has already converted RGBA to Gray using luminance weights.
        // Feeding CV_8UC1 here avoids a redundant COLOR_RGBA2GRAY conversion.
        val gray = Mat(page.h, page.w, CvType.CV_8UC1)
        val binary = Mat()
        try {
            gray.put(0, 0, page.data)
            Imgproc.adaptiveThreshold(
                gray, binary, 255.0,
                Imgproc.ADAPTIVE_THRESH_GAUSSIAN_C, Imgproc.THRESH_BINARY,
                15, 10.0
            )
            val result = Gray.of(page.w, page.h)
            check(binary.get(0, 0, result.data) == result.data.size) { "Incomplete binary OCR image" }
            return result
        } finally {
            binary.release()
            gray.release()
        }
    }
}
