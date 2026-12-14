package ir.atieh.formocr.pipeline

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Pure-Kotlin image primitives used by the form pipeline.
 *
 * The app deliberately avoids OpenCV: a full OpenCV payload adds ~40 MB of
 * native code for a handful of operations.  Everything the grid detector needs
 * is a small, well-understood subset of morphology, projection and Hough
 * transforms, implemented here so it runs identically on the device and in the
 * JVM unit tests.
 *
 * All images are single-channel [Gray] (0 = black ink, 255 = paper).
 */
class Gray(val w: Int, val h: Int, val data: ByteArray) {
    init {
        require(data.size == w * h) { "Gray($w x $h) needs ${w * h} bytes, got ${data.size}" }
    }

    operator fun get(x: Int, y: Int): Int = data[y * w + x].toInt() and 0xFF
    operator fun set(x: Int, y: Int, v: Int) { data[y * w + x] = v.toByte() }

    fun copy(): Gray = Gray(w, h, data.copyOf())

    companion object {
        fun of(w: Int, h: Int, fill: Int = 255): Gray =
            Gray(w, h, ByteArray(w * h) { fill.toByte() })
    }
}

object ImageOps {

    // ------------------------------------------------------------- luminance
    /** Build a [Gray] from packed ARGB ints. */
    fun fromArgb(argb: IntArray, w: Int, h: Int): Gray {
        val out = ByteArray(w * h)
        for (i in argb.indices) {
            val p = argb[i]
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF
            // Rec.601 luma; integer maths keeps it fast on low-end phones
            out[i] = ((r * 299 + g * 587 + b * 114) / 1000).toByte()
        }
        return Gray(w, h, out)
    }

    /**
     * Resize so the width becomes [targetWidth], preserving aspect ratio.
     *
     * Unlike [resizeIfNeeded] (which only *grows* an image by a factor), this
     * always produces a frame of exactly [targetWidth]: the document detector
     * wants a fixed working width regardless of the megapixel count of the
     * source, and it cannot express that with a growth factor.
     */
    /**
     * Plain rectangle copy, clamped to the image.
     *
     * Used by the training centre to cut a hand-selected region out of a page;
     * unlike [cropResize] it never scales, because a training crop must keep the
     * ink exactly as the camera produced it.
     */
    fun crop(src: Gray, x0: Int, y0: Int, x1: Int, y1: Int): Gray {
        val l = x0.coerceIn(0, src.w - 1)
        val t = y0.coerceIn(0, src.h - 1)
        val r = x1.coerceIn(l + 1, src.w)
        val b = y1.coerceIn(t + 1, src.h)
        val w = r - l
        val h = b - t
        val out = ByteArray(w * h)
        for (y in 0 until h) {
            System.arraycopy(src.data, (t + y) * src.w + l, out, y * w, w)
        }
        return Gray(w, h, out)
    }

    fun resizeToWidth(src: Gray, targetWidth: Int): Gray {
        val w = targetWidth.coerceAtLeast(8)
        if (src.w == w) return src
        val h = max(1, (src.h * (w.toDouble() / src.w)).roundToInt())
        return cropResize(src, 0, 0, src.w, src.h, w, h)
    }

    /**
     * Variance of the discrete Laplacian — the standard cheap focus score.
     *
     * A sharp page has strong second derivatives at the glyph strokes; a blurry
     * one is flat except for the lighting gradient.  Normalised to the 0..255
     * range of the input so the same threshold means the same thing on every
     * capture.
     */
    fun laplacianVariance(gray: Gray): Double {
        if (gray.w < 3 || gray.h < 3) return 0.0
        var sum = 0.0
        var sum2 = 0.0
        var n = 0L
        for (y in 1 until gray.h - 1) {
            val row = y * gray.w
            for (x in 1 until gray.w - 1) {
                val c = gray.data[row + x].toInt() and 0xFF
                val lap = (gray.data[row - gray.w + x].toInt() and 0xFF) +
                    (gray.data[row + gray.w + x].toInt() and 0xFF) +
                    (gray.data[row + x - 1].toInt() and 0xFF) +
                    (gray.data[row + x + 1].toInt() and 0xFF) - 4 * c
                sum += lap
                sum2 += (lap.toLong() * lap).toDouble()
                n++
            }
        }
        if (n < 4) return 0.0
        val mean = sum / n
        val v = sum2 / n - mean * mean
        return if (v > 0.0) v else 0.0
    }

    /** Fast box downscale (area average), used before the grid detector runs. */
    fun downscale(src: Gray, maxDim: Int): Gray {
        val s = max(src.w, src.h)
        if (s <= maxDim) return src
        val f = s.toDouble() / maxDim
        val nw = max(1, (src.w / f).roundToInt())
        val nh = max(1, (src.h / f).roundToInt())
        val out = Gray.of(nw, nh)
        val xr = src.w.toDouble() / nw
        val yr = src.h.toDouble() / nh
        for (y in 0 until nh) {
            val y0 = (y * yr).toInt().coerceIn(0, src.h - 1)
            val y1 = ((y + 1) * yr).toInt().coerceIn(y0 + 1, src.h)
            for (x in 0 until nw) {
                val x0 = (x * xr).toInt().coerceIn(0, src.w - 1)
                val x1 = ((x + 1) * xr).toInt().coerceIn(x0 + 1, src.w)
                var sum = 0L
                var n = 0
                for (yy in y0 until y1) {
                    val row = yy * src.w
                    for (xx in x0 until x1) {
                        sum += src.data[row + xx].toInt() and 0xFF
                        n++
                    }
                }
                out[x, y] = (sum / max(1, n)).toInt()
            }
        }
        return out
    }

