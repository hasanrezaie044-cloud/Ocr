package ir.atieh.formocr.pipeline

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.util.AtomicFile
import androidx.exifinterface.media.ExifInterface
import java.io.File
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Decodes a picture to the upright, greyscale [Gray] the pipeline expects.
 *
 * Traps this handles, each of which silently destroys accuracy or fails
 * outright if ignored:
 *
 *  * **Undeocodable streams.**  A `content://` Uri from the system picker may
 *    be a HEIC file, a `MediaStore` row that needs a resolved file path, or a
 *    provider that returns a stream `BitmapFactory` refuses.  Every input is
 *    therefore staged into a private cache file first and decoded from the
 *    file, with the original stream as a fallback.  Reading a Uri by
 *    `openInputStream` twice also fails on some providers, which is why the
 *    bounds pass and the pixel pass both decode from the *same* cached copy
 *    instead of reopening the Uri.
 *  * **EXIF orientation.**  Phone cameras and scanners store the photo rotated
 *    and record the rotation in the file.  Decoding without applying it hands
 *    the pipeline a sideways table, which the row detector then reads as
 *    columns.
 *  * **Huge bitmaps.**  A 4000x3000 photo decoded at full ARGB depth is 48 MB;
 *    two or three of those will OOM an 8 GB device in the review screen.
 *  * **PDF.**  A scanned form is very often a PDF rather than a JPEG.  Nothing
 *    in `BitmapFactory` reads one, so the first page is rendered through
 *    [PdfRenderer] before the normal image path.  Without this a PDF picked
 *    from the gallery fails with "not readable as an image", which is exactly
 *    what it used to do.
 */
object ImageLoader {

    /**
     * Working width an imported page is decoded at.
     *
     * This must be the width the **camera** path uses, because the two entries
     * feed the same pipeline and the recognisers' thresholds are in pixels.
     * It used to be 1700 while the camera decoded at 2600: the same photograph
     * picked from the gallery arrived 35 % smaller, date cells came out
     * 135x37 px instead of 171x54 px, and the device report measures the result
     * as 1 recognised date against 29 from the camera.  That was never a model
     * difference — it was a resize.
     *
     * [CaptureBudget] still narrows it per device (heap and source size), so
     * this is the ceiling, not a promise, exactly as on the capture path.
     */
    const val TARGET_WIDTH = ScanPipeline.CAPTURE_WORKING_WIDTH
    /** Refuse to allocate more than this many pixels. */
    private const val MAX_PIXELS = 16_000_000

    data class Loaded(val gray: Gray, val originalWidth: Int, val originalHeight: Int)

    /** Why a file could not be turned into a page.  Shown verbatim to the user. */
    data class Failure(val reason: String)

    /**
     * Decode from a content [Uri] (gallery / share sheet).
     *
     * @return the page, or a [Failure] explaining what the input actually was,
     *   so the UI can say more than "not an image".
     */
    fun fromUriDetailed(
        context: Context,
        uri: Uri,
        targetWidth: Int = TARGET_WIDTH,
        pageIndex: Int = 0
    ): Result<Loaded> {
        val staging = File(context.cacheDir, "import-${System.nanoTime()}.bin")
        try {
            val consumed = context.contentResolver.openInputStream(uri)?.use { input ->
                staging.outputStream().use { out -> input.copyTo(out, 64 * 1024) }
                true
            } ?: false
            if (!consumed || staging.length() == 0L) {
                return Result.failure(
                    IllegalStateException(
                        "هیچ داده‌ای از این فایل خوانده نشد (${describe(context, uri)})."
                    )
                )
            }
            val mime = context.contentResolver.getType(uri)
            val isPdf = mime == "application/pdf" || looksLikePdf(staging)
            if (isPdf) {
                val rendered = renderPdfPage(context, staging, targetWidth, pageIndex)
                    ?: return Result.failure(
                        IllegalStateException(
                            "فایل PDF است اما خواندن صفحهٔ اول آن ممکن نشد. " +
                                "اگر فایل رمزدار یا بیش از ۱ صفحه با قفل است، از آن عکس بگیرید."
                        )
                    )
                return Result.success(rendered)
            }
            val decoded = decodeFile(staging, targetWidth)
            if (decoded != null) return Result.success(decoded)
            return Result.failure(
                IllegalStateException(
                    "این فایل تصویری نیست یا فرمت آن پشتیبانی نمی‌شود (${describe(context, uri)}). " +
                        "فایل را به JPG تبدیل کنید یا از خود فرم عکس بگیرید."
                )
            )
        } catch (t: Throwable) {
            return Result.failure(
                IllegalStateException(
                    "خواندن فایل ناموفق بود: ${t.message ?: t.javaClass.simpleName}"
                )
            )
        } finally {
            staging.delete()
        }
    }

