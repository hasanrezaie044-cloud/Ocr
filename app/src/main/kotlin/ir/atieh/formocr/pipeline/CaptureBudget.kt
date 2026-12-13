package ir.atieh.formocr.pipeline

/**
 * Chooses the working width of a camera capture from the heap the phone
 * actually gave the app.
 *
 * ## Why this is not a constant any more
 * The capture path decoded the JPEG at the sensor's full size, copied it to
 * rotate it, scaled it to 2600 px and only then converted it to greyscale.  On a
 * 4080x3060 sensor that is, at peak:
 *
 * ```
 * ARGB bitmap 4080x3060      49 MB
 * rotated copy               49 MB
 * scaled bitmap 2600x1950    20 MB
 * greyscale page              5 MB
 * ```
 *
 * 123 MB of allocation for one press, before the scan pipeline adds its own
 * warp buffers and the OCR stage keeps four deskewed copies of the page.  The
 * 1.5.1 device report shows what that costs: after a camera scan the app "گیر
 * میکند و کار نمیکند تا حافظهٔ پنهان را پاک کنم" — a heap that thrashes, then a
 * process the system kills and a cache the user clears.  A 512 MB heap is not
 * the constraint; allocating a third of it in three copies of the same frame is.
 *
 * ## What this does
 * The decode is now performed *at* the working size (see the capture path), so
 * the peak is a function of the width alone.  This object answers one question
 * for that: given the heap and the sensor, what is the largest width whose
 * estimated peak still fits in a third of it?  A third, not all of it, because
 * the scan pipeline, the OCR stage and the Compose UI all allocate while this
 * frame is still alive.
 *
 * Nothing here is device-specific: the answer is derived from
 * `Runtime.maxMemory()` and the source dimensions, both of which are known
 * before the decode starts (JPEG headers carry the size).
 */
object CaptureBudget {

    /**
     * Bytes allocated per *destination* pixel by the decode path.
     *
     * 4 for the ARGB bitmap the decoder returns, 4 for the packed-int buffer
     * that reads its pixels out, 1 for the greyscale page those become.  The
     * two colour buffers are short-lived — the bitmap is recycled as soon as the
     * pixels are read — but both exist at the same instant, which is what a peak
     * estimate has to model.
     */
    const val BYTES_PER_PIXEL = 9.0

    /** Share of the heap this stage may occupy at its peak. */
    const val HEAP_SHARE = 3.0

    /** Below this the page is too coarse for 11 columns; never go lower. */
    const val MIN_WIDTH = 1200

    /**
     * Widths tried, widest first.  Steps, not a continuous function: a phone's
     * heap either fits 2600 or it does not, and a width like 2437 buys nothing
     * while making the log impossible to compare across devices.
     */
    private val STEPS = intArrayOf(2600, 2400, 2200, 2000, 1800, 1600, 1400, MIN_WIDTH)

    /**
     * @param maxHeapBytes `Runtime.getRuntime().maxMemory()`
     * @param sourceW/sourceH the capture's own size, from its header
     * @param preferred the width the pipeline is tuned for (2600)
     * @return the width to decode at, never larger than [preferred] nor than
     *   the source itself; [MIN_WIDTH] as a floor even if the estimate says
     *   otherwise, because a capture that cannot be read is worse than one that
     *   might run out of memory
     */
    fun workingWidth(
        maxHeapBytes: Long,
        sourceW: Int,
        sourceH: Int,
        preferred: Int = ScanPipeline.CAPTURE_WORKING_WIDTH
    ): Int {
        val ceiling = minOf(preferred, maxOf(MIN_WIDTH, sourceW))
        val budget = (maxHeapBytes / HEAP_SHARE).toLong()
        for (w in STEPS) {
            if (w > ceiling) continue
            if (peakBytes(w, sourceW, sourceH) <= budget) return w
        }
        return minOf(ceiling, MIN_WIDTH)
    }

    /**
     * Peak bytes of decoding a [width]-wide copy of a [sourceW]x[sourceH]
     * capture, including the source-scaled greyscale page.
     */
    fun peakBytes(width: Int, sourceW: Int, sourceH: Int): Long {
        if (sourceW <= 0 || sourceH <= 0) return 0
        val w = width.coerceAtMost(sourceW).coerceAtLeast(1)
        val h = (sourceH.toLong() * w / sourceW).coerceAtLeast(1)
        return (w.toDouble() * h * BYTES_PER_PIXEL).toLong()
    }

    /** Human-readable line for the diagnostics log. */
    fun describe(maxHeapBytes: Long, sourceW: Int, sourceH: Int, chosen: Int): String {
        val mb = maxHeapBytes / (1024 * 1024)
        val peakMb = peakBytes(chosen, sourceW, sourceH) / (1024 * 1024)
        return "عکس: بودجهٔ حافظه — هیپ=${mb}MB، ورودی=${sourceW}x$sourceH، " +
            "عرض پردازش=${chosen}px، اوج تقریبی=${peakMb}MB"
    }
}