    // ------------------------------------------------------------ morphology
    /** Horizontal opening with a 1-pixel-tall structuring element of length [len]. */
    fun openHorizontal(bin: Gray, len: Int): Gray {
        // erosion: a pixel survives when the whole run of `len` is black
        val e = Gray.of(bin.w, bin.h, 0)
        for (y in 0 until bin.h) {
            val row = y * bin.w
            var run = 0
            for (x in 0 until bin.w) {
                if (bin.data[row + x].toInt() and 0xFF != 0) run++ else run = 0
                if (run >= len) e[x - len + 1, y] = 255
            }
        }
        // dilation of the erosion restores the length
        val d = Gray.of(bin.w, bin.h, 0)
        for (y in 0 until bin.h) {
            for (x in 0 until bin.w) {
                if (e[x, y] == 0) continue
                for (k in 0 until len) {
                    val xx = x + k
                    if (xx < bin.w) d[xx, y] = 255
                }
            }
        }
        return d
    }

    /** Vertical opening. */
    /**
     * Horizontal *closing*: dilate then erode with a `len`-wide kernel.
     *
     * The dual of [openHorizontal], and the operation the table grid was missing.
     * A printed rule that is faint, or interrupted where the scan lost
     * contrast, arrives as several short runs; an opening deletes exactly those,
     * which is why a faint table was reported as "only 3 horizontal lines".  A
     * closing first bridges the gaps, and the opening that follows in the caller
     * then measures the bridged rule as the long run it always was.
     *
     * (This is the (40,1) → `morphologyEx(..., MORPH_CLOSE, ...)` recipe from the
     * OpenCV literature, written out for the binary mask this pipeline keeps.)
     */
    fun closeHorizontal(bin: Gray, len: Int): Gray {
        val l = len.coerceAtLeast(2)
        // dilate
        val d = Gray.of(bin.w, bin.h, 0)
        for (y in 0 until bin.h) {
            val row = y * bin.w
            for (x in 0 until bin.w) {
                if (bin.data[row + x].toInt() and 0xFF == 0) continue
                val end = min(bin.w, x + l)
                for (xx in x until end) d[xx, y] = 255
            }
        }
        // Erode back, with the outside of the image counting as ink.
        //
        // A rule that runs to the edge of the table must not be shortened by
        // the erosion: with the default "outside is dark" the last l-1 pixels
        // of every border-touching rule would be removed, and on a 1250 px
        // table with an 89 px bridge that is 14 % of the rule's length — enough
        // to fail the coverage bar the second pass exists to clear.
        val e = Gray.of(bin.w, bin.h, 0)
        for (y in 0 until bin.h) {
            val row = y * bin.w
            var run = l - 1
            for (x in 0 until bin.w) {
                if (d.data[row + x].toInt() and 0xFF != 0) run++ else run = 0
                // The window may start left of the image (the seed), and a
                // negative index would land on the previous row of the flat
                // buffer — 39 stray pixels on the row above the rule.
                val sx = x - l + 1
                if (run >= l && sx >= 0) e[sx, y] = 255
            }
            val tail = min(run, bin.w)
            for (x in bin.w - tail until bin.w) if (tail > 0) e[x, y] = 255
        }
        return e
    }

    /** Vertical closing; see [closeHorizontal]. */
    fun closeVertical(bin: Gray, len: Int): Gray {
        val l = len.coerceAtLeast(2)
        val d = Gray.of(bin.w, bin.h, 0)
        for (x in 0 until bin.w) {
            for (y in 0 until bin.h) {
                if (bin[x, y] == 0) continue
                val end = min(bin.h, y + l)
                for (yy in y until end) d[x, yy] = 255
            }
        }
        val e = Gray.of(bin.w, bin.h, 0)
        for (x in 0 until bin.w) {
            var run = l - 1
            for (y in 0 until bin.h) {
                if (d[x, y] != 0) run++ else run = 0
                val sy = y - l + 1
                if (run >= l && sy >= 0) e[x, sy] = 255
            }
            val tail = min(run, bin.h)
            for (y in bin.h - tail until bin.h) if (tail > 0) e[x, y] = 255
        }
        return e
    }

    fun openVertical(bin: Gray, len: Int): Gray {
        val e = Gray.of(bin.w, bin.h, 0)
        for (x in 0 until bin.w) {
            var run = 0
            for (y in 0 until bin.h) {
                if (bin[x, y] != 0) run++ else run = 0
                if (run >= len) e[x, y - len + 1] = 255
            }
        }
        val d = Gray.of(bin.w, bin.h, 0)
        for (y in 0 until bin.h) {
            for (x in 0 until bin.w) {
                if (e[x, y] == 0) continue
                for (k in 0 until len) {
                    val yy = y + k
                    if (yy < bin.h) d[x, yy] = 255
                }
            }
        }
        return d
    }

    /**
     * Square binary closing: dilate then erode with a [size] x [size] box.
     *
     * Used by [DocumentDetector] to bridge the gaps that printed text and
     * handwriting punch into the paper's silhouette.  The radius has to stay
     * small -- a large close will also bridge the paper to whatever bright
     * object happens to be behind it, merging two regions into a shape that has
     * no four-cornered interpretation.
     */
    fun close(bin: Gray, size: Int): Gray = erodeSquare(dilateSquare(bin, size), size)

    /** Square binary opening: erode then dilate. Removes specks. */
    fun openSquare(bin: Gray, size: Int): Gray = dilateSquare(erodeSquare(bin, size), size)

    fun dilateSquare(bin: Gray, size: Int): Gray {
        val r = max(1, size / 2)
        val out = Gray.of(bin.w, bin.h, 0)
        // Separable: horizontal then vertical, which turns O(size^2) per pixel
        // into two O(size) passes and is what makes this affordable per frame.
        val tmp = Gray.of(bin.w, bin.h, 0)
        for (y in 0 until bin.h) {
            for (x in 0 until bin.w) {
                var hit = false
                val x0 = max(0, x - r)
                val x1 = min(bin.w - 1, x + r)
                var xx = x0
                while (xx <= x1) {
                    if (bin[xx, y] != 0) { hit = true; break }
                    xx++
                }
                if (hit) tmp[x, y] = 255
            }
        }
        for (y in 0 until bin.h) {
            val y0 = max(0, y - r)
            val y1 = min(bin.h - 1, y + r)
            for (x in 0 until bin.w) {
                var hit = false
                var yy = y0
                while (yy <= y1) {
                    if (tmp[x, yy] != 0) { hit = true; break }
                    yy++
                }
                if (hit) out[x, y] = 255
            }
        }
        return out
    }

