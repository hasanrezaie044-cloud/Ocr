package ir.atieh.formocr.pipeline

import com.googlecode.tesseract.android.TessBaseAPI

/**
 * Thin wrapper around one Tesseract instance.
 *
 * Tesseract is not part of Android.  The engine is the `libtesseract.so` /
 * `libtess.so` pair that Tesseract4Android compiles into this APK, so
 * recognition works on a phone with no network and no system OCR service.
 *
 * `psm` (page segmentation mode) 7 is SINGLE_LINE: every call is a single table
 * cell, never a page, because whole-page recognition of a ruled Persian table
 * collapses rows together and was measured to be far worse.
 *
 * Everything here is defensive.  Creating the engine can fail (a corrupt
 * traineddata, a device where the native library will not load), and the app
 * must still start and still read the numeric columns, so failure is recorded
 * in [error] and callers fall back to leaving text cells for manual review.
 */
class TextEngine private constructor(
    private val api: TessBaseAPI,
    private val language: String
) : AutoCloseable {

    companion object {
        /** PSM_SINGLE_LINE */
        const val PSM_SINGLE_LINE = TessBaseAPI.PageSegMode.PSM_SINGLE_LINE
        /** PSM_RAW_LINE */
        const val PSM_RAW_LINE = TessBaseAPI.PageSegMode.PSM_RAW_LINE

        @Volatile
        private var cached: TextEngine? = null

        @Volatile
        private var failure: String? = null

        /** Why the engine is unavailable, or null when it initialized. */
        val error: String? get() = failure

        /**
         * @param tessdataDir a directory containing `fas.traineddata`.  Tesseract
         *   wants the *parent* of `tessdata`, so callers pass the tessdata
         *   directory and it is trimmed here -- passing the wrong level is the
         *   most common integration error with this API and it only shows up as
         *   an init failure at runtime.
         * @param lang        traineddata language, `fas` (Persian) by default
         */
        fun open(tessdataDir: String, lang: String = "fas"): TextEngine? {
            cached?.let { return it }
            if (failure != null) return null
            synchronized(this) {
                cached?.let { return it }
                try {
                    val api = TessBaseAPI()
                    val ok = api.init(tessdataDir, lang)
                    if (!ok) {
                        runCatching { api.recycle() }
                        failure = "Tesseract could not load '$lang' from $tessdataDir " +
                            "(is $lang.traineddata there, and is the directory the parent of tessdata/?)"
                        return null
                    }
                    api.pageSegMode = PSM_SINGLE_LINE
                    // The form is printed, not a photo of a screen: telling
                    // Tesseract the source resolution stops it from guessing.
                    api.setSourceResolution(300)
                    val e = TextEngine(api, lang)
                    cached = e
                    return e
                } catch (t: Throwable) {
                    // UnsatisfiedLinkError lands here when the native library is
                    // missing for this ABI, which is a real deployment failure
                    // and must be visible rather than swallowed.
                    failure = (t.message ?: t.javaClass.simpleName)
                    return null
                }
            }
        }
    }

    /** @return recognised text, or null when nothing was read. */
    fun readLine(gray: Gray): String? {
        return try {
            // Tesseract needs 8-bit greyscale with one byte per pixel, which is
            // exactly what Gray holds.  Width is the stride.
            api.setImage(gray.data, gray.w, gray.h, 1, gray.w)
            val text = api.utF8Text
            api.clear()
            text?.trim()?.ifEmpty { null }
        } catch (t: Throwable) {
            null
        }
    }

    override fun close() {
        runCatching { api.recycle() }
        if (cached === this) cached = null
    }

    val languageTag: String get() = language
}