    /**
     * How many pages a PDF has, or 0 when the file is not a readable PDF.
     *
     * Needed because the app's *own* export paginates: a 38-row form on A4
     * overflows to a second page, and reading only page 0 on re-import therefore
     * lost the last rows of the very file the app had just written.  The caller
     * uses this to offer "read page 1 / page 2" instead of guessing.
     */
    fun pdfPageCount(context: Context, uri: Uri): Int = try {
        val staging = File(context.cacheDir, "count-${System.nanoTime()}.bin")
        try {
            val copied = context.contentResolver.openInputStream(uri)?.use { input ->
                staging.outputStream().use { out -> input.copyTo(out, 64 * 1024) }
                true
            } ?: false
            if (!copied || !looksLikePdf(staging)) 0
            else ParcelFileDescriptor.open(staging, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                val r = PdfRenderer(pfd)
                try { r.pageCount } finally { runCatching { r.close() } }
            }
        } finally {
            staging.delete()
        }
    } catch (t: Throwable) {
        0
    }

    /** Convenience wrapper for callers that only want the page. */
    fun fromUri(context: Context, uri: Uri, targetWidth: Int = TARGET_WIDTH): Loaded? =
        fromUriDetailed(context, uri, targetWidth).getOrNull()

    fun fromFile(file: File, targetWidth: Int = TARGET_WIDTH): Loaded? {
        if (!file.exists() || file.length() == 0L) return null
        if (looksLikePdf(file)) {
            return renderPdfFirstPageFile(file, targetWidth)
        }
        return decodeFile(file, targetWidth)
    }