    fun erodeSquare(bin: Gray, size: Int): Gray {
        val r = max(1, size / 2)
        val tmp = Gray.of(bin.w, bin.h, 0)
        val out = Gray.of(bin.w, bin.h, 0)
        for (y in 0 until bin.h) {
            for (x in 0 until bin.w) {
                var all = true
                val x0 = max(0, x - r)
                val x1 = min(bin.w - 1, x + r)
                var xx = x0
                while (xx <= x1) {
                    if (bin[xx, y] == 0) { all = false; break }
                    xx++
                }
                if (all) tmp[x, y] = 255
            }
        }
        for (y in 0 until bin.h) {
            val y0 = max(0, y - r)
            val y1 = min(bin.h - 1, y + r)
            for (x in 0 until bin.w) {
                var all = true
                var yy = y0
                while (yy <= y1) {
                    if (tmp[x, yy] == 0) { all = false; break }
                    yy++
                }
                if (all) out[x, y] = 255
            }
        }
        return out
    }

    // ------------------------------------------------------------ binarising
    /**
     * Adaptive (Sauvola-style) binarisation that returns an *ink mask*
     * (255 where there is ink).  Using a local threshold rather than a global
     * one is essential: the reference photos have a strong shadow gradient and
     * a global Otsu threshold erases whole columns.
     */
    fun adaptiveInk(gray: Gray, window: Int = 41, k: Double = 0.50): Gray {
        val integral = LongArray((gray.w + 1) * (gray.h + 1))
        val integral2 = DoubleArray((gray.w + 1) * (gray.h + 1))
        for (y in 0 until gray.h) {
            var s = 0L
            var s2 = 0.0
            for (x in 0 until gray.w) {
                val v = gray[x, y]
                s += v
                s2 += (v * v).toDouble()
                integral[(y + 1) * (gray.w + 1) + (x + 1)] =
                    integral[y * (gray.w + 1) + (x + 1)] + s
                integral2[(y + 1) * (gray.w + 1) + (x + 1)] =
                    integral2[y * (gray.w + 1) + (x + 1)] + s2
            }
        }
        val out = Gray.of(gray.w, gray.h, 0)
        val r = window / 2
        val W = gray.w + 1
        for (y in 0 until gray.h) {
            val y0 = max(0, y - r); val y1 = min(gray.h - 1, y + r)
            for (x in 0 until gray.w) {
                val x0 = max(0, x - r); val x1 = min(gray.w - 1, x + r)
                val n = ((x1 - x0 + 1) * (y1 - y0 + 1)).toDouble()
                val a = y0 * W + x0
                val b = y0 * W + (x1 + 1)
                val c = (y1 + 1) * W + x0
                val d = (y1 + 1) * W + (x1 + 1)
                val sum = integral[d] - integral[b] - integral[c] + integral[a]
                val sum2 = integral2[d] - integral2[b] - integral2[c] + integral2[a]
                val mean = sum / n
                val varv = max(0.0, sum2 / n - mean * mean)
                val std = sqrt(varv)
                // Local contrast threshold: a pixel is ink when it is darker
                // than its neighbourhood by more than `k` local standard
                // deviations.
                //
                // The previous formula was
                //     thr = mean * (1 - k * (std / 128 - 1))
                // which is arithmetic taken from the whole-image normalisation
                // applied per-window, and it is wrong in the one case that
                // matters: on blank paper std is small, so the multiplier
                // becomes (1 + k) and the threshold lands *above* the page mean
                // -- measured at 261 against a page mean of 234.  Every pixel
                // then passes as ink (70 % of the page, measured), there are no
                // rules left to find, and every downstream stage fails.  It also
                // explains an endless skew of "6.00 degrees": with a saturated
                // mask the projection score is noise, so the argmax lands on the
                // search limit.
                val thr = mean - k * std
                out[x, y] = if (gray[x, y] < thr) 255 else 0
            }
        }
        return out
    }

    /** Global Otsu threshold; used for already-clean cell crops. */
    /**
     * Otsu over an externally built 256-bin histogram.
     *
     * The document stage needs a threshold on a *gradient magnitude* array,
     * which is not a [Gray] and cannot be passed to [otsu].  Sharing the
     * algorithm rather than re-deriving it keeps the two thresholds behaving
     * the same way.
     */
    fun otsuHistogram(hist: IntArray, total: Int): Int {
        if (total <= 0) return 128
        var sum = 0.0
        for (i in 0..255) sum += i.toDouble() * hist[i]
        var sumB = 0.0
        var wB = 0
        var best = 0.0
        var thr = 128
        for (i in 0..255) {
            wB += hist[i]
            if (wB == 0) continue
            val wF = total - wB
            if (wF == 0) break
            sumB += i.toDouble() * hist[i]
            val mB = sumB / wB
            val mF = (sum - sumB) / wF
            val between = wB.toDouble() * wF * (mB - mF) * (mB - mF)
            if (between > best) { best = between; thr = i }
        }
        return thr
    }

    fun otsu(gray: Gray): Int {
        val hist = IntArray(256)
        for (b in gray.data) hist[b.toInt() and 0xFF]++
        val total = gray.data.size
        var sum = 0.0
        for (i in 0..255) sum += i.toDouble() * hist[i]
        var sumB = 0.0
        var wB = 0
        var best = 0.0
        var thr = 128
        for (i in 0..255) {
            wB += hist[i]
            if (wB == 0) continue
            val wF = total - wB
            if (wF == 0) break
            sumB += i.toDouble() * hist[i]
            val mB = sumB / wB
            val mF = (sum - sumB) / wF
            val between = wB.toDouble() * wF * (mB - mF) * (mB - mF)
            if (between > best) { best = between; thr = i }
        }
        return thr
    }

