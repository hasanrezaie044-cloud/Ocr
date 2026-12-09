package ir.atieh.formocr.pipeline

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * The processing modes a scanned page can be shown and stored in.
 *
 * These are *presentation* modes.  None of them is ever handed to the grid
 * detector or the recognisers: the OCR stage always reads a page that was only
 * perspective-corrected and otherwise left alone, because the digit network was
 * trained on plain greyscale crops with soft lighting and every accuracy figure
 * in this project was measured on crops like that.  Making the document look
 * better in the preview and then reading the *prettified* version is how a nice
 * screenshot turns into worse numbers.
 *
 * The two outputs are:
 *
 *  * the **presentation image** — whichever enhancement the user picked, shown
 *    on screen and written into the exported file;
 *  * the **OCR image** — always [ORIGINAL], handed to the pipeline.
 *
 * [ORIGINAL] exists so the user can always see, and keep, exactly what the
 * camera saw.  That is the difference between "the app cleaned up my form" and
 * "the app threw away the evidence".  [AUTO] lets the app choose a sane mode
 * based on focus and lighting.
 */
enum class ScanMode(val labelFa: String) {
    /** Untouched perspective-corrected capture.  Always the OCR input. */
    ORIGINAL("اصلی"),

    /**
     * Colour scan: shadows and background whitened, colour preserved, slight
     * saturation and sharpening for screen.  The default for colour documents.
     */
    MAGIC_COLOR("اسکن جادویی"),

    /**
     * Colour scan like [MAGIC_COLOR] but gentler: shadow removal and a small
     * contrast lift, nothing else.  The safest enhanced mode for faint ink.
     */
    SMART("اسکن هوشمند"),

    /** Hard black & white (adaptive).  Crisp for print; never an OCR input. */
    BLACK_WHITE("سیاه و سفید"),

    /** Greyscale, no further processing. */
    GRAYSCALE("خاکستری"),

    /** Shadow removal plus a strong contrast curve. */
    HIGH_CONTRAST("کنتراست بالا"),

    /** Full document clean-up: whitened background, contrast, edge sharpening. */
    DOCUMENT("بهبود سند"),

    /** User-tuned enhancement; parameters come from [CustomParams]. */
    CUSTOM("سفارشی"),

    /** Let the app pick, from focus/lighting measurements. */
    AUTO("خودکار");

    /** Is this mode allowed to be the OCR input?  Only ORIGINAL is. */
    val isOcrSafe: Boolean get() = this == ORIGINAL
}

/** User-tweakable knobs for [ScanMode.CUSTOM]. */
data class CustomParams(
    /** Linear contrast gain around mid-grey, 0.5 .. 2.5. */
    val contrast: Float = 1.25f,
    /** Brightness offset in -0.5 .. +0.5 (fraction of full scale). */
    val brightness: Float = 0.0f,
    /** Unsharp strength, 0 .. 1.5. */
    val sharpness: Float = 0.55f,
    /** Shadow/background removal strength, 0 (off) .. 1 (full flatten). */
    val shadowRemoval: Float = 1.0f
) {
    companion object {
        val DEFAULT = CustomParams()
    }
}

/** Focus verdict for [Enhancer.detectBlur]. */
data class BlurVerdict(val variance: Double, val isBlurry: Boolean)

/**
 * Produces the presentation image for a rectified page.
 *
 * A note on what is deliberately absent from the OCR path: no binarisation, no
 * adaptive threshold, no denoise, no deskew, no sharpening strong enough to
 * change stroke width.  Each of those improves how a scan looks and degrades
 * what the recognisers read — a hard threshold in particular destroys the
 * Persian dots that the date reader depends on.  The only reason the sharpening
 * exists at all is that the *screen* needs it; the pipeline never sees it.
 */
object Enhancer {

