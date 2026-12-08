package ir.atieh.formocr.pipeline

import com.sun.jna.Library
import com.sun.jna.Pointer

/**
 * Minimal JNA binding to the Tesseract 4/5 C API.
 *
 * Android has shipped `libtesseract.so` in the platform image since API 24, so
 * the app can drive the system engine instead of bundling a 20 MB fork.  Only
 * the handful of entry points we need are declared; anything else is unused
 * weight.
 *
 * The binding is defensive by design: if the platform library is missing or a
 * symbol cannot be resolved, [available] becomes false and callers fall back to
 * the digit reader plus manual review rather than crashing.
 */
internal interface TesseractC : Library {

    fun TessVersion(): String

    fun TessBaseAPICreate(): Pointer

    fun TessBaseAPIInit3(handle: Pointer, datapath: String?, language: String?): Int

    fun TessBaseAPIEnd(handle: Pointer)

    fun TessBaseAPIDelete(handle: Pointer)

    fun TessBaseAPISetImage(
        handle: Pointer,
        imagedata: ByteArray,
        width: Int,
        height: Int,
        bytesPerPixel: Int,
        bytesPerLine: Int
    )

    fun TessBaseAPISetSourceResolution(handle: Pointer, ppi: Int)

    fun TessBaseAPISetPageSegMode(handle: Pointer, mode: Int)

    fun TessBaseAPIGetUTF8Text(handle: Pointer): Pointer

    fun TessDeleteText(text: Pointer)

    fun TessBaseAPIClear(handle: Pointer)
}

internal interface LeptonicaC : Library {
    fun pixRead(filename: String): Pointer
}

/**
 * Thin wrapper around one Tesseract instance.
 *
 * `psm` (page segmentation mode) 7 is SINGLE_LINE: every call is a single table
 * cell, never a page, because whole-page recognition of a ruled Persian table
 * collapses rows together and was measured to be far worse.
 */
class TextEngine private constructor(
    private val api: TesseractC,
    private val handle: Pointer
) : AutoCloseable {

    companion object {
        /** PSM_SINGLE_LINE */
        const val PSM_SINGLE_LINE = 7
        /** PSM_RAW_LINE */
        const val PSM_RAW_LINE = 13

        @Volatile
        private var cached: TextEngine? = null
        @Volatile
        private var failure: String? = null

        val error: String? get() = failure

        /**
         * @param tessdataDir directory holding `fas.traineddata`
         * @param lang        traineddata language, `fas` (Persian) by default
         */
        fun open(tessdataDir: String, lang: String = "fas"): TextEngine? {
            cached?.let { return it }
            if (failure != null) return null
            synchronized(this) {
                cached?.let { return it }
                try {
                    val lib = com.sun.jna.Native.load("tesseract", TesseractC::class.java)
                    val h = lib.TessBaseAPICreate()
                    val rc = lib.TessBaseAPIInit3(h, tessdataDir, lang)
                    if (rc != 0) {
                        lib.TessBaseAPIDelete(h)
                        failure = "TessBaseAPIInit3 failed (rc=$rc) with lang=$lang at $tessdataDir"
                        return null
                    }
                    lib.TessBaseAPISetPageSegMode(h, PSM_SINGLE_LINE)
                    val e = TextEngine(lib, h)
                    cached = e
                    return e
                } catch (t: Throwable) {
                    failure = (t.message ?: t.javaClass.simpleName)
                    return null
                }
            }
        }
    }

    /** @return recognised text, or null when nothing was read. */
    fun readLine(gray: Gray): String? {
        api.TessBaseAPISetImage(handle, gray.data, gray.w, gray.h, 1, gray.w)
        api.TessBaseAPISetSourceResolution(handle, 300)
        val p = api.TessBaseAPIGetUTF8Text(handle) ?: return null
        return try {
            val s = p.getString(0, "UTF-8")
            api.TessDeleteText(p)
            s.trim().ifEmpty { null }
        } catch (t: Throwable) {
            null
        } finally {
            api.TessBaseAPIClear(handle)
        }
    }

    override fun close() {
        api.TessBaseAPIEnd(handle)
        api.TessBaseAPIDelete(handle)
    }
}