    // ----------------------------------------------------------- background
    /**
     * Flatten uneven illumination: divide by a heavily blurred copy of the
     * image, which removes shadows and paper texture while keeping thin
     * strokes (unlike a hard threshold, which would eat Persian dots).
     */
    fun flattenBackground(gray: Gray, radius: Int = 24): Gray {
        val bg = boxBlur(gray, radius)
        val out = Gray.of(gray.w, gray.h)
        for (i in gray.data.indices) {
            val g = gray.data[i].toInt() and 0xFF
            val b = bg.data[i].toInt() and 0xFF
            val v = if (b == 0) 255 else min(255, (g * 255) / b)
            out.data[i] = v.toByte()
        }
        return out
    }

    /**
     * 3x3 median.  The one denoiser that is safe for thin strokes: it removes
     * isolated speckle (sensor noise at high ISO, JPEG ringing) without
     * shifting an edge or thinning a 1 px stroke, which is why it is used
     * instead of a Gaussian or a bilateral filter.  Stems of «۱» and the dots
     * of Persian letters are exactly the features a blur would destroy.
     */
    fun median3(src: Gray): Gray {
        val w = src.w
        val h = src.h
        if (w < 3 || h < 3) return src
        val out = Gray.of(w, h)
        // The border is copied: a median over a partially-filled window would
        // darken the page edge and the grid detector reads the outer rule there.
        for (x in 0 until w) {
            out[x, 0] = src[x, 0]
            out[x, h - 1] = src[x, h - 1]
        }
        for (y in 0 until h) {
            out[0, y] = src[0, y]
            out[w - 1, y] = src[w - 1, y]
        }
        val v = IntArray(9)
        for (y in 1 until h - 1) {
            val row = y * w
            for (x in 1 until w - 1) {
                var i = 0
                for (dy in -1..1) {
                    val r = row + dy * w
                    for (dx in -1..1) {
                        v[i++] = src.data[r + x + dx].toInt() and 0xFF
                    }
                }
                // Insertion sort of nine values: branch-predictable and faster
                // than a generic sort for this fixed size.
                for (a in 1 until 9) {
                    val key = v[a]
                    var b = a - 1
                    while (b >= 0 && v[b] > key) {
                        v[b + 1] = v[b]
                        b--
                    }
                    v[b + 1] = key
                }
                out.data[row + x] = v[4].toByte()
            }
        }
        return out
    }

    fun boxBlur(src: Gray, radius: Int): Gray {
        val w = src.w; val h = src.h
        val tmp = IntArray(w * h)
        val out = Gray.of(w, h)
        // horizontal
        for (y in 0 until h) {
            var sum = 0L
            val row = y * w
            for (x in -radius..radius) sum += src.data[row + x.coerceIn(0, w - 1)].toInt() and 0xFF
            for (x in 0 until w) {
                tmp[row + x] = (sum / (2 * radius + 1)).toInt()
                val add = (x + radius + 1).coerceAtMost(w - 1)
                val rem = (x - radius).coerceAtLeast(0)
                sum += (src.data[row + add].toInt() and 0xFF) - (src.data[row + rem].toInt() and 0xFF)
            }
        }
        // vertical
        for (x in 0 until w) {
            var sum = 0L
            for (y in -radius..radius) sum += tmp[y.coerceIn(0, h - 1) * w + x]
            for (y in 0 until h) {
                out[x, y] = (sum / (2 * radius + 1)).toInt()
                val add = (y + radius + 1).coerceAtMost(h - 1)
                val rem = (y - radius).coerceAtLeast(0)
                sum += tmp[add * w + x].toLong() - tmp[rem * w + x].toLong()
            }
        }
        return out
    }

    // ---------------------------------------------------------------- rotate

    /**
     * Rotate by an exact multiple of 90 degrees.
     *
     * [rotate] runs a general affine warp; at 90 degrees its cos/sin are not
     * exactly 0/1, every sample lands between pixels, and a page whose rules
     * were one pixel wide comes out blurred.  A transposition is exact and
     * costs no interpolation, and right angles are the only ones the right-
     * angle orientation search ever asks for.
     *
     * 90 means clockwise.
     */
    fun rotateRightAngle(src: Gray, degrees: Int): Gray {
        val d = ((degrees % 360) + 360) % 360
        if (d == 0) return src.copy()
        val dst = Gray.of(if (d == 180) src.w else src.h, if (d == 180) src.h else src.w, 0)
        for (y in 0 until src.h) {
            for (x in 0 until src.w) {
                val v = src[x, y]
                when (d) {
                    90 -> dst[src.h - 1 - y, x] = v
                    180 -> dst[src.w - 1 - x, src.h - 1 - y] = v
                    else -> dst[y, src.w - 1 - x] = v
                }
            }
        }
        return dst
    }

    fun rotate(src: Gray, degrees: Double): Gray {
        val rad = Math.toRadians(degrees)
        val cos = Math.cos(rad); val sin = Math.sin(rad)
        val cx = src.w / 2.0; val cy = src.h / 2.0
        val out = Gray.of(src.w, src.h)
        for (y in 0 until src.h) {
            for (x in 0 until src.w) {
                val dx = x - cx; val dy = y - cy
                val sx = (cos * dx - sin * dy + cx)
                val sy = (sin * dx + cos * dy + cy)
                out[x, y] = bilinear(src, sx, sy)
            }
        }
        return out
    }