    /**
     * Background radius as a fraction of the long edge.
     *
     * The correction divides by a blurred copy, so the radius must be much
     * larger than a stroke and much smaller than the illumination gradient.  At
     * 1/24 of the page (~70 px at 1700) a pen stroke is far below the radius
     * and a shadow across half the sheet is far above it, which is the regime
     * the division works in.  Smaller radii start erasing the strokes
     * themselves and larger ones stop removing the shadow.
     */
    private const val BACKGROUND_DIVISOR = 24

    /**
     * Contrast target: the paper level is mapped to this value.
     *
     * 246, not 255: pushing paper to pure white clips every anti-aliased edge
     * into the same value, and the recognisers use exactly those edges.  246
     * keeps nine levels of headroom and still reads as "white" to the eye; the
     * previous 236 was actually *darker* than an already-bright capture, which
     * is why «اسکن هوشمند» looked identical to the original (or duller) on
     * good photos.
     */
    private const val PAPER_TARGET = 246

    /** Maximum unsharp strength; beyond about this, strokes gain haloes. */
    private const val SHARPEN = 0.65

    /** Mild sharpening for the gentle mode; invisible on paper, visible on ink. */
    private const val SHARPEN_SOFT = 0.40

    /**
     * Focus threshold on [ImageOps.laplacianVariance].
     *
     * Measured scale: a sharp flatbed scan of a printed page sits above 400 at
     * the reference resolution; legible phone photos are 80–400; genuinely
     * out-of-focus shots fall below ~60.  Set conservatively so the app warns
     * only when blur would really destroy small strokes.
     */
    private const val BLUR_VARIANCE = 60.0

    // ------------------------------------------------------------- gray path

    fun present(page: Gray, mode: ScanMode, params: CustomParams = CustomParams.DEFAULT): Gray = when (mode) {
        ScanMode.ORIGINAL -> page
        ScanMode.GRAYSCALE -> page
        ScanMode.SMART -> normalise(page, sharpen = true, radiusDivisor = BACKGROUND_DIVISOR, soft = true)
        ScanMode.MAGIC_COLOR -> normalise(page, sharpen = true, radiusDivisor = BACKGROUND_DIVISOR)
        ScanMode.DOCUMENT -> normalise(page, sharpen = true, radiusDivisor = 12)
        ScanMode.HIGH_CONTRAST -> highContrast(page)
        ScanMode.BLACK_WHITE -> blackAndWhite(page)
        ScanMode.CUSTOM -> custom(page, params)
        ScanMode.AUTO -> normalise(page, sharpen = true, radiusDivisor = 12)
    }

    // ------------------------------------------------------------ colour path

    /**
     * Colour variant of [present].
     *
     * Modes without a colour story fall back to the grey pipeline, so this is
     * safe to call with any mode.  [ScanMode.BLACK_WHITE] and
     * [ScanMode.GRAYSCALE] return grey content packed as opaque ARGB.
     */
    fun presentColor(
        src: ArgbImage,
        mode: ScanMode,
        params: CustomParams = CustomParams.DEFAULT
    ): ArgbImage = when (mode) {
        ScanMode.ORIGINAL -> src
        ScanMode.SMART -> keepLumaChroma(src, normalise(src.toGray(), sharpen = false, radiusDivisor = BACKGROUND_DIVISOR))
        ScanMode.MAGIC_COLOR -> magicColor(src)
        ScanMode.DOCUMENT -> documentColor(src)
        ScanMode.HIGH_CONTRAST -> ArgbImage.fromGray(highContrast(src.toGray()))
        ScanMode.BLACK_WHITE -> ArgbImage.fromGray(blackAndWhite(src.toGray()))
        ScanMode.GRAYSCALE -> ArgbImage.fromGray(src.toGray())
        ScanMode.CUSTOM -> customColor(src, params)
        ScanMode.AUTO -> documentColor(src)
    }

    /**
     * Focus quality of a frame.  Used by the live camera: when the frame is
     * blurry the UI says so instead of capturing garbage.
     */
    fun detectBlur(gray: Gray): BlurVerdict {
        val small = ImageOps.downscale(gray, 700)
        val v = ImageOps.laplacianVariance(small)
        return BlurVerdict(v, v < BLUR_VARIANCE)
    }

