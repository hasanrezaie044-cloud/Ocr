package ir.atieh.formocr.research

import org.opencv.android.OpenCVLoader
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfFloat
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import org.opencv.objdetect.HOGDescriptor

/** Instrumentation-only adapter. No production call sites or model fallback. */
internal class AndroidBinaryGlyphFeatures {
    init { check(OpenCVLoader.initLocal()) { "OpenCV initialization failed" } }

    // Match Python OpenCV4.10 HOGDescriptor explicitly, not platform defaults.
    private val hog = HOGDescriptor(
        Size(32.0, 32.0), Size(16.0, 16.0), Size(8.0, 8.0), Size(8.0, 8.0),
        9, 1, -1.0, HOGDescriptor.L2Hys, 0.2, false, 64, false
    )

    data class Features(val frame: ByteArray, val hog: FloatArray)

    fun extract(width: Int, height: Int, gray: ByteArray): Features? {
        val frame = BinaryGlyphFrame.prepare(width, height, gray) { bytes, w, h, rw, rh ->
            val source = Mat(h, w, CvType.CV_8UC1)
            val resized = Mat()
            try {
                source.put(0, 0, bytes)
                Imgproc.resize(source, resized, Size(rw.toDouble(), rh.toDouble()), 0.0, 0.0, Imgproc.INTER_LINEAR)
                ByteArray(rw * rh).also { check(resized.get(0, 0, it) == it.size) }
            } finally {
                resized.release()
                source.release()
            }
        } ?: return null
        val image = Mat(32, 32, CvType.CV_8UC1)
        val descriptor = MatOfFloat()
        try {
            image.put(0, 0, frame)
            hog.compute(image, descriptor)
            val values = descriptor.toArray()
            check(values.size == BinaryDateSvm.FEATURES)
            check(values.all { it.isFinite() })
            return Features(frame, values)
        } finally {
            descriptor.release()
            image.release()
        }
    }
}