    /**
     * Rotate a **binary ink mask** (0 = paper, 255 = ink).
     *
     * The difference from [rotate] is the value used outside the source: white.
     * [bilinear] returns 255 out of bounds, which is correct for a photograph
     * -- paper is white -- but is exactly wrong for a mask, where 255 means
     * INK.  A rotated mask therefore acquired a wedge of "ink" along whichever
     * borders the rotation exposed, and the wedge grows with the angle.  When
     * the skew estimator scored those projections it saw the score rise
     * monotonically with the angle, and -- because the true peak sat at a
     * quarter of the range -- it always ran to the end of the search.
     *
     * Measured on a page tilted 5 degrees: with [rotate] the best angle was
     * +12.00 (the limit) against a true peak of -5.00; with this function it is
     * -5.00, and the peak is sharp (2.03e9 against 7.46e8 at zero).
     */
    fun rotateMask(src: Gray, degrees: Double): Gray {
        val rad = Math.toRadians(degrees)
        val cos = Math.cos(rad); val sin = Math.sin(rad)
        val cx = src.w / 2.0; val cy = src.h / 2.0
        // 0 everywhere first: outside the source is "no ink", not "ink".
        val out = Gray.of(src.w, src.h, 0)
        for (y in 0 until src.h) {
            for (x in 0 until src.w) {
                val dx = x - cx; val dy = y - cy
                val sx = cos * dx - sin * dy + cx
                val sy = sin * dx + cos * dy + cy
                if (sx < 0 || sy < 0 || sx >= src.w - 1 || sy >= src.h - 1) continue
                // Nearest-neighbour on a mask: interpolating between "ink" and
                // "paper" invents grey, and the mask is a binary predicate.
                val v = src[(sx + 0.5).toInt().coerceIn(0, src.w - 1),
                            (sy + 0.5).toInt().coerceIn(0, src.h - 1)]
                out[x, y] = if (v != 0) 255 else 0
            }
        }
        return out
    }

    fun bilinear(src: Gray, fx: Double, fy: Double): Int {
        if (fx < 0 || fy < 0 || fx >= src.w - 1 || fy >= src.h - 1) return 255
        val x0 = fx.toInt(); val y0 = fy.toInt()
        val ax = fx - x0; val ay = fy - y0
        val p00 = src[x0, y0]; val p10 = src[x0 + 1, y0]
        val p01 = src[x0, y0 + 1]; val p11 = src[x0 + 1, y0 + 1]
        val top = p00 * (1 - ax) + p10 * ax
        val bot = p01 * (1 - ax) + p11 * ax
        return (top * (1 - ay) + bot * ay).roundToInt().coerceIn(0, 255)
    }

    /**
     * Bilinear resample to an exact size, allowing enlargement.
     *
     * [cropResize] averages source pixels, which is right for shrinking and
     * useless for growing: a 100x30 crop enlarged to 200x60 by area-averaging
     * stays blocky and every stroke keeps its original pixel steps.  The date
     * reader's fallback needs a genuine interpolation, because it enlarges a
     * small cell so the segmentation thresholds land where they were measured.
     */
    fun scaleTo(src: Gray, outW: Int, outH: Int): Gray {
        val w = max(1, outW)
        val h = max(1, outH)
        if (src.w == w && src.h == h) return src
        val out = Gray.of(w, h)
        val xr = (src.w - 1).toDouble() / max(1, w - 1)
        val yr = (src.h - 1).toDouble() / max(1, h - 1)
        for (y in 0 until h) {
            val sy = y * yr
            val y0 = sy.toInt().coerceIn(0, src.h - 1)
            val y1 = min(y0 + 1, src.h - 1)
            val ay = sy - y0
            for (x in 0 until w) {
                val sx = x * xr
                val x0 = sx.toInt().coerceIn(0, src.w - 1)
                val x1 = min(x0 + 1, src.w - 1)
                val ax = sx - x0
                val top = src[x0, y0] * (1 - ax) + src[x1, y0] * ax
                val bot = src[x0, y1] * (1 - ax) + src[x1, y1] * ax
                out[x, y] = (top * (1 - ay) + bot * ay).roundToInt().coerceIn(0, 255)
            }
        }
        return out
    }

    /** Scale so the height becomes [targetH], preserving the aspect ratio. */
    fun scaleToHeight(src: Gray, targetH: Int): Gray {
        if (src.h == targetH) return src
        val w = max(1, (src.w.toDouble() * targetH / src.h).roundToInt())
        return scaleTo(src, w, targetH)
    }

    /**
     * Unsharp mask: `src + amount * (src - blur(src))`.
     *
     * A camera capture of this form is measurably softer than a scan of it (the
     * device report that motivated this change logs "وضوح=۴۷۳" for the photo
     * against "۱۱۷۶۷" for the CamScanner scan, i.e. a focus/variance-of-Laplacian
     * score twenty-four times lower).  On such a cell the writer's 4-5 px
     * dot-zeros smear into their neighbours and the ten-slot skeleton collapses.
     * Sharpening before segmentation is the cheapest standard remedy, and it is
     * only ever applied as an *additional* hypothesis — never to a cell that
     * already segments.
     */
    fun unsharp(src: Gray, amount: Double = 0.9, radius: Int = 1): Gray {
        val r = radius.coerceAtLeast(1)
        val blur = CellPreparer.boxBlur(src, r)
        val out = Gray.of(src.w, src.h)
        for (i in out.data.indices) {
            val v = src.data[i].toInt() and 0xFF
            val sharp = v + amount * (v - blur[i])
            out.data[i] = sharp.roundToInt().coerceIn(0, 255).toByte()
        }
        return out
    }

    /**
     * Build a [Gray] from packed ARGB ints, applying a multiple of 90 degrees of
     * rotation while copying.
     *
     * The camera path used to build a rotated *bitmap* (`Bitmap.createBitmap`
     * with a matrix), which allocates a second full-frame ARGB buffer: on a
     * 4080x3060 sensor that is 49 MB on top of the 49 MB the decode already
     * took, and it is the single largest allocation in the app.  Rotating here
     * costs nothing extra because the destination is the (much smaller)
     * greyscale page, not a colour bitmap.
     */
    fun fromArgbRotated(argb: IntArray, w: Int, h: Int, rotationDegrees: Int): Gray {
        val r = normaliseRotation(rotationDegrees)
        val size = rotatedSize(w, h, r)
        val out = Gray.of(size[0], size[1])
        for (dy in 0 until size[1]) {
            for (dx in 0 until size[0]) {
                out[dx, dy] = luma(argb[rotatedIndex(dx, dy, size[0], size[1], r)])
            }
        }
        return out
    }