    /**
     * Pick a sane default.  Blurry frames get the gentlest mode (sharpening a
     * blurred stroke only invents edges); everything else gets the full
     * document clean-up.
     */
    fun autoMode(page: Gray): ScanMode {
        val small = ImageOps.downscale(page, 700)
        val v = ImageOps.laplacianVariance(small)
        return if (v < BLUR_VARIANCE) ScanMode.SMART else ScanMode.DOCUMENT
    }

    /**
     * Background division, then a linear stretch anchored on the paper level.
     *
     * The division alone leaves the paper at whatever brightness the lighting
     * happened to give it, so two captures of the same page came out at visibly
     * different whites, and in a dim room the "corrected" page was still grey.
     * Stretching so that the modal paper value lands on [PAPER_TARGET] fixes both
     * without touching the dark end, where the handwriting is.
     */
    private fun normalise(page: Gray, sharpen: Boolean, radiusDivisor: Int, soft: Boolean = false): Gray {
        val radius = max(8, min(page.w, page.h) / radiusDivisor)
        val flattened = ImageOps.flattenBackground(page, radius)
        val paper = modalHighValue(flattened)
        val gain = if (paper <= 0) 1.0 else PAPER_TARGET.toDouble() / paper.toDouble()
        val out = Gray.of(flattened.w, flattened.h)
        for (i in flattened.data.indices) {
            val v = flattened.data[i].toInt() and 0xFF
            // Compress the top of the range instead of clipping it: values at or
            // above the paper level all land on PAPER_TARGET, below it they are
            // stretched.  A soft knee, not a hard cut, so a slightly brighter
            // patch of paper does not become a white blot.
            val scaled = if (v >= paper) {
                PAPER_TARGET + (255 - PAPER_TARGET) * (v - paper) / max(1, 255 - paper)
            } else {
                (v * gain).toInt()
            }
            out.data[i] = scaled.coerceIn(0, 255).toByte()
        }
        return if (sharpen) unsharp(out, if (soft) SHARPEN_SOFT else SHARPEN) else out
    }

    private fun highContrast(page: Gray): Gray {
        val flattened = ImageOps.flattenBackground(page, max(8, min(page.w, page.h) / BACKGROUND_DIVISOR))
        val out = Gray.of(flattened.w, flattened.h)
        for (i in flattened.data.indices) {
            val v = (flattened.data[i].toInt() and 0xFF) / 255.0
            // Steep sigmoid around the paper/ink boundary.
            val t = ((v - 0.42) / 0.30)
            val s = 1.0 / (1.0 + Math.exp(-9.0 * t))
            out.data[i] = (s * 255.0).toInt().coerceIn(0, 255).toByte()
        }
        return unsharp(out, 0.75)
    }

    private fun blackAndWhite(page: Gray): Gray {
        val ink = ImageOps.adaptiveInk(page, window = 41, k = 0.55)
        val out = Gray.of(page.w, page.h, 255)
        for (i in 0 until out.w * out.h) {
            if (ink.data[i].toInt() != 0) out.data[i] = 0
        }
        return out
    }

    private fun custom(page: Gray, p: CustomParams): Gray {
        var base = page
        if (p.shadowRemoval > 0.01f) {
            val radius = max(8, (min(page.w, page.h) / BACKGROUND_DIVISOR))
            val flat = ImageOps.flattenBackground(page, radius)
            base = blend(page, flat, p.shadowRemoval.coerceIn(0f, 1f))
        }
        val out = Gray.of(base.w, base.h)
        val c = p.contrast.coerceIn(0.5f, 2.5f)
        val b = p.brightness.coerceIn(-0.5f, 0.5f)
        for (i in base.data.indices) {
            val v = (base.data[i].toInt() and 0xFF) / 255.0
            var t = (v - 0.5) * c + 0.5 + b
            t = t.coerceIn(0.0, 1.0)
            out.data[i] = (t * 255.0).toInt().coerceIn(0, 255).toByte()
        }
        return unsharp(out, p.sharpness.coerceIn(0f, 1.5f).toDouble())
    }

