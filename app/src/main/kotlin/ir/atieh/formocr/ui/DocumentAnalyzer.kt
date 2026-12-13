package ir.atieh.formocr.ui

import android.graphics.Bitmap
import android.graphics.Matrix
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import ir.atieh.formocr.pipeline.AppLog
import ir.atieh.formocr.pipeline.DocumentDetector
import ir.atieh.formocr.pipeline.FormGridDetector
import ir.atieh.formocr.pipeline.PageColorMask
import ir.atieh.formocr.pipeline.TableAnchoredPage
import ir.atieh.formocr.pipeline.Gray
import ir.atieh.formocr.pipeline.ImageOps
import ir.atieh.formocr.pipeline.LiveDocumentGuard
import ir.atieh.formocr.pipeline.PaperGate
import ir.atieh.formocr.pipeline.ScanQuality
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * What the live overlay is currently telling the user.
 *
 * These are separate states rather than independent flags because the trace has
 * to be honest: "table found" must never be shown on the strength of the phone
 * being level, and "document found" must never be inferred from the level
 * sensor.  Each value below is produced by an actual result from
 * [DocumentDetector] on an actual camera frame.
 */
enum class ScanStage {
    SEARCHING_DOCUMENT,
    DOCUMENT_FOUND,
    SEARCHING_TABLE,
    TABLE_FOUND,
    READY
}

/**
 * Immutable snapshot of one analysis result, in **preview widget coordinates**.
 *
 * Converting to widget coordinates inside the analyser rather than in the
 * composable keeps the rotation/translation logic in one place, and means the
 * overlay never has to know how CameraX cropped the frame.
 */
data class ScanOverlay(
    val documentQuad: FloatArray?,   // 8 floats, TL TR BR BL, or null
    val tableQuad: FloatArray?,      // 8 floats, TL TR BR BL, or null
    val stage: ScanStage,
    val tableRows: Int = 0,
    val tableCols: Int = 0,
    /**
     * The page quad in *analysis-frame* coordinates, together with that
     * frame's size.  The camera converts it to capture coordinates and hands it
     * to [ir.atieh.formocr.pipeline.ScanPipeline] as a hint, so the still is not
     * detected from scratch after a lock the preview already had.
     */
    val frameQuad: FloatArray? = null,
    val frameW: Int = 0,
    val frameH: Int = 0,
    /**
     * The page outline was *inferred from the printed table*, not measured on
     * the sheet's own edge ([ir.atieh.formocr.pipeline.TableAnchoredPage]).
     * Drawn dashed and described as an estimate: on a white sheet on a white
     * floor this is the only evidence available, but it is not the page edge.
     */
    val documentEstimated: Boolean = false,
    /**
     * The measured outline passed [PaperGate]: it is paper, not a carpet fold.
     * Null when there is no outline at all.
     *
     * This is what colours the outline and what arms auto capture.  It is not
     * what decides whether the outline is *drawn* -- a measured quad is always
     * drawn, because the user is aiming at it.
     */
    val documentValid: Boolean? = null,
    /** Share of the analysis frame the document quad covers, 0..1. */
    val documentArea: Float = 0f,
    /**
     * How the quad was arrived at.  Only [DocumentDetector.Kind.EDGE] may be
     * drawn as a measured outline; an extent crop is a box around the bright
     * region, which on white paper over light wood is the paper **and** the wood.
     */
    val documentKind: DocumentDetector.Kind = DocumentDetector.Kind.NONE,
    /** Measured capture quality of this frame (blur, light, glare, shadow). */
    val quality: ScanQuality.Quality? = null,
    /** Mean frame-to-frame difference; a large value means the phone moves. */
    val motion: Double = 0.0
) {
    /** True when the document outline has locked onto something stable. */
    val documentStable: Boolean get() = documentQuad != null

    companion object {
        val EMPTY = ScanOverlay(null, null, ScanStage.SEARCHING_DOCUMENT)
    }
}