    /** 0, 90, 180 or 270 — the only rotations a camera reports. */
    fun normaliseRotation(degrees: Int): Int = ((degrees % 360) + 360) % 360 / 90 * 90

    /** Size of the frame after a clockwise rotation of [rotation] degrees. */
    fun rotatedSize(w: Int, h: Int, rotation: Int): IntArray {
        val r = normaliseRotation(rotation)
        return if (r == 90 || r == 270) intArrayOf(h, w) else intArrayOf(w, h)
    }

    /**
     * Index into the *source* row-major buffer of the pixel that lands at
     * `(dx, dy)` of a clockwise-rotated destination of size [destW] x [destH].
     *
     * The one place where the rotation arithmetic lives: the camera path reads
     * a bitmap row by row and writes straight into the greyscale page with this,
     * and [fromArgbRotated] uses it for the JVM tests, so the two cannot drift
     * apart.  Rotation is clockwise, which is what `ImageInfo.rotationDegrees`
     * and `ImageProxy.imageInfo.rotationDegrees` both report.
     */
    fun rotatedIndex(dx: Int, dy: Int, destW: Int, destH: Int, rotation: Int): Int {
        return when (normaliseRotation(rotation)) {
            90 -> {
                // dest is destW x destH = srcH x srcW
                val srcW = destH
                val srcH = destW
                val x = dy
                val y = srcH - 1 - dx
                y * srcW + x
            }
            180 -> {
                val srcW = destW
                val x = srcW - 1 - dx
                val y = destH - 1 - dy
                y * srcW + x
            }
            270 -> {
                val srcW = destH
                val x = srcW - 1 - dy
                val y = dx
                y * srcW + x
            }
            else -> dy * destW + dx
        }
    }

    /**
     * Where the source pixel `(x, y)` lands after a clockwise rotation: the
     * inverse of [rotatedIndex], as `[dx, dy]`.
     *
     * The camera path walks the decoded bitmap one source row at a time (which
     * keeps only one row of colour pixels alive) and therefore needs the forward
     * mapping; [fromArgbRotated] needs the inverse one.  Both are unit-tested
     * against each other, so a rotation cannot be half-applied.
     */
    fun rotationDestFor(x: Int, y: Int, w: Int, h: Int, rotation: Int): IntArray {
        return when (normaliseRotation(rotation)) {
            90 -> intArrayOf(h - 1 - y, x)
            180 -> intArrayOf(w - 1 - x, h - 1 - y)
            270 -> intArrayOf(y, w - 1 - x)
            else -> intArrayOf(x, y)
        }
    }

    /** Rec.601 luma, integer maths, as in [fromArgb]. */
    private fun luma(p: Int): Int {
        val r = (p shr 16) and 0xFF
        val g = (p shr 8) and 0xFF
        val b = p and 0xFF
        return (r * 299 + g * 587 + b * 114) / 1000
    }

    /** Area-average resample of a rectangle, with a perspective-free scale. */
    fun cropResize(src: Gray, x0: Int, y0: Int, x1: Int, y1: Int, outW: Int, outH: Int): Gray {
        val cw = max(1, x1 - x0); val ch = max(1, y1 - y0)
        val out = Gray.of(outW, outH)
        for (y in 0 until outH) {
            val sy0 = y0 + y * ch / outH
            val sy1 = max(sy0 + 1, y0 + (y + 1) * ch / outH)
            for (x in 0 until outW) {
                val sx0 = x0 + x * cw / outW
                val sx1 = max(sx0 + 1, x0 + (x + 1) * cw / outW)
                var sum = 0L; var n = 0
                for (yy in sy0 until min(sy1, src.h)) {
                    for (xx in sx0 until min(sx1, src.w)) {
                        if (xx < 0 || yy < 0) continue
                        sum += src[xx, yy]; n++
                    }
                }
                out[x, y] = if (n == 0) 255 else (sum / n).toInt()
            }
        }
        return out
    }

    /**
     * Crop a quadrilateral with bilinear sampling.  [quad] is ordered
     * top-left, top-right, bottom-right, bottom-left in image coordinates.
     */
    fun warpQuad(src: Gray, quad: FloatArray, outW: Int, outH: Int): Gray {
        require(quad.size == 8)
        val xs = FloatArray(4) { quad[it * 2] }
        val ys = FloatArray(4) { quad[it * 2 + 1] }
        // Solve the projective transform dst -> src (8 unknowns, 4 points).
        val m = solveHomography(
            doubleArrayOf(0.0, 0.0, outW.toDouble(), 0.0, outW.toDouble(), outH.toDouble(), 0.0, outH.toDouble()),
            doubleArrayOf(xs[0].toDouble(), ys[0].toDouble(), xs[1].toDouble(), ys[1].toDouble(),
                xs[2].toDouble(), ys[2].toDouble(), xs[3].toDouble(), ys[3].toDouble())
        )
        val out = Gray.of(outW, outH)
        for (y in 0 until outH) {
            for (x in 0 until outW) {
                val den = m[6] * x + m[7] * y + 1.0
                if (abs(den) < 1e-9) { out[x, y] = 255; continue }
                val sx = (m[0] * x + m[1] * y + m[2]) / den
                val sy = (m[3] * x + m[4] * y + m[5]) / den
                out[x, y] = bilinear(src, sx, sy)
            }
        }
        return out
    }