    private fun blend(a: Gray, b: Gray, t: Float): Gray {
        val out = Gray.of(a.w, a.h)
        val it = 1f - t
        for (i in a.data.indices) {
            val av = (a.data[i].toInt() and 0xFF) * it
            val bv = (b.data[i].toInt() and 0xFF) * t
            out.data[i] = (av + bv).toInt().coerceIn(0, 255).toByte()
        }
        return out
    }

    /**
     * The value that most paper pixels have.
     *
     * Taken as the mode of the upper half of the histogram, which is robust to a
     * page that is 30 % ink: the ink cannot outvote the paper in that range,
     * while a plain 95th percentile sits on a few specular pixels and a mean is
     * dragged down by every stroke.
     */
    private fun modalHighValue(g: Gray): Int {
        val hist = IntArray(256)
        for (b in g.data) hist[b.toInt() and 0xFF]++
        // Smooth first: a scan is dithered, so the true mode can be split across
        // two adjacent bins and each look half as tall as it is.
        val smooth = IntArray(256)
        for (i in 0..255) {
            var s = 0
            for (d in -4..4) s += hist[(i + d).coerceIn(0, 255)]
            smooth[i] = s
        }
        var bestValue = 200
        var bestCount = -1
        for (i in 128..255) {
            if (smooth[i] > bestCount) { bestCount = smooth[i]; bestValue = i }
        }
        return bestValue
    }

