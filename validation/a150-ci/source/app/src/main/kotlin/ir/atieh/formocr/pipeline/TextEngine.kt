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
    private val language: String,
    private val captureIdentity:String
) : AutoCloseable {

    companion object {
        /** PSM_SINGLE_LINE */
        const val PSM_SINGLE_LINE = TessBaseAPI.PageSegMode.PSM_SINGLE_LINE
        /** PSM_RAW_LINE */
        const val PSM_RAW_LINE = TessBaseAPI.PageSegMode.PSM_RAW_LINE
        /**
         * PSM_SPARSE_TEXT — finds as much text as possible in no particular
         * order.  Used to settle whether the top or the bottom band of a page
         * carries the header text (orientation adjudication), where a
         * line-oriented mode would collapse the band into one line.
         */
        const val PSM_SPARSE_TEXT = TessBaseAPI.PageSegMode.PSM_SPARSE_TEXT

        /**
         * PSM_SINGLE_CHAR — the image holds exactly one glyph.  Used by the
         * structural date reader, which segments a date cell into its ten
         * glyphs itself and asks Tesseract only what each isolated glyph is.
         * Opened with a Persian-digit whitelist.
         */
        const val PSM_SINGLE_CHAR = TessBaseAPI.PageSegMode.PSM_SINGLE_CHAR

        @Volatile
        private var cached: TextEngine? = null

        @Volatile
        private var failure: String? = null

        @Volatile
        private var sparseCached: TextEngine? = null

        @Volatile
        private var sparseFailure: String? = null

        @Volatile
        private var charCached: TextEngine? = null

        @Volatile
        private var charFailure: String? = null

        /** Why the engine is unavailable, or null when it initialized. */
        val error: String? get() = failure

        /** Why the sparse-text engine is unavailable, or null when it initialized. */
        val sparseError: String? get() = sparseFailure

        /** Why the single-char engine is unavailable, or null when it initialized. */
        val singleCharError: String? get() = charFailure

        /**
         * @param datapath the directory that *contains* `tessdata/`, i.e. the
         *   parent of the folder holding `fas.traineddata`.  Tesseract appends
         *   `tessdata/<lang>.traineddata` itself, so passing the inner
         *   `tessdata/` directory looks for `tessdata/tessdata/...` and fails.
         *   This is the most common integration error with this API and it only
         *   surfaces as an init failure at runtime, so the name says `datapath`
         *   rather than `tessdataDir` to stop it happening again.
         * @param lang traineddata language, `fas` (Persian) by default
         */
        fun open(datapath: String, lang: String = "fas"): TextEngine? =
            openInternal(datapath, lang, PSM_SINGLE_LINE, single = true)

        /**
         * A second instance in PSM_SPARSE_TEXT for whole-band reading (the
         * orientation adjudicator OCRs the top/bottom strips of a page to
         * decide which way up it goes).  Lazily created because it is only
         * needed when the lattice orientation is ambiguous.
         */
        fun openSparse(datapath: String, lang: String = "fas"): TextEngine? =
            openInternal(datapath, lang, PSM_SPARSE_TEXT, single = false)

        /**
         * A third instance in PSM_SINGLE_CHAR with a Persian-digit whitelist,
         * for the structural date reader: it finds the glyph boundaries
         * itself, so Tesseract only answers "which digit is this".
         */
        fun openSingleChar(datapath: String, lang: String = "fas"): TextEngine? =
            openInternal(datapath, lang, PSM_SINGLE_CHAR, single = false, charMode = true)

        private fun openInternal(datapath: String, lang: String, psm: Int, single: Boolean, charMode: Boolean = false): TextEngine? {
            val char = charMode
            if (char) { charCached?.let { return it }; if (charFailure != null) return null }
            else if (single) { cached?.let { return it }; if (failure != null) return null }
            else { sparseCached?.let { return it }; if (sparseFailure != null) return null }
            synchronized(this) {
                if (char) { charCached?.let { return it }; if (charFailure != null) return null }
                else if (single) { cached?.let { return it }; if (failure != null) return null }
                else { sparseCached?.let { return it }; if (sparseFailure != null) return null }
                try {
                    val api = TessBaseAPI()
                    val ok = api.init(datapath, lang)
                    if (!ok) {
                        runCatching { api.recycle() }
                        val why = "Tesseract could not load '$lang' from $datapath " +
                            "(expected $datapath/tessdata/$lang.traineddata)"
                        if (char) charFailure = why else if (single) failure = why else sparseFailure = why
                        return null
                    }
                    api.setPageSegMode(psm)
                    if (char) {
                        // Only Persian digits: the structural reader asks for
                        // exactly one glyph and must not get noise back.
                        api.setVariable(TessBaseAPI.VAR_CHAR_WHITELIST, "۰۱۲۳۴۵۶۷۸۹")
                    }
                    val identity=runCatching { "lang=$lang; psm=$psm; sha256="+ir.atieh.formocr.safety.EvidenceCapture.bytes(java.io.File(datapath,"tessdata/$lang.traineddata").readBytes()) }.getOrDefault("lang=$lang; psm=$psm; modelHash=UNKNOWN")
                    val e = TextEngine(api, lang, identity)
                    if (char) charCached = e else if (single) cached = e else sparseCached = e
                    return e
                } catch (t: Throwable) {
                    val why = (t.message ?: t.javaClass.simpleName)
                    if (char) charFailure = why else if (single) failure = why else sparseFailure = why
                    return null
                }
            }
        }
        // Note: there is no setSourceResolution() on this wrapper.  The cells
        // are rendered to a controlled pixel size before recognition
        // (TextReader resizes to ~40 px cap height), so Tesseract's own
        // resolution guess is not needed.
    }

    /** @return recognised text, or null when nothing was read. */
    @Synchronized
    fun readLine(gray: Gray): String? = readScored(gray)?.text

    /**
     * The same reading with Tesseract's mean confidence, 0..1.
     *
     * `meanConfidence()` is read *before* `clear()`, because it describes the
     * last recognition.  A zero means the engine produced no scored word at all
     * (it returns 0 both for "nothing" and for a genuinely low score), so zero is
     * reported as "no claim" rather than as certainty of failure.
     */
    @Synchronized
    fun readScored(gray: Gray): LineReader.Scored? = ir.atieh.formocr.safety.EvidenceCapture.line("tesseract:$captureIdentity",gray) { readScoredEvidenceBody(gray) }

    private fun readScoredEvidenceBody(gray: Gray): LineReader.Scored? {
        var stage = "set-image"
        return try {
            // Tesseract needs 8-bit greyscale with one byte per pixel, which is
            // exactly what Gray holds.  Width is the stride.
            api.setImage(gray.data, gray.w, gray.h, 1, gray.w)
            stage = "read-text"
            val nativeText = api.getUTF8Text()
            val text = nativeText?.trim()?.ifEmpty { null }
            stage = "read-confidence"
            val confidence = if (text == null) 0 else api.meanConfidence()
            ir.atieh.formocr.safety.EvidenceCapture.text("tesseract", "NATIVE_UTF8_BEFORE_TRIM",gray,nativeText,if(text!=null && confidence in 1..100)confidence/100f else null,captureIdentity)
            stage = "clear"
            api.clear()
            if (text == null) null
            else LineReader.Scored(text, if (confidence in 1..100) confidence / 100f else null)
        } catch (cancelled: java.util.concurrent.CancellationException) {
            throw cancelled
        } catch (t: Throwable) {
            // No exception message, image or text: distinguish failure from a
            // legitimate empty reading without exposing arbitrary native text.
            try {
                AppLog.add("text-engine-read-failed stage=$stage type=${t.javaClass.name.take(96)} input=${gray.w}x${gray.h}")
            } catch (cancelled: java.util.concurrent.CancellationException) {
                throw cancelled
            } catch (_: Exception) { /* diagnostic failure must not replace abstention */ }
            null
        }
    }

    override fun close() {
        runCatching { api.recycle() }
        if (cached === this) cached = null
    }

    val languageTag: String get() = language

    /**
     * The linked engine's own version string, e.g. "5.5.1".
     *
     * Resolved from the live instance rather than a static call: the wrapper
     * only exposes `getVersion()` on a handle, so asking an uninitialised
     * engine is not possible and the diagnostics screen reports "نامشخص"
     * instead when the engine never started.
     */
    fun version(): String = try {
        api.getVersion()
    } catch (t: Throwable) {
        "?"
    }
}