    /**
     * Least-squares homography from 4 (x,y) destination points to 4 (x,y)
     * source points.  Returns the 8 coefficients h0..h7 with h8 = 1, i.e. the
     * length of the array is exactly 8 — callers write the denominator as
     * `h[6]*x + h[7]*y + 1.0` and must never index element 8.
     */
    fun solveHomography(dst: DoubleArray, src: DoubleArray): DoubleArray {
        // Build the 8x9 system A * h = b, solved by Gaussian elimination.
        val A = Array(8) { DoubleArray(9) }
        for (i in 0 until 4) {
            val x = dst[i * 2]; val y = dst[i * 2 + 1]
            val u = src[i * 2]; val v = src[i * 2 + 1]
            val r0 = i * 2; val r1 = i * 2 + 1
            A[r0][0] = x; A[r0][1] = y; A[r0][2] = 1.0
            A[r0][6] = -x * u; A[r0][7] = -y * u; A[r0][8] = u
            A[r1][3] = x; A[r1][4] = y; A[r1][5] = 1.0
            A[r1][6] = -x * v; A[r1][7] = -y * v; A[r1][8] = v
        }
        for (col in 0 until 8) {
            var piv = col
            for (r in col + 1 until 8) if (abs(A[r][col]) > abs(A[piv][col])) piv = r
            val t = A[col]; A[col] = A[piv]; A[piv] = t
            val d = A[col][col]
            if (abs(d) < 1e-12) continue
            for (c in col..8) A[col][c] /= d
            for (r in 0 until 8) {
                if (r == col) continue
                val f = A[r][col]
                if (f == 0.0) continue
                for (c in col..8) A[r][c] -= f * A[col][c]
            }
        }
        return DoubleArray(8) { A[it][8] }
    }

    // --------------------------------------------------------- projections
    /** Fraction of rows that contain ink, per column. */
    /**
     * Horizontal extent of the pixels set in [bin], as `[x0, x1]` inclusive.
     *
     * Used as the denominator when a coverage ratio is meant to describe a
     * *table* rather than a whole page: printed rules span the table, and the
     * white margin around it would otherwise make every rule look short.
     * Falls back to the full width when the mask is empty.
     */
    fun inkColumnSpan(bin: Gray): IntArray {
        var left = -1
        var right = -1
        for (x in 0 until bin.w) {
            var any = false
            for (y in 0 until bin.h) {
                if (bin[x, y] != 0) { any = true; break }
            }
            if (any) {
                if (left < 0) left = x
                right = x
            }
        }
        if (left < 0) return intArrayOf(0, bin.w - 1)
        return intArrayOf(left, right)
    }

    fun columnCoverage(bin: Gray, y0: Int, y1: Int, dilate: Boolean = true): FloatArray {
        val out = FloatArray(bin.w)
        val a = max(0, y0); val b = min(bin.h, y1)
        if (b <= a) return out
        val n = (b - a).toFloat()
        for (x in 0 until bin.w) {
            var c = 0
            for (y in a until b) {
                var hit = bin[x, y] != 0
                if (!hit && dilate) {
                    if (x > 0 && bin[x - 1, y] != 0) hit = true
                    else if (x < bin.w - 1 && bin[x + 1, y] != 0) hit = true
                }
                if (hit) c++
            }
            out[x] = c / n
        }
        return out
    }

    /** Fraction of columns that contain ink, per row. */
    fun rowCoverage(bin: Gray, x0: Int, x1: Int, dilate: Boolean = true): FloatArray {
        val out = FloatArray(bin.h)
        val a = max(0, x0); val b = min(bin.w, x1)
        if (b <= a) return out
        val n = (b - a).toFloat()
        for (y in 0 until bin.h) {
            var c = 0
            for (x in a until b) {
                var hit = bin[x, y] != 0
                if (!hit && dilate) {
                    if (y > 0 && bin[x, y - 1] != 0) hit = true
                    else if (y < bin.h - 1 && bin[x, y + 1] != 0) hit = true
                }
                if (hit) c++
            }
            out[y] = c / n
        }
        return out
    }
    // ------------------------------------------------------- cell conveniences

    /** Nearest-neighbour-free bilinear scale by an arbitrary factor. */
    fun resizeIfNeeded(src: Gray, factor: Double): Gray {
        if (factor <= 1.0) return src
        val nw = max(1, (src.w * factor).roundToInt())
        val nh = max(1, (src.h * factor).roundToInt())
        return cropResize(src, 0, 0, src.w, src.h, nw, nh)
    }

    /** Pad with paper white on all sides; Tesseract needs a quiet border. */
    fun padWhite(src: Gray, pad: Int): Gray {
        val out = Gray.of(src.w + 2 * pad, src.h + 2 * pad, 255)
        for (y in 0 until src.h) {
            System.arraycopy(src.data, y * src.w, out.data, (y + pad) * out.w + pad, src.w)
        }
        return out
    }

    /**
     * Binarise a single cell for the text engine.  Uses a local mean rather than
     * a global threshold so a shadow across the row does not erase a word.
     */
    fun binariseCell(src: Gray): Gray {
        // Preserve the mandatory page-level Gaussian threshold, especially
        // solid ink interiors that a second local threshold could erase.
        if (GaussianAdaptiveThreshold.isBinary(src)) return src
        val bg = CellPreparer.boxBlur(src, max(4, src.w / 8))
        val out = Gray.of(src.w, src.h)
        for (i in src.data.indices) {
            val v = src.data[i].toInt() and 0xFF
            val t = bg[i] - 12
            out.data[i] = (if (v < t) 0 else 255).toByte()
        }
        return out
    }

    // ---------------------------------------------------------- quad geometry
    //
    // Small primitives used by the document stage.  They live here rather than
    // in DocumentDetector because the grid detector needs the same measurements
    // on a *table* rather than a page, and because doing them twice is how two
    // stages end up disagreeing about where an edge is.

    /** Signed area of a 4-point polygon, doubled.  Sign says the winding. */
    fun quadArea2(x: FloatArray, y: FloatArray): Double {
        var a = 0.0
        for (i in 0 until 4) {
            val j = (i + 1) % 4
            a += x[i].toDouble() * y[j] - x[j].toDouble() * y[i]
        }
        return a
    }