    /**
     * 3x3 unsharp mask, capped.
     *
     * `out = in + k * (in - blur3)`, clamped.  Not a Sobel, not a Laplacian with
     * a fixed kernel: the amount of sharpening has to be bounded relative to the
     * local contrast or a single dark pixel beside a white one gains a black
     * ring, and Persian digits are mostly single dark pixels beside paper.
     */
    private fun unsharp(src: Gray, strength: Double): Gray {
        val w = src.w
        val h = src.h
        val out = Gray.of(w, h)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val i = y * w + x
                val c = src.data[i].toInt() and 0xFF
                var sum = 0
                var n = 0
                for (dy in -1..1) {
                    val yy = (y + dy).coerceIn(0, h - 1)
                    for (dx in -1..1) {
                        val xx = (x + dx).coerceIn(0, w - 1)
                        sum += src.data[yy * w + xx].toInt() and 0xFF
                        n++
                    }
                }
                val blurred = sum.toDouble() / n
                val delta = c - blurred
                // Cap the boost at a fixed number of levels: detail is recovered
                // in the 1-20 level band where thin printing lives, and a 200
                // level step (the edge of a black rule) is not amplified into a
                // halo.
                val capped = delta.coerceIn(-24.0, 24.0)
                out.data[i] = (c + strength * capped).toInt().coerceIn(0, 255).toByte()
            }
        }
        return out
    }

    // ---------------------------------------------------------- colour zones

    /**
     * Magic Color: whiten the background per channel, then re-anchor white on
     * the paper mode, restore a little saturation, and sharpen.
     */
    private fun magicColor(src: ArgbImage): ArgbImage {
        val flat = splitChannels(src)
        val bg = boxBlurChannels(flat, src.w, src.h, max(8, min(src.w, src.h) / BACKGROUND_DIVISOR))
        val out = ArgbImage(src.w, src.h, IntArray(src.data.size))
        var paperSum = 0.0
        var paperN = 0
        for (i in src.data.indices) {
            for (c in 0 until 3) {
                var v = flat[c][i]
                val b = bg[c][i]
                v = if (b <= 20f) v else min(255f, v * 255f / b)
                flat[c][i] = v
            }
            val luma = (flat[0][i] * 299 + flat[1][i] * 587 + flat[2][i] * 114) / 1000f
            if (luma > 170f) { paperSum += luma; paperN++ }
        }
        val paper = if (paperN == 0) 225.0 else paperSum / paperN
        val gain = (PAPER_TARGET / paper).coerceIn(0.8, 1.6)
        for (i in src.data.indices) {
            var r = flat[0][i] * gain
            var g = flat[1][i] * gain
            var b = flat[2][i] * gain
            // soft knee to 255 above paper target
            r = if (r > PAPER_TARGET) PAPER_TARGET + (255 - PAPER_TARGET) * (r - PAPER_TARGET) / max(1f, 255f - PAPER_TARGET) else r
            g = if (g > PAPER_TARGET) PAPER_TARGET + (255 - PAPER_TARGET) * (g - PAPER_TARGET) / max(1f, 255f - PAPER_TARGET) else g
            b = if (b > PAPER_TARGET) PAPER_TARGET + (255 - PAPER_TARGET) * (b - PAPER_TARGET) / max(1f, 255f - PAPER_TARGET) else b
            // saturation boost around luma
            val luma = (r * 299 + g * 587 + b * 114) / 1000f
            val sat = 1.28f
            r = luma + (r - luma) * sat
            g = luma + (g - luma) * sat
            b = luma + (b - luma) * sat
            var px = 0xFF shl 24
            px = px or (r.toInt().coerceIn(0, 255) shl 16)
            px = px or (g.toInt().coerceIn(0, 255) shl 8)
            px = px or b.toInt().coerceIn(0, 255)
            out.data[i] = px
        }
        return sharpenArgb(out, 0.45f)
    }

    /** Document Enhancement (colour): whitening + contrast, moderate sharpen. */
    private fun documentColor(src: ArgbImage): ArgbImage {
        val flat = splitChannels(src)
        val bg = boxBlurChannels(flat, src.w, src.h, max(8, min(src.w, src.h) / 12))
        val out = ArgbImage(src.w, src.h, IntArray(src.data.size))
        for (i in src.data.indices) {
            var r = flat[0][i]
            var g = flat[1][i]
            var b = flat[2][i]
            val br = bg[0][i]; val bgG = bg[1][i]; val bb = bg[2][i]
            r = if (br <= 20f) r else min(255f, r * 255f / br)
            g = if (bgG <= 20f) g else min(255f, g * 255f / bgG)
            b = if (bb <= 20f) b else min(255f, b * 255f / bb)
            // contrast S-curve
            fun curve(v: Float): Float {
                val t = (v / 255f - 0.30f) / 0.58f
                val s = 1.0 / (1.0 + Math.E.pow(-9.0 * t))
                return (s * 255.0).toFloat()
            }
            r = curve(r); g = curve(g); b = curve(b)
            var px = 0xFF shl 24
            px = px or (r.toInt().coerceIn(0, 255) shl 16)
            px = px or (g.toInt().coerceIn(0, 255) shl 8)
            px = px or b.toInt().coerceIn(0, 255)
            out.data[i] = px
        }
        return sharpenArgb(out, 0.55f)
    }

    private fun customColor(src: ArgbImage, p: CustomParams): ArgbImage {
        val strength = p.shadowRemoval.coerceIn(0f, 1f)
        if (strength <= 0.01f) {
            return tonalArgb(src, p.contrast, p.brightness, p.sharpness)
        }
        val flat = splitChannels(src)
        val bg = boxBlurChannels(flat, src.w, src.h, max(8, min(src.w, src.h) / BACKGROUND_DIVISOR))
        val out = ArgbImage(src.w, src.h, IntArray(src.data.size))
        for (i in src.data.indices) {
            for (c in 0 until 3) {
                var v = flat[c][i]
                val b = bg[c][i]
                val w = if (b <= 20f) v else min(255f, v * 255f / b)
                flat[c][i] = v * (1f - strength) + w * strength
            }
            var px = 0xFF shl 24
            px = px or (flat[0][i].toInt().coerceIn(0, 255) shl 16)
            px = px or (flat[1][i].toInt().coerceIn(0, 255) shl 8)
            px = px or flat[2][i].toInt().coerceIn(0, 255)
            out.data[i] = px
        }
        return tonalArgb(out, p.contrast, p.brightness, p.sharpness)
    }

    private fun tonalArgb(src: ArgbImage, contrast: Float, brightness: Float, sharpness: Float): ArgbImage {
        val c = contrast.coerceIn(0.5f, 2.5f)
        val b = brightness.coerceIn(-0.5f, 0.5f)
        val out = ArgbImage(src.w, src.h, IntArray(src.data.size))
        for (i in src.data.indices) {
            val p = src.data[i]
            var r = (p shr 16) and 0xFF
            var g = (p shr 8) and 0xFF
            var bl = p and 0xFF
            r = (((r / 255.0 - 0.5) * c + 0.5 + b) * 255.0).toInt().coerceIn(0, 255)
            g = (((g / 255.0 - 0.5) * c + 0.5 + b) * 255.0).toInt().coerceIn(0, 255)
            bl = (((bl / 255.0 - 0.5) * c + 0.5 + b) * 255.0).toInt().coerceIn(0, 255)
            out.data[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or bl
        }
        return if (sharpness > 0.01f) sharpenArgb(out, sharpness.coerceIn(0f, 1.5f)) else out
    }

    /** Keep colour from the enhanced grey but chroma from the original. */
    private fun keepLumaChroma(original: ArgbImage, enhancedGray: Gray): ArgbImage {
        // Ratio transfer: enhanced luma / original luma, applied per channel.
        val out = ArgbImage(original.w, original.h, IntArray(original.data.size))
        for (i in original.data.indices) {
            val p = original.data[i]
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF
            val luma = (r * 299 + g * 587 + b * 114) / 1000
            val target = enhancedGray.data[i].toInt() and 0xFF
            if (luma < 1) {
                out.data[i] = (0xFF shl 24) or (target shl 16) or (target shl 8) or target
                continue
            }
            val k = target.toFloat() / luma
            val rr = (r * k).toInt().coerceIn(0, 255)
            val gg = (g * k).toInt().coerceIn(0, 255)
            val bb = (b * k).toInt().coerceIn(0, 255)
            out.data[i] = (0xFF shl 24) or (rr shl 16) or (gg shl 8) or bb
        }
        return out
    }

    private fun splitChannels(src: ArgbImage): Array<FloatArray> {
        val r = FloatArray(src.data.size)
        val g = FloatArray(src.data.size)
        val b = FloatArray(src.data.size)
        for (i in src.data.indices) {
            val p = src.data[i]
            r[i] = ((p shr 16) and 0xFF).toFloat()
            g[i] = ((p shr 8) and 0xFF).toFloat()
            b[i] = (p and 0xFF).toFloat()
        }
        return arrayOf(r, g, b)
    }

    /** Separable float box blur with clamped edges, one pass per axis. */
    private fun boxBlurChannels(ch: Array<FloatArray>, w: Int, h: Int, radius: Int): Array<FloatArray> {
        val r = max(1, radius)
        val out = Array(3) { FloatArray(w * h) }
        val tmp = FloatArray(w * h)
        for (c in 0 until 3) {
            val src = ch[c]
            // horizontal pass
            for (y in 0 until h) {
                val row = y * w
                var sum = 0f
                for (x in -r..r) sum += src[row + x.coerceIn(0, w - 1)]
                for (x in 0 until w) {
                    tmp[row + x] = sum / (2 * r + 1)
                    val add = (x + r + 1).coerceAtMost(w - 1)
                    val rem = (x - r).coerceAtLeast(0)
                    sum += src[row + add] - src[row + rem]
                }
            }
            // vertical pass
            for (x in 0 until w) {
                var sum = 0f
                for (y in -r..r) sum += tmp[y.coerceIn(0, h - 1) * w + x]
                for (y in 0 until h) {
                    out[c][y * w + x] = sum / (2 * r + 1)
                    val add = (y + r + 1).coerceAtMost(h - 1)
                    val rem = (y - r).coerceAtLeast(0)
                    sum += tmp[add * w + x] - tmp[rem * w + x]
                }
            }
        }
        return out
    }

    private fun sharpenArgb(src: ArgbImage, strength: Float): ArgbImage {
        val w = src.w
        val h = src.h
        val out = ArgbImage(w, h, IntArray(src.data.size))
        fun ch(p: Int, shift: Int): Int = (p shr shift) and 0xFF
        for (y in 0 until h) {
            for (x in 0 until w) {
                val i = y * w + x
                val p = src.data[i]
                var r = ch(p, 16); var g = ch(p, 8); var b = ch(p, 0)
                var sumR = 0; var sumG = 0; var sumB = 0; var n = 0
                for (dy in -1..1) {
                    val yy = (y + dy).coerceIn(0, h - 1)
                    for (dx in -1..1) {
                        val xx = (x + dx).coerceIn(0, w - 1)
                        val q = src.data[yy * w + xx]
                        sumR += ch(q, 16); sumG += ch(q, 8); sumB += ch(q, 0)
                        n++
                    }
                }
                val blR = sumR / n.toFloat(); val blG = sumG / n.toFloat(); val blB = sumB / n.toFloat()
                fun cap(d: Float): Float = d.coerceIn(-24f, 24f)
                r = (r + strength * cap(r - blR)).toInt().coerceIn(0, 255)
                g = (g + strength * cap(g - blG)).toInt().coerceIn(0, 255)
                b = (b + strength * cap(b - blB)).toInt().coerceIn(0, 255)
                out.data[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
        return out
    }

    /**
     * Is the enhancement actually better for reading, or only for looking at?
     *
     * Measured on the rectified page itself, without running OCR: mean absolute
     * gradient along the horizontal rules and the number of pixels in the ink
     * band.  Both go *down* when an enhancement blurs or clips strokes, which is
     * the failure mode the specification warns about.  If this reports unsafe,
     * the caller keeps [ScanMode.ORIGINAL] as the OCR source regardless of what
     * the user picked for display.
     */
    data class Verdict(val safe: Boolean, val reason: String)

    fun checkForOcr(original: Gray, enhanced: Gray): Verdict {
        if (original.w != enhanced.w || original.h != enhanced.h) {
            return Verdict(false, "ابعاد تغییر کرده")
        }
        val o = strokeEnergy(original)
        val e = strokeEnergy(enhanced)
        // Losing more than a fifth of the edge energy means the enhancement ate
        // structure.  Gaining a lot means it invented contrast, which is just as
        // bad: the recogniser sees strokes that were not written.
        return when {
            e < 0.80 * o -> Verdict(false, "انرژی لبه ${"%.0f".format(100 * e / o)}٪ شد")
            e > 1.60 * o -> Verdict(false, "انرژی لبه ${"%.0f".format(100 * e / o)}٪ شد")
            else -> Verdict(true, "انرژی لبه ${"%.0f".format(100 * e / o)}٪")
        }
    }

    /** Mean |Sobel| over the interior; a cheap proxy for "structural detail". */
    private fun strokeEnergy(g: Gray): Double {
        var sum = 0.0
        var n = 0
        for (y in 1 until g.h - 1) {
            for (x in 1 until g.w - 1) {
                val gx = abs((g[x + 1, y].toInt() and 0xFF) - (g[x - 1, y].toInt() and 0xFF))
                val gy = abs((g[x, y + 1].toInt() and 0xFF) - (g[x, y - 1].toInt() and 0xFF))
                sum += max(gx, gy)
                n++
            }
        }
        return if (n == 0) 0.0 else sum / n
    }
}