/**
 * Analyses camera frames to find the sheet and the table inside it, live.
 *
 * Three requirements shape this design:
 *
 *  * **It must not slow the preview down.** Frames are sampled -- one analysis
 *    at a time, and never more often than [MIN_INTERVAL_MS] apart.  CameraX
 *    delivers a new frame every 33 ms; running edge detection on all of them
 *    would starve the preview on a mid-range phone.  Analysis additionally runs
 *    at a fixed small width, so the cost does not grow with the sensor's
 *    megapixels.
 *
 *  * **The outline must not jitter.** A raw detection per frame jumps by tens
 *    of pixels as the threshold happens to change.  Detections are smoothed
 *    against the previous one both in time (exponential) and by a confidence
 *    rule: a new quad is accepted only when it agrees broadly with the old one,
 *    otherwise it has to be reported twice before it is believed.  A single
 *    wild frame can therefore never drag the outline across the screen.
 *
 *  * **Nothing is shown that was not measured.** If detection fails, the overlay
 *    clears rather than leaving a stale green box on screen.  A stale box is
 *    worse than none: the user aims at it and the capture then fails.
 */
class DocumentAnalyzer(
    private val listener: (ScanOverlay) -> Unit
) : ImageAnalysis.Analyzer {

    /**
     * Size of the preview widget, in the same pixels Compose draws in.
     *
     * CameraX fills that widget with FILL_CENTER, so the camera frame is scaled
     * to *cover* it and the overflow is cropped.  Mapping frame pixels to widget
     * pixels therefore needs the scale factor and the crop offset, both derived
     * from the two aspect ratios.  Without this the outlines are drawn at the
     * analyser resolution in widget space -- a box a few centimetres across in
     * the top-left corner -- which looks exactly like "detection is broken".
     */
    @Volatile
    var widgetWidth: Int = 0

    @Volatile
    var widgetHeight: Int = 0

    /** One analysis in flight at a time; a second frame is dropped, not queued. */
    private val busy = AtomicBoolean(false)

    private var lastRunAt = 0L

    // --- temporal state -----------------------------------------------------
    private var smoothed: FloatArray? = null
    /** Consecutive frames a candidate has agreed with the smoothed quad. */
    private var agreement = 0
    /** A pending candidate that did not yet agree with the smoothed quad. */
    private var candidate: FloatArray? = null
    private var candidateCount = 0

    private var smoothedTable: FloatArray? = null
    private var lastStage = ScanStage.SEARCHING_DOCUMENT

    /**
     * Why the last frame produced the outline it did.
     *
     * The camera tells the user one short sentence; this is the sentence that
     * goes to the event log.  "No outline" used to be the whole story, which is
     * unfixable from a screenshot, and the three causes (no paper, paper filling
     * the frame, outline failed the geometry tests) have different fixes.
     */
    @Volatile
    var lastReason: String = ""
        private set
    private var lastTableRows = 0
    private var lastTableCols = 0

    /** Previous analysis frame, for the motion measurement. */
    private var previousFrame: Gray? = null

    /** Latest quality measurement, kept so the camera can read it on demand. */
    @Volatile
    var lastQuality: ScanQuality.Quality? = null
    /**
     * Per-pixel saturation of the frame being analysed, in the *rotated*
     * coordinates the listener receives.  Kept only for the colour fallback; it
     * is one byte per pixel, 300 KB at 640x480, and it is reused (not copied)
     * across frames.
     */
    private var saturation: ByteArray? = null
        private set

    override fun analyze(image: ImageProxy) {
        val now = System.currentTimeMillis()
        if (now - lastRunAt < MIN_INTERVAL_MS) {
            image.close()
            return
        }
        if (!busy.compareAndSet(false, true)) {
            image.close()
            return
        }
        lastRunAt = now
        try {
            val rotation = image.imageInfo.rotationDegrees
            val gray = toGray(image) ?: run {
                listener(
                    ScanOverlay(
                        smoothed, smoothedTable, lastStage,
                        quality = lastQuality
                    )
                )
                return
            }
            saturation = toSaturation(image, rotation, gray.w, gray.h)
            analyzeGray(gray, rotation)
        } catch (t: Throwable) {
            // A crash here would take the preview down with it.  The analysis
            // path is best-effort by design: the shutter still works without it.
            AppLog.add("تحلیل زندهٔ دوربین ناموفق", t)
            listener(ScanOverlay(null, null, ScanStage.SEARCHING_DOCUMENT))
        } finally {
            busy.set(false)
            image.close()
        }
    }

    private fun analyzeGray(gray: Gray, rotation: Int = 0) {
        logMappingOnce(gray.w, gray.h, rotation)
        // Measure the frame before looking for the page: a blurred or dark
        // frame explains a detection failure, and the camera needs the numbers
        // to tell the user what to change.
        val quality = runCatching { ScanQuality.analyze(gray) }.getOrNull()
        lastQuality = quality
        val motion = previousFrame?.let { runCatching { ScanQuality.motionScore(it, gray) }.getOrDefault(0.0) }
            ?: 0.0
        previousFrame = gray
        // Same cascade the still-image pipeline runs, so what the
        // outline promises and what the capture delivers cannot diverge.
        var docResult = DocumentDetector.locate(gray)
        // ---- when the grey cascade only *cropped*, try the colour mask ------
        //
        // The 2026-12-13 report is white paper on light wood: the grey cascade
        // answers with the bright region's bounding box ([DocumentDetector.Kind.EXTENT]),
        // which is the sheet *and* the wood around it, so the warp keeps the
        // table and the grid detector then reads 17 generic columns.  The colour
        // mask throws the wood away -- it is far more saturated than white paper
        // -- and the same cascade is run on what remains.  So the mask is no
        // longer an "if nothing found" fallback: it also replaces an extent crop,
        // or an outline the paper gate refused.
        val greyVerdict = docResult.quad?.let {
            runCatching { PaperGate.inspect(gray, it) }.getOrNull()
        }
        val greyIsGuess = docResult.kind == DocumentDetector.Kind.EXTENT ||
            greyVerdict?.ok == false
        if (docResult.quad == null || greyIsGuess) {
            // The grey cascade found no page.  On a patterned background (a
            // carpet, a printed cloth) the sheet's luma overlaps the
            // background's and the outline is simply not in the grey image; the
            // colour mask throws the saturated background away and the same
            // cascade is run again on what is left.  Measured on the real
            // frames in `samples/live-scene-*.jpg`: this removes the carpet but
            // cannot separate white paper from a white tiled floor, so it is an
            // extra attempt, never a replacement, and only its geometry is
            // used -- the accept/reject rules are unchanged.
            val sat = saturation
            if (sat != null && sat.size == gray.w * gray.h) {
                val mask = runCatching { PageColorMask.mask(gray, sat) }.getOrNull()
                val byColor = mask?.let { runCatching { DocumentDetector.locate(it) }.getOrNull() }
                // Measured on the user's frames: on a white tiled floor the mask
                // joins page and floor and the cascade answers with a box that
                // spans the whole frame.  A quad that fills the frame is not a
                // page, and locking onto it would be worse than finding nothing,
                // so the colour result must also be a *sheet-sized* object.
                val colorShares = byColor?.quad?.let { q ->
                    val area = runCatching {
                        val xs = floatArrayOf(q.x[0], q.x[1], q.x[2], q.x[3])
                        val ys = floatArrayOf(q.y[0], q.y[1], q.y[2], q.y[3])
                        var a = 0.0
                        for (i in 0 until 4) {
                            val j = (i + 1) % 4
                            a += xs[i] * ys[j] - xs[j] * ys[i]
                        }
                        kotlin.math.abs(a) / 2.0
                    }.getOrDefault(0.0)
                    area / (gray.w.toDouble() * gray.h)
                } ?: 0.0
                // The colour result may replace an extent crop or a refused
                // outline, but it must not replace a *measured* outline that the
                // paper gate accepted: the grey edge is the better measurement,
                // and swapping it for a mask would make the box jump.
                val colorVerdict = byColor?.quad?.let {
                    runCatching { PaperGate.inspect(gray, it) }.getOrNull()
                }
                val betterThanGrey = docResult.quad == null ||
                    greyIsGuess && (colorVerdict?.ok == true || byColor?.kind == DocumentDetector.Kind.EDGE)
                if (byColor?.quad != null && colorShares in 0.10..0.90 && betterThanGrey) {
                    docResult = byColor
                    AppLog.add(
                        "تشخیص زنده: مسیر خاکستری برگه را نیافت؛ ماسک رنگ (اشباع≤" +
                            "${PageColorMask.MAX_SATURATION}) یک کادر پیدا کرد"
                    )
                }
            }
        }
        // Still nothing: infer the page from the printed table.
        //
        // The table is a high-contrast, precisely ruled object even when the
        // sheet's edge is invisible, which is exactly the user's scene.  This
        // produces an *estimated* outline, flagged as such all the way to the
        // overlay, and only when the grey and colour paths both failed.
        var anchored: TableAnchoredPage.Page? = null
        if (docResult.quad == null) {
            anchored = runCatching { FormGridDetector().hint(gray) }
                .getOrNull()
                ?.let { TableAnchoredPage.fromTable(it, gray.w, gray.h) }
            if (anchored != null) {
                AppLog.add("تشخیص زنده: ${anchored.note}")
            }
        }
        // A bright-region bounding box can touch the analysis-frame edge, or
        // lie outside CameraX's FILL_CENTER preview. Neither is a reliable lock:
        // the user must be able to see all four edges before trusting it.
        val docRaw = docResult.quad?.takeIf {
            LiveDocumentGuard.isVisible(it, gray.w, gray.h, widgetWidth, widgetHeight)
        }
        val anchoredRaw = anchored?.quad?.takeIf {
            LiveDocumentGuard.isVisible(
                DocumentDetector.Quad(
                    floatArrayOf(it[0], it[2], it[4], it[6]),
                    floatArrayOf(it[1], it[3], it[5], it[7])
                ),
                gray.w, gray.h, widgetWidth, widgetHeight
            )
        }
        // ---- is the thing we locked onto actually paper? ------------------
        //
        // The measured outline is the one the user is told to aim at, so it has
        // to survive one more question than "is it a quadrilateral": on a
        // patterned carpet a fold forms a perfectly good quad, and the frames in
        // the 2026-12-13 report locked onto it and offered the shutter.  Paper
        // is flat, fills a sensible part of the frame, is not a sliver, and has
        // a brightness step at its edge; a carpet is none of those.  See
        // [PaperGate].
        //
        // Only a *measured* outline is gated.  The table-anchored estimate is
        // kept: it is drawn dashed and described as an estimate, and on a white
        // sheet on a white floor it is the only evidence there is.
        // The verdict is kept, but it no longer decides *whether* an outline is
        // shown: a measured quad is drawn wherever it is, so the user can see it
        // move with the camera and judge it.  It decides only what the outline
        // *claims* (green = paper, amber = don't trust it) and whether auto
        // capture may fire.  Hiding the outline on a failed verdict is what the
        // 2026-12-13 screenshots show: a paper sitting in plain view, no outline
        // on it, and a static green rectangle drawn instead -- which reads as
        // "the app thinks the paper is here", the opposite of the truth.
        val verdict = docRaw?.let { q ->
            runCatching { PaperGate.inspect(gray, q) }.getOrNull()
        }
        if (verdict != null && !verdict.ok) {
            AppLog.add("دوربین: ${verdict.lineFa()}")
        }
        val reason = when {
            docResult.quad != null && docRaw == null ->
                "همهٔ لبه‌های برگه را داخل کادر دوربین قرار دهید"
            verdict != null && !verdict.ok ->
                "کادر روی برگه نیست (${verdict.reason}) — گوشه‌ها را دستی تنظیم کنید"
            else -> docResult.reason
        }
        lastReason = reason
        val doc = smoothDocument(docRaw) ?: anchoredRaw?.let { q ->
            // The estimate is passed through the same smoothing as a measured
            // quad so the overlay does not jump between the two sources.
            smoothDocument(
                DocumentDetector.Quad(
                    floatArrayOf(q[0], q[2], q[4], q[6]),
                    floatArrayOf(q[1], q[3], q[5], q[7])
                )
            )
        }

        if (doc == null) {
            // Document lost: the table inside it cannot be trusted either, so
            // both outlines go away together rather than one outliving the other.
            smoothedTable = null
            agreement = 0
            lastStage = ScanStage.SEARCHING_DOCUMENT
            logReasonThrottled(reason)
            listener(
                ScanOverlay(
                    documentQuad = null, tableQuad = null, stage = lastStage,
                    quality = quality, motion = motion
                )
            )
            return
        }

        // A fresh lock out of the lost state gets one log line with the four
        // corner coordinates; while it stays locked the identical message is
        // not repeated per frame (state-change logging, not frame logging).
        if (lastStage == ScanStage.SEARCHING_DOCUMENT) {
            AppLog.add(
                "دوربین: برگه قفل شد — گوشه‌ها= " +
                    "TL(${doc[0].toInt()},${doc[1].toInt()}) " +
                    "TR(${doc[2].toInt()},${doc[3].toInt()}) " +
                    "BR(${doc[4].toInt()},${doc[5].toInt()}) " +
                    "BL(${doc[6].toInt()},${doc[7].toInt()})"
            )
        }

        // ---- table inside the document -----------------------------------
        //
        // Independent from the document search: this looks for the longest
        // evenly spaced run of horizontal rules *within* the sheet, which is the
        // same signal the offline grid detector uses.  It runs on a cropped,
        // deskewed copy so a tilted sheet does not smear the projection.
        val table = findTable(gray, doc)
        smoothedTable = if (table == null) null else smoothQuad(table, smoothedTable)

        logReasonThrottled(reason)
        val stage = when {
            smoothedTable != null && agreement >= STABLE_FRAMES -> ScanStage.READY
            smoothedTable != null -> ScanStage.TABLE_FOUND
            else -> ScanStage.DOCUMENT_FOUND
        }
        lastStage = stage
        listener(
            ScanOverlay(
                documentQuad = toWidget(doc, gray.w, gray.h),
                tableQuad = smoothedTable?.let { toWidget(it, gray.w, gray.h) },
                stage = stage,
                tableRows = lastTableRows,
                tableCols = lastTableCols,
                frameQuad = doc.copyOf(),
                frameW = gray.w,
                frameH = gray.h,
                quality = quality,
                motion = motion,
                documentValid = verdict?.ok,
                documentArea = areaShare(doc, gray.w, gray.h),
                documentKind = if (docRaw == null) DocumentDetector.Kind.EXTENT
                else docResult.kind,
                // Only an *unmeasured* outline is described as an estimate: if
                // the sheet's own edge was found, this stays false even though
                // an anchored candidate was also available.
                documentEstimated = docRaw == null && anchoredRaw != null
            )
        )
    }

    /**
     * Temporal smoothing of the document quad.
     *
     * Agreement is judged by relative corner displacement, not absolute: the
     * sheet legitimately moves a few pixels between frames while the user
     * breathes, and treating that as disagreement would make the outline feel
     * frozen.  A quarter of the quad's own size is the tolerance -- big enough
     * to absorb hand tremor, small enough that a genuinely different outline
     * (the user turned the phone) has to prove itself over two frames.
     */
    private fun smoothDocument(raw: DocumentDetector.Quad?): FloatArray? {
        if (raw == null) {
            smoothed = null
            candidate = null
            candidateCount = 0
            return null
        }
        val flat = floatArrayOf(
            raw.x[0], raw.y[0], raw.x[1], raw.y[1],
            raw.x[2], raw.y[2], raw.x[3], raw.y[3]
        )
        val prev = smoothed
        if (prev == null) {
            smoothed = flat
            agreement = 1
            return flat
        }
        val tolerance = raw.meanSize() * AGREEMENT_FRACTION
        if (maxCornerDistance(prev, flat) <= tolerance) {
            // Same sheet: blend, so the outline follows without twitching.
            for (i in 0 until 8) prev[i] = prev[i] + SMOOTHING * (flat[i] - prev[i])
            agreement++
            candidate = null
            candidateCount = 0
            return prev
        }
        // Disagrees.  Believe it only after it repeats -- a one-frame jump is
        // almost always a threshold artefact, not a real change of view.
        val c = candidate
        if (c != null && maxCornerDistance(c, flat) <= tolerance) {
            candidateCount++
            if (candidateCount >= CONFIRM_FRAMES) {
                smoothed = flat
                candidate = null
                candidateCount = 0
                agreement = 1
                return flat
            }
        } else {
            candidate = flat.copyOf()
            candidateCount = 1
        }
        return prev
    }

    private fun smoothQuad(raw: FloatArray, prev: FloatArray?): FloatArray {
        if (prev == null) return raw.copyOf()
        var size = 0f
        for (i in 0 until 4) {
            val j = (i + 1) % 4
            size += hypot(raw[j * 2] - raw[i * 2], raw[j * 2 + 1] - raw[i * 2 + 1])
        }
        size /= 4f
        if (maxCornerDistance(prev, raw) <= size * 0.3f) {
            for (i in 0 until 8) prev[i] = prev[i] + SMOOTHING * (raw[i] - prev[i])
            return prev
        }
        return raw.copyOf()
    }

    /**
     * Locate the table inside [doc].
     *
     * Deliberately the cheapest possible version of what the offline detector
     * does, because this runs while the preview is live: rectify the sheet at a
     * small fixed width, project the ink onto the vertical axis, and look for the
     * longest run of peaks with an even spacing.  Rows are counted from that
     * pitch.  It is a *guide*, not the reading pipeline -- the real geometry is
     * computed once, on the captured still.
     */
    private fun findTable(gray: Gray, doc: FloatArray): FloatArray? {
        val quad = DocumentDetector.Quad(
            floatArrayOf(doc[0], doc[2], doc[4], doc[6]),
            floatArrayOf(doc[1], doc[3], doc[5], doc[7])
        )
        val flatPage = try {
            ir.atieh.formocr.pipeline.Perspective.rectify(gray, quad) ?: return null
        } catch (t: Throwable) {
            return null
        }
        if (flatPage.w < 120 || flatPage.h < 160) return null

        // The offline detector's own logic, not a second implementation of it.
        // See FormGridDetector.hint for why that matters: the previous
        // hand-rolled version reported 52 rows and 1-2 columns on test photos.
        val hint = try {
            ir.atieh.formocr.pipeline.FormGridDetector().hint(flatPage)
        } catch (t: Throwable) {
            AppLog.add("جدول زنده: تحلیل جدول ناموفق", t)
            return null
        } ?: return null

        if (hint.rows < 8) return null
        lastTableRows = hint.rows
        // `columns` is one less than the number of rules (rules bound columns);
        // the detector's own rule count already excludes the outer edges when
        // the page is cropped, so clamp rather than guessing.
        lastTableCols = hint.columns.coerceAtLeast(1)

        val topFlat = hint.top.toFloat() / flatPage.h
        val botFlat = hint.bottom.toFloat() / flatPage.h
        val leftFlat = hint.left.toFloat() / flatPage.w
        val rightFlat = hint.right.toFloat() / flatPage.w
        return lerpQuad(doc, quad, topFlat, botFlat, leftFlat, rightFlat)
    }

    /**
     * Map a rectangle in rectified-page coordinates back onto the source quad.
     *
     * Bilinear interpolation between the quad's four edges -- exact for the
     * y extent and a good approximation in x, which is all a guide outline
     * needs.
     */
    private fun lerpQuad(
        doc: FloatArray, @Suppress("UNUSED_PARAMETER") q: DocumentDetector.Quad,
        vTop: Float, vBot: Float, uLeft: Float, uRight: Float
    ): FloatArray {
        fun point(u: Float, v: Float): FloatArray {
            // Top edge and bottom edge, then blend between them.
            val tx = doc[0] + (doc[2] - doc[0]) * u
            val ty = doc[1] + (doc[3] - doc[1]) * u
            val bx = doc[6] + (doc[4] - doc[6]) * u
            val by = doc[7] + (doc[5] - doc[7]) * u
            return floatArrayOf(tx + (bx - tx) * v, ty + (by - ty) * v)
        }
        val tl = point(uLeft, vTop)
        val tr = point(uRight, vTop)
        val br = point(uRight, vBot)
        val bl = point(uLeft, vBot)
        return floatArrayOf(tl[0], tl[1], tr[0], tr[1], br[0], br[1], bl[0], bl[1])
    }

    /**
     * Convert a camera frame to greyscale [Gray], upright.
     *
     * Only the Y plane is read when the frame is YUV: that is the luminance the
     * detector wants and it skips the colour conversion entirely. YUV frames are
     * also already at a modest resolution, unlike a JPEG.
     */
    private fun toGray(image: ImageProxy): Gray? {
        val rotation = image.imageInfo.rotationDegrees
        val w = image.width
        val h = image.height
        if (w < 40 || h < 40) return null

        val plane = image.planes[0]
        val buffer = plane.buffer
        val rowStride = plane.rowStride
        val pixelStride = plane.pixelStride
        buffer.rewind()
        val gray = Gray.of(w, h)
        if (pixelStride == 1 && rowStride == w) {
            buffer.get(gray.data, 0, minOf(buffer.remaining(), w * h))
        } else {
            val row = ByteArray(rowStride)
            for (y in 0 until h) {
                val n = minOf(rowStride, buffer.remaining())
                buffer.get(row, 0, n)
                var x = 0
                var i = 0
                while (x < w && i + pixelStride <= n) {
                    gray.data[y * w + x] = row[i]
                    x++
                    i += pixelStride
                }
            }
        }
        // Rotation is applied here rather than on the overlay: the coordinates
        // the listener receives are in the *widget's* frame, which is what it
        // draws in.  A 90-degree rotation swaps the dimensions.
        return when (rotation) {
            90 -> rotateGray(gray, true)
            180 -> rotateGray(rotateGray(gray, true), true)
            270 -> rotateGray(gray, false)
            else -> gray
        }
    }

    /**
     * Saturation of the analysis frame, in the same rotated orientation as
     * [toGray]'s result.
     *
     * The rotation has to happen here and not at the drawing site: the listener
     * receives coordinates in the rotated frame, so a mask left at the sensor's
     * orientation would put the fallback's quad in the wrong place.
     */
    private fun toSaturation(image: ImageProxy, rotation: Int, w: Int, h: Int): ByteArray? {
        return try {
            if (image.planes.size < 3) return null
            val u = image.planes[1]
            val v = image.planes[2]
            val uBuf = u.buffer
            val vBuf = v.buffer
            uBuf.rewind()
            vBuf.rewind()
            val uBytes = ByteArray(uBuf.remaining()).also { uBuf.get(it) }
            val vBytes = ByteArray(vBuf.remaining()).also { vBuf.get(it) }
            val raw = PageColorMask.saturationFromYuv(
                image.width, image.height,
                uBytes, u.rowStride, u.pixelStride,
                vBytes, v.rowStride, v.pixelStride
            )
            val srcW = image.width
            val srcH = image.height
            when (rotation) {
                90 -> rotateBytes(raw, srcW, srcH, clockwise = true, times = 1)
                180 -> rotateBytes(raw, srcW, srcH, clockwise = true, times = 2)
                270 -> rotateBytes(raw, srcW, srcH, clockwise = false, times = 1)
                else -> raw
            }.takeIf { it.size == w * h }
        } catch (t: Throwable) {
            null
        }
    }

    /** Rotate a packed byte plane by 90 or 180 degrees, dimensions following. */
    private fun rotateBytes(
        src: ByteArray,
        w: Int,
        h: Int,
        clockwise: Boolean,
        times: Int
    ): ByteArray {
        var cur = src
        var cw = w
        var ch = h
        repeat(times) {
            val out = ByteArray(cw * ch)
            for (y in 0 until ch) {
                for (x in 0 until cw) {
                    if (clockwise) out[x * ch + (ch - 1 - y)] = cur[y * cw + x]
                    else out[(cw - 1 - x) * ch + y] = cur[y * cw + x]
                }
            }
            cur = out
            val t = cw
            cw = ch
            ch = t
        }
        return cur
    }

    private fun rotateGray(src: Gray, clockwise: Boolean): Gray {
        val out = Gray.of(src.h, src.w)
        for (y in 0 until src.h) {
            for (x in 0 until src.w) {
                if (clockwise) out[src.h - 1 - y, x] = src[x, y]
                else out[y, src.w - 1 - x] = src[x, y]
            }
        }
        return out
    }

    /**
     * Map a quad from frame coordinates to preview-widget coordinates.
     *
     * FILL_CENTER means: scale by the larger of the two ratios so the frame
     * covers the widget, then centre it, then crop whatever hangs off the edge.
     * Returns null when the widget has not been laid out yet -- drawing nothing
     * for one frame is correct, drawing at the wrong scale is not.
     */
    private fun toWidget(quad: FloatArray, frameW: Int, frameH: Int): FloatArray? {
        val vw = widgetWidth
        val vh = widgetHeight
        if (vw <= 0 || vh <= 0 || frameW <= 0 || frameH <= 0) return null
        val sx = vw.toFloat() / frameW
        val sy = vh.toFloat() / frameH
        val s = max(sx, sy)
        val dx = (vw - frameW * s) / 2f
        val dy = (vh - frameH * s) / 2f
        return FloatArray(8) {
            if (it % 2 == 0) quad[it] * s + dx else quad[it] * s + dy
        }
    }

    /**
     * Write the current reason to the log, at most once every few seconds and
     * only when it changes.
     *
     * The analyser runs about six times a second.  Logging every frame would
     * push everything else out of the 400-entry buffer within a minute, and the
     * point of the log is that the user can copy a readable trace out of the
     * app.
     */
    private fun logReasonThrottled(reason: String) {
        val now = System.currentTimeMillis()
        if (reason == loggedReason && now - loggedAt < 5000) return
        loggedReason = reason
        loggedAt = now
        AppLog.add("دوربین: $reason")
    }

    /**
     * Log the preview-to-frame coordinate mapping once per distinct
     * (frame, widget, rotation) tuple.  A stale scale factor draws the green
     * box a few centimetres away from the paper; having the numbers in the
     * event log is what makes a misaligned overlay diagnosable without the
     * developer in the room.
     */
    private var loggedMapping: String = ""
    private fun logMappingOnce(frameW: Int, frameH: Int, rotation: Int) {
        val vw = widgetWidth
        val vh = widgetHeight
        if (vw <= 0 || vh <= 0 || frameW <= 0 || frameH <= 0) return
        val key = "${frameW}x${frameH}-r$rotation->${vw}x${vh}"
        if (key == loggedMapping) return
        loggedMapping = key
        val s = max(vw.toFloat() / frameW, vh.toFloat() / frameH)
        val dx = (vw - frameW * s) / 2f
        val dy = (vh - frameH * s) / 2f
        AppLog.add(
            "دوربین: نگاشت پیش‌نمایش — فریم=${frameW}x${frameH} چرخش=${rotation}° " +
                "کادر=${vw}x${vh} مقیاس=${"%.2f".format(s)} جابه‌جایی=(${"%.0f".format(dx)},${"%.0f".format(dy)})"
        )
    }

    @Volatile
    private var loggedReason: String = ""

    @Volatile
    private var loggedAt: Long = 0L

    /** Share of the frame the quad covers: the area auto capture requires >40 %. */
    private fun areaShare(quad: FloatArray, frameW: Int, frameH: Int): Float {
        if (frameW <= 0 || frameH <= 0) return 0f
        var a = 0.0
        for (i in 0 until 4) {
            val j = (i + 1) % 4
            a += quad[i * 2].toDouble() * quad[j * 2 + 1] - quad[j * 2].toDouble() * quad[i * 2 + 1]
        }
        return (kotlin.math.abs(a) / 2.0 / (frameW.toDouble() * frameH)).toFloat()
    }

    private fun maxCornerDistance(a: FloatArray, b: FloatArray): Float {
        var m = 0f
        for (i in 0 until 4) {
            val d = hypot(a[i * 2] - b[i * 2], a[i * 2 + 1] - b[i * 2 + 1])
            if (d > m) m = d
        }
        return m
    }

    companion object {
        /** Never analyse more often than this, whatever the camera delivers. */
        private const val MIN_INTERVAL_MS = 160L

        /** Exponential smoothing weight for each new agreeing detection. */
        private const val SMOOTHING = 0.45f

        /** Corner displacement, as a fraction of quad size, that counts as "same". */
        private const val AGREEMENT_FRACTION = 0.25f

        /** Frames a disagreeing candidate must repeat before it is believed. */
        private const val CONFIRM_FRAMES = 2

        /** Agreeing frames before the status may say "ready". */
        private const val STABLE_FRAMES = 4

        fun rotateBitmap(bmp: Bitmap, degrees: Int): Bitmap {
            if (degrees % 360 == 0) return bmp
            val m = Matrix().apply { postRotate(degrees.toFloat()) }
            return Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
        }

        fun executor(): Executor = Executor { it.run() }
    }
}