    fun quadArea(x: FloatArray, y: FloatArray): Double = kotlin.math.abs(quadArea2(x, y)) / 2.0

    /**
     * Re-order four points into image-space TL, TR, BR, BL.
     *
     * Sorted by angle about the centroid, which stays correct when the quad is
     * rolled by more than a few degrees.  Comparing x+y and x-y instead looks
     * simpler and is wrong: past roughly 45 degrees two corners swap, and a
     * perspective warp driven by swapped corners folds the page through itself.
     */
    fun orderQuad(x: FloatArray, y: FloatArray): Pair<FloatArray, FloatArray> {
        var cx = 0.0; var cy = 0.0
        for (i in 0 until 4) { cx += x[i]; cy += y[i] }
        cx /= 4.0; cy /= 4.0
        val idx = (0 until 4).sortedBy {
            kotlin.math.atan2(y[it] - cy, x[it] - cx)
        }
        // atan2 starts near -pi (left of centre); roll so the most top-left
        // corner comes first, where "most top-left" means smallest x+y.
        var start = 0
        var best = Double.MAX_VALUE
        for (k in 0 until 4) {
            val i = idx[k]
            val s = x[i].toDouble() + y[i].toDouble()
            if (s < best) { best = s; start = k }
        }
        val ox = FloatArray(4) { x[idx[(start + it) % 4]] }
        val oy = FloatArray(4) { y[idx[(start + it) % 4]] }
        return ox to oy
    }

    /**
     * Is the quad in cyclic order, i.e. does it wind consistently?
     *
     * Cross products of consecutive edges must share one sign.  A bow-tie
     * satisfies "four distinct corners" and fails this, which is the check that
     * matters -- an ordered-by-angle quad always passes, so a failure here means
     * the points did not come from a real outline.
     */
    fun isConvexQuad(x: FloatArray, y: FloatArray, minEdge: Double = 8.0): Boolean {
        var sign = 0
        for (i in 0 until 4) {
            val j = (i + 1) % 4
            val k = (i + 2) % 4
            val cross = (x[j] - x[i]) * (y[k] - y[j]) - (y[j] - y[i]) * (x[k] - x[j])
            val s = when { cross > 1e-6 -> 1; cross < -1e-6 -> -1; else -> 0 }
            if (s != 0) {
                if (sign == 0) sign = s else if (s != sign) return false
            }
        }
        if (sign == 0) return false
        for (i in 0 until 4) {
            val j = (i + 1) % 4
            val d = kotlin.math.hypot((x[j] - x[i]).toDouble(), (y[j] - y[i]).toDouble())
            if (d < minEdge) return false
        }
        return true
    }

    /** Corner angles in degrees; a sheet has four near-right angles in a photo. */
    fun quadCornerAngles(x: FloatArray, y: FloatArray): DoubleArray = DoubleArray(4) { i ->
        val a = (i + 3) % 4
        val b = (i + 1) % 4
        val v1x = (x[a] - x[i]).toDouble(); val v1y = (y[a] - y[i]).toDouble()
        val v2x = (x[b] - x[i]).toDouble(); val v2y = (y[b] - y[i]).toDouble()
        val d1 = kotlin.math.hypot(v1x, v1y); val d2 = kotlin.math.hypot(v2x, v2y)
        if (d1 < 1e-6 || d2 < 1e-6) return@DoubleArray 0.0
        val c = ((v1x * v2x + v1y * v2y) / (d1 * d2)).coerceIn(-1.0, 1.0)
        Math.toDegrees(kotlin.math.acos(c))
    }

    /**
     * Fill every border-connected background pixel of [mask] with 0, leaving
     * only regions fully enclosed by foreground set.
     *
     * This is stage 2's version of "the sheet fills the frame".  Stage 1 looks
     * for a bright region against a darker background and correctly declines
     * when there is no background -- a gallery scan.  But a *camera* photo whose
     * page is cropped by the frame is exactly the same measurement: bright
     * region touching all four edges.  Distinguishing them is the whole point of
     * this pass -- after it, a page touching the border has no hole and yields
     * nothing, while a page with any margin left becomes a closed hole.  The
     * caller uses "did this change anything" as the signal for which case it is.
     */
    fun keepEnclosed(mask: Gray): Gray {
        val w = mask.w
        val h = mask.h
        // Work on a copy of the mask itself: 255 means foreground, and the pass
        // removes foreground that is reachable from the border.
        val out = Gray(w, h, mask.data.copyOf())
        val queue = IntArray(w * h)
        var head = 0
        var tail = 0
        fun push(i: Int) {
            if (out.data[i].toInt() != 0) {
                out.data[i] = 0
                queue[tail++] = i
            }
        }
        for (x in 0 until w) {
            push(x)
            push((h - 1) * w + x)
        }
        for (y in 0 until h) {
            push(y * w)
            push(y * w + w - 1)
        }
        while (head < tail) {
            val i = queue[head++]
            val x = i % w
            val y = i / w
            if (x > 0) push(i - 1)
            if (x < w - 1) push(i + 1)
            if (y > 0) push(i - w)
            if (y < h - 1) push(i + w)
        }
        return out
    }

    /**
     * Bounding box of the set pixels, as `{x0, y0, x1, y1}`, or null when empty.
     */
    fun inkBounds(bin: Gray): IntArray? {
        var x0 = bin.w; var y0 = bin.h; var x1 = -1; var y1 = -1
        for (y in 0 until bin.h) {
            val row = y * bin.w
            for (x in 0 until bin.w) {
                if (bin.data[row + x].toInt() != 0) {
                    if (x < x0) x0 = x
                    if (x > x1) x1 = x
                    if (y < y0) y0 = y
                    if (y > y1) y1 = y
                }
            }
        }
        if (x1 < 0) return null
        return intArrayOf(x0, y0, x1, y1)
    }
}