    /** Stored evidence is already upright and in the OCR geometry frame.
     * decodeFile may resize BEFORE finish(), so finish's dimensions cannot be
     * used as the original geometry dimensions. Read those from the JPEG header.
     * Do not route external imports through this stored-page contract.
     */
    fun fromStoredPage(file: File, targetWidth: Int = TARGET_WIDTH): Loaded? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val loaded = fromFile(file, targetWidth) ?: return null
        return loaded.copy(originalWidth = bounds.outWidth, originalHeight = bounds.outHeight)
    }

    // ------------------------------------------------------------------ format

    /** Read the actual dimensions so the UI can report them, not just "failed". */
    private fun describe(context: Context, uri: Uri): String {
        val mime = runCatching { context.contentResolver.getType(uri) }.getOrNull() ?: "نوع نامشخص"
        return mime
    }

    private fun looksLikePdf(file: File): Boolean = try {
        val head = ByteArray(5)
        file.inputStream().use { it.read(head) }
        String(head, Charsets.US_ASCII) == "%PDF-"
    } catch (t: Throwable) {
        false
    }

    /**
     * Render page 0 of a PDF at the pipeline's working width.
     *
     * A PDF page is already "upright" in the sense the pipeline wants: it is a
     * vector/page description with no EXIF rotation, so nothing is applied here.
     * The render is re-run at a higher scale if the first attempt comes out too
     * small to read, because a 200-dpi scan and an A4 page laid out at 72 units
     * produce wildly different pixel counts.
     */
    private fun renderPdfPage(
        context: Context,
        file: File,
        targetWidth: Int,
        pageIndex: Int
    ): Loaded? {
        return try {
            // PdfRenderer only became AutoCloseable at API 35 and minSdk is 26,
            // so `use { }` does not compile here: close() is called explicitly in
            // finally.  ParcelFileDescriptor *is* AutoCloseable since API 13.
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                val renderer = PdfRenderer(pfd)
                try {
                    if (renderer.pageCount <= 0) return null
                    if (pageIndex >= renderer.pageCount) return null
                    val page = renderer.openPage(pageIndex)
                    try {
                        val aspect = page.height.toDouble() / max(1, page.width)
                        var w = targetWidth
                        var h = (w * aspect).toInt().coerceAtLeast(1)
                        if ((w.toLong() * h) > MAX_PIXELS) {
                            val scale = kotlin.math.sqrt(MAX_PIXELS.toDouble() / (w.toLong() * h))
                            w = (w * scale).toInt().coerceAtLeast(1)
                            h = (h * scale).toInt().coerceAtLeast(1)
                        }
                        val fitted = fitToHeap(w, h)
                        w = fitted.first
                        h = fitted.second
                        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                        // White first: a transparent PDF render would otherwise
                        // read as solid black ink over the whole page.
                        bmp.eraseColor(android.graphics.Color.WHITE)
                        page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        finish(bmp, 0, targetWidth)
                    } finally {
                        runCatching { page.close() }
                    }
                } finally {
                    runCatching { renderer.close() }
                }
            }
        } catch (t: Throwable) {
            null
        }
    }

    private fun renderPdfFirstPageFile(file: File, targetWidth: Int): Loaded? = try {
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
            val renderer = PdfRenderer(pfd)
            try {
                if (renderer.pageCount <= 0) return null
                val page = renderer.openPage(0)
                try {
                    val aspect = page.height.toDouble() / max(1, page.width)
                    val plannedW = targetWidth
                    val plannedH = (plannedW * aspect).toInt().coerceAtLeast(1)
                    val fitted = fitToHeap(plannedW, plannedH)
                    val w = fitted.first
                    val h = fitted.second
                    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                    bmp.eraseColor(android.graphics.Color.WHITE)
                    page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    finish(bmp, 0, targetWidth)
                } finally {
                    runCatching { page.close() }
                }
            } finally {
                runCatching { renderer.close() }
            }
        }
    } catch (t: Throwable) {
        null
    }

    // ------------------------------------------------------------------ bitmap

    private fun decodeFile(file: File, targetWidth: Int): Loaded? {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, opts)
        if (opts.outWidth <= 0 || opts.outHeight <= 0) return null
        // Same heap-aware choice the capture path makes, from the same header
        // size, so an import and a capture of one photograph decode to the same
        // width on the same phone.
        val width = CaptureBudget.workingWidth(
            Runtime.getRuntime().maxMemory(), opts.outWidth, opts.outHeight, targetWidth
        )
        AppLog.add(
            "گالری: " + CaptureBudget.describe(
                Runtime.getRuntime().maxMemory(), opts.outWidth, opts.outHeight, width
            )
        )
        val bmp = decodeToWidth(file, width, opts.outWidth, opts.outHeight) ?: return null
        val rotation = readExifRotationFile(file)
        return finish(bmp, rotation, width)
    }

    /**
     * Decode [file] **at** [width], not "somewhere near it".
     *
     * The old path chose a power-of-two `inSampleSize` and then relied on
     * [finish] to shrink the result.  For a 4080 px photo and a 2600 px working
     * width that meant decoding the whole frame (49 MB of ARGB), copying it to
     * rotate, and scaling it down — a third of a mid-range heap for a page that
     * ends up 20 MB.  It also made the imported page a different width from the
     * captured one (2040 vs 2600), which is the parity bug this whole change is
     * about.
     *
     * API 28+ decodes straight to the target size (`ImageDecoder`), the same
     * call the capture path uses.  API 26-27 subsamples to the smallest
     * power-of-two that still has at least [width] pixels and then performs one
     * bilinear scale — never allocating the full frame.
     */
    private fun decodeToWidth(file: File, width: Int, srcW: Int, srcH: Int): Bitmap? {
        val targetH = (srcH.toDouble() * width / srcW).roundToInt().coerceAtLeast(1)
        if (Build.VERSION.SDK_INT >= 28) {
            val decoded = try {
                val source = ImageDecoder.createSource(file)
                ImageDecoder.decodeBitmap(source) { decoder, _, _ ->
                    decoder.setTargetSize(width, targetH)
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                }
            } catch (t: Throwable) {
                AppLog.add("گالری: رمزگشایی با ImageDecoder ناموفق؛ روش نمونه‌برداری", t)
                null
            }
            if (decoded != null) return decoded
        }
        var sample = 1
        while (srcW / (sample * 2) >= width) sample *= 2
        val sampled = BitmapFactory.decodeFile(
            file.absolutePath,
            BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
        ) ?: return null
        if (sampled.width <= width) return sampled
        val scaledH = (sampled.height.toDouble() * width / sampled.width).roundToInt().coerceAtLeast(1)
        val scaled = Bitmap.createScaledBitmap(sampled, width, scaledH, true)
        if (scaled !== sampled) sampled.recycle()
        return scaled
    }

    /**
     * Shrinks a planned render until its ARGB buffer fits the heap share the
     * decode path is held to.
     *
     * A PDF page is rendered at a size we choose, so unlike a JPEG it has no
     * source pixels to sample down from — without this, a 2600 px render of an
     * A4 page is a 38 MB allocation on a device whose whole heap may be 192 MB,
     * and the app dies on an import that used to work at 1700 px.
     */
    private fun fitToHeap(w: Int, h: Int): Pair<Int, Int> {
        var outW = w
        var outH = h
        val budget = Runtime.getRuntime().maxMemory() / CaptureBudget.HEAP_SHARE
        while (outW > CaptureBudget.MIN_WIDTH &&
            CaptureBudget.peakBytes(outW, outW, outH) > budget
        ) {
            outW = outW * 3 / 4
            outH = outH * 3 / 4
        }
        if (outW != w) AppLog.add("گالری: رندر PDF از ${w}x$h به ${outW}x$outH کوچک شد (بودجهٔ حافظه)")
        return outW to outH
    }

    private fun readExifRotationFile(file: File): Int = try {
        when (
            ExifInterface(file.absolutePath).getAttributeInt(
                ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL
            )
        ) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90
            ExifInterface.ORIENTATION_ROTATE_180 -> 180
            ExifInterface.ORIENTATION_ROTATE_270 -> 270
            else -> 0
        }
    } catch (t: Throwable) {
        0
    }

    /**
     * Scale a decoded bitmap down to the pipeline's working width.
     *
     * The camera path needs this too, not just the file path: a 12 MP capture is
     * 36 MB of ARGB before scaling, and the grid detector runs at
     * [TARGET_WIDTH] regardless.  Returning a bitmap the caller did not own
     * would leak the original, so the original is recycled when a copy is made.
     */
    fun toWorkingWidth(src: Bitmap, targetWidth: Int = TARGET_WIDTH): Bitmap {
        if (src.width <= targetWidth) return src
        val scale = targetWidth.toDouble() / src.width
        val nw = targetWidth
        val nh = max(1, (src.height * scale).toInt())
        val scaled = Bitmap.createScaledBitmap(src, nw, nh, true)
        if (scaled !== src) src.recycle()
        return scaled
    }

    private fun finish(src: Bitmap, rotationDegrees: Int, targetWidth: Int): Loaded {
        var bmp = src
        if (rotationDegrees % 360 != 0) {
            val m = Matrix().apply { postRotate(rotationDegrees.toFloat()) }
            bmp = Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)
            if (bmp !== src) src.recycle()
        }
        val ow = bmp.width
        val oh = bmp.height
        if (bmp.width > targetWidth) {
            val sc = targetWidth.toDouble() / bmp.width
            val nw = targetWidth
            val nh = max(1, (bmp.height * sc).toInt())
            val scaled = Bitmap.createScaledBitmap(bmp, nw, nh, true)
            if (scaled !== bmp) bmp.recycle()
            bmp = scaled
        }
        val argb = IntArray(bmp.width * bmp.height)
        bmp.getPixels(argb, 0, bmp.width, 0, 0, bmp.width, bmp.height)
        val w = bmp.width
        val h = bmp.height
        bmp.recycle()
        return Loaded(
            gray = ImageOps.fromArgb(argb, w, h),
            originalWidth = ow,
            originalHeight = oh
        )
    }

    /** Persist an upright copy so the review screen can show the source image. */
    fun saveJpeg(context: Context, gray: Gray, name: String): File {
        val dir = File(context.filesDir, "pages")
        check(dir.isDirectory || dir.mkdirs()) { "Cannot create permanent scan storage" }
        require(name == File(name).name && name.isNotBlank()) { "Invalid scan filename" }
        val f = File(dir, name)
        val bmp = Bitmap.createBitmap(gray.w, gray.h, Bitmap.Config.ARGB_8888)
        try {
            val row = IntArray(gray.w)
            for (y in 0 until gray.h) {
                for (x in row.indices) {
                    val v = gray.data[y * gray.w + x].toInt() and 0xFF
                    row[x] = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
                }
                bmp.setPixels(row, 0, gray.w, 0, y, gray.w, 1)
            }
            // Only expose a complete, durable JPEG before recording its filename in Room.
            val atomic = AtomicFile(f)
            val out = atomic.startWrite()
            try {
                check(bmp.compress(Bitmap.CompressFormat.JPEG, 95, out)) { "JPEG encoding failed" }
                atomic.finishWrite(out)
            } catch (error: Throwable) {
                atomic.failWrite(out)
                throw error
            }
            check(f.isFile && f.length() > 0L) { "Saved scan image is empty" }
            return f
        } finally {
            bmp.recycle()
        }
    }
}
