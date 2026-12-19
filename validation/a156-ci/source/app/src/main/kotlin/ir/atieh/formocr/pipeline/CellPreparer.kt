package ir.atieh.formocr.pipeline

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Turns a raw cell crop into the exact tensor the digit network was trained on.
 *
 * This must stay byte-for-byte compatible with `fit_to_canvas` in
 * `tools/training/train_final.py`; if the two drift apart the model degrades
 * silently, which is the most dangerous kind of bug in an OCR pipeline.  The
 * unit tests pin the invariants.
 */
object CellPreparer {

    const val OUT_H = DigitRecognizer.INPUT_H      // 32
    const val OUT_W = DigitRecognizer.INPUT_W      // 128

    /** Side margin kept free of ink, in output pixels (mirrors training). */
    private const val MARGIN_X = 14

    /**
     * @return 32*128 floats, ink-positive and normalised to [0,1], or null when
     *         the cell holds no usable ink.
     */
    fun toModelInput(cell: Gray): FloatArray? {
        val d0 = inkMap(cell)
        var dMax = 0f
        for (v in d0) if (v > dMax) dMax = v
        if (dMax <= 1f) return null
        // Zero *rulings* before the bounding box, mirroring
        // tools/training/evaluate.py (_strip_border_rules): horizontal runs
        // only in the outer 16 % of the cell, vertical runs only in the outer
        // 8 %.  Measured: serial 71.8 % -> 77.5 %, overall 77.4 % -> 78.5 %.
        // Interior ink — including strokes that touch a ruling — is untouched.
        val d = stripBorderRules(d0, cell.w, cell.h)
        var maxV = 0f
        for (v in d) if (v > maxV) maxV = v
        if (maxV <= 1f) return null

        // ink bounding box
        val thr = max(8.0f, 0.28f * maxV)
        var x0 = Int.MAX_VALUE; var x1 = -1; var y0 = Int.MAX_VALUE; var y1 = -1
        for (y in 0 until cell.h) {
            val row = y * cell.w
            for (x in 0 until cell.w) {
                if (d[row + x] >= thr) {
                    if (x < x0) x0 = x
                    if (x > x1) x1 = x
                    if (y < y0) y0 = y
                    if (y > y1) y1 = y
                }
            }
        }
        if (x1 < 0) return null
        val bw = x1 - x0 + 1
        val bh = y1 - y0 + 1
        if (bw < 2 && bh < 2) return null

        // Vertical headroom must match training and evaluation exactly.  The
        // network learned the digit height relative to the canvas from images
        // prepared with a 2 px top/bottom margin; preparing inference images
        // with 6 px shifts the apparent stroke weight and costs ~10 points of
        // exact match (measured: 76.8 % with 2 px, 67.2 % with 6 px).
        val sc = min((OUT_W - 2 * MARGIN_X).toFloat() / bw, (OUT_H - 2).toFloat() / bh)
        val nw = max(1, (bw * sc).roundToInt())
        val nh = max(1, (bh * sc).roundToInt())

        // area-average resize of the ink boxes into an OUT_H x OUT_W canvas
        val out = FloatArray(OUT_H * OUT_W)
        val ox = (OUT_W - nw) / 2
        val oy = (OUT_H - nh) / 2
        for (ty in 0 until nh) {
            val sy0 = y0 + (ty * bh / nh)
            val sy1 = y0 + max(sy0 - y0 + 1, ((ty + 1) * bh / nh)).coerceAtMost(y1 + 1)
            for (tx in 0 until nw) {
                val sx0 = x0 + (tx * bw / nw)
                val sx1 = x0 + max(sx0 - x0 + 1, ((tx + 1) * bw / nw)).coerceAtMost(x1 + 1)
                var sum = 0f
                var n = 0
                for (yy in sy0 until sy1) {
                    val row = yy * cell.w
                    for (xx in sx0 until sx1) {
                        sum += d[row + xx]
                        n++
                    }
                }
                val px = ox + tx
                val py = oy + ty
                if (px in 0 until OUT_W && py in 0 until OUT_H) {
                    out[py * OUT_W + px] = sum / max(1, n)
                }
            }
        }
        // normalise
        var m = 0f
        for (v in out) if (v > m) m = v
        if (m <= 0f) return null
        for (i in out.indices) out[i] /= m
        return out
    }

    /**
     * Flattened illumination and ink extraction: divides out the paper shading
     * with a large blur, then measures how much darker each pixel is than its
     * neighbourhood.  This is what makes the same model work on a phone photo
     * with a hand-shadow as on a flatbed scan.
     */
    fun inkMap(cell: Gray): FloatArray {
        val w = cell.w
        val h = cell.h
        val sigma = max(3.0, w / 14.0)
        val bg = boxBlur(cell, (sigma * 2).roundToInt().coerceAtLeast(3))
        val out = FloatArray(w * h)
        for (i in out.indices) {
            val ink = (bg[i] - (cell.data[i].toInt() and 0xFF))
            out[i] = if (ink > 0) ink.toFloat() else 0f
        }
        return out
    }

    /** Separable box blur, O(1) per pixel via prefix sums. */
    fun boxBlur(src: Gray, radius: Int): IntArray {
        val w = src.w; val h = src.h
        val r = max(1, radius)
        val tmp = IntArray(w * h)
        val rowSum = LongArray(w + 1)
        for (y in 0 until h) {
            var s = 0L
            for (x in 0 until w) {
                s += src.data[y * w + x].toInt() and 0xFF
                rowSum[x + 1] = s
            }
            for (x in 0 until w) {
                val x0 = max(0, x - r)
                val x1 = min(w - 1, x + r)
                tmp[y * w + x] = ((rowSum[x1 + 1] - rowSum[x0]) / (x1 - x0 + 1)).toInt()
            }
        }
        val colSum = LongArray(h + 1)
        val out = IntArray(w * h)
        for (x in 0 until w) {
            var s = 0L
            for (y in 0 until h) {
                s += tmp[y * w + x]
                colSum[y + 1] = s
            }
            for (y in 0 until h) {
                val y0 = max(0, y - r)
                val y1 = min(h - 1, y + r)
                out[y * w + x] = ((colSum[y1 + 1] - colSum[y0]) / (y1 - y0 + 1)).toInt()
            }
        }
        return out
    }

    /**
     * Zero *rulings* in the ink map, keeping handwritten ink intact.
     *
     * Two narrow bands are considered rulings:
     *  * horizontal runs >= 45 % of the width, only within the outer 16 % of
     *    the cell height (the printed top/bottom rules);
     *  * vertical runs >= 72 % of the cell height, only within the outer 8 %
     *    of the width (the printed side rules).
     * Anything in the interior is handwriting and never counts as a ruling.
     */
    fun stripBorderRules(d: FloatArray, w: Int, h: Int): FloatArray {
        val out = d.copyOf()
        var maxV = 0f
        for (v in d) if (v > maxV) maxV = v
        if (maxV <= 1f) return out
        val thr = max(14f, 0.28f * maxV)
        for (y in 0 until h) {
            if (y < 0.16f * h || y > 0.84f * h) {
                val minRun = (0.45f * w).toInt()
                var x = 0
                while (x < w) {
                    if (d[y * w + x] >= thr) {
                        var j = x
                        while (j < w && d[y * w + j] >= thr) j++
                        if (j - x >= minRun) {
                            for (k in x until j) out[y * w + k] = 0f
                        }
                        x = j
                    } else x++
                }
            }
        }
        for (x in 0 until w) {
            if (x < 0.08f * w || x > 0.92f * w) {
                val minRun = (0.72f * h).toInt()
                var y = 0
                while (y < h) {
                    if (d[y * w + x] >= thr) {
                        var j = y
                        while (j < h && d[j * w + x] >= thr) j++
                        if (j - y >= minRun) {
                            for (k in y until j) out[k * w + x] = 0f
                        }
                        y = j
                    } else y++
                }
            }
        }
        return out
    }

    /**
     * Rule stripper for the blank-cell verdict.
     *
     * Different constants from [stripBorderRules] on purpose: the verdict has
     * to ignore a ruler that crosses the cell, so it also drops mid-cell
     * horizontal runs of >= 55 % width, and vertical runs of >= 50 % height
     * near the sides.
     */
    private fun stripForVerdict(d: FloatArray, w: Int, h: Int): FloatArray {
        val out = d.copyOf()
        var maxV = 0f
        for (v in d) if (v > maxV) maxV = v
        if (maxV <= 1f) return out
        val thr = max(14f, 0.28f * maxV)
        for (y in 0 until h) {
            val nearEdge = y < 0.24f * h || y > 0.76f * h
            val minRun = ((if (nearEdge) 0.28f else 0.55f) * w).toInt()
            var x = 0
            while (x < w) {
                if (d[y * w + x] >= thr) {
                    var j = x
                    while (j < w && d[y * w + j] >= thr) j++
                    if (j - x >= minRun) for (k in x until j) out[y * w + k] = 0f
                    x = j
                } else x++
            }
        }
        for (x in 0 until w) {
            if (x < 0.20f * w || x > 0.80f * w) {
                val minRun = (0.50f * h).toInt()
                var y = 0
                while (y < h) {
                    if (d[y * w + x] >= thr) {
                        var j = y
                        while (j < h && d[j * w + x] >= thr) j++
                        if (j - y >= minRun) for (k in y until j) out[k * w + x] = 0f
                        y = j
                    } else y++
                }
            }
        }
        return out
    }

    /**
     * True when the cell holds meaningful handwritten ink.
     *
     * The form prints a right-aligned placeholder *dot* in every numeric cell.
     * A clerk leaves a blank cell untouched (dot only) and writes to the left
     * of it; feeding the dot to the digit network makes it emit "۰", which is
     * how blank cells were being read as zero.  This verdict is deliberately
     * computed independently of [toModelInput]: cleaning pixels for the network
     * and deciding whether there is anything to recognise are different jobs.
     *
     * Components that are obviously rule residue (<= 11 % of cell height and at
     * least twice as wide as tall) or the placeholder dot itself (small,
     * squarish, <= 1.2 % of cell area) are ignored; anything else is
     * meaningful.  Validated on the reference scans: 351/369 blank cells
     * rejected, 322/331 filled cells retained (see docs/EVALUATION.md).
     */
    fun hasMeaningfulInk(cell: Gray, allowNumericZeroMarks: Boolean = false): Boolean {
        val w = cell.w
        val h = cell.h
        val d = inkMap(cell)
        var maxV = 0f
        for (v in d) if (v > maxV) maxV = v
        if (maxV <= 1f) return false
        val stripped = stripForVerdict(d, w, h)
        var sMax = 0f
        for (v in stripped) if (v > sMax) sMax = v
        if (sMax <= 1f) return false
        val thr = max(10f, 0.28f * sMax)
        val mask = Gray.of(w, h, 0)
        val trimY = (0.06f * h).toInt()
        val trimX = (0.04f * w).toInt()
        for (y in trimY until h - trimY) {
            for (x in trimX until w - trimX) {
                if (stripped[y * w + x] >= thr) mask[x, y] = 255
            }
        }
        if (ImageOps.inkBounds(mask) == null) return false
        val regions = Components.labelled(mask, minArea = 3)
        for (r in regions) {
            val rw = (r.maxX - r.minX + 1).toFloat()
            val rh = (r.maxY - r.minY + 1).toFloat()
            val chf = rh / h
            val cwf = rw / w
            val af = r.area.toFloat() / (w * h)
            if (chf <= 0.11f && rw >= 2.0f * rh) continue      // rule residue
            if (!allowNumericZeroMarks && chf <= 0.30f && cwf <= 0.13f && af <= 0.012f) continue // text placeholder dot; valid numeric zero
            return true
        }
        return false
    }

    /** Conservative dot-zero evidence. Blank/rules, multiple marks and tall digits fail.
     * This is evidence for a REVIEWED zero, never an increase in OCR confidence.
     */
    fun isolatedNumericZero(cell: Gray): Boolean {
        if (cell.w < 20 || cell.h < 16) return false
        val d = stripForVerdict(inkMap(cell), cell.w, cell.h)
        val peak = d.maxOrNull() ?: return false
        if (peak <= 1f) return false
        val mask = Gray.of(cell.w, cell.h, 0)
        val tx = (0.04f * cell.w).toInt()
        val ty = (0.06f * cell.h).toInt()
        for (y in ty until cell.h - ty) for (x in tx until cell.w - tx) {
            if (d[y * cell.w + x] >= max(10f, 0.28f * peak)) mask[x, y] = 255
        }
        val regions = Components.labelled(mask, minArea = 3)
        if (regions.size != 1) return false
        val r = regions.single()
        val w = r.maxX - r.minX + 1
        val h = r.maxY - r.minY + 1
        val aspect = w.toFloat() / h
        return w <= minOf(12f, cell.w * 0.10f) && h <= minOf(12f, cell.h * 0.22f) &&
            aspect in 0.5f..2f && r.area.toFloat() / (w * h) >= 0.45f &&
            r.area.toFloat() / (cell.w * cell.h) <= 0.012f
    }

    /**
     * Ink mass sitting on the left and right crop edges, as fractions of the
     * cell's total stripped ink.  [Pair.first] is the left edge, [Pair.second]
     * the right.
     *
     * A handwritten digit that runs past the printed cell boundary is cut in
     * half by the crop rectangle, and the digit network then reads the
     * surviving fragments; measured on the reference pages, re-warping a cell
     * whose edge ink mass exceeds [EDGE_INK_MASS_MIN] with the clipped side
     * widened by [EDGE_PAD_PX] recovers the cut glyphs without admitting
     * neighbour-cell ink into cells that were already read correctly.  A mass
     * of zero means the crop edge is clean paper (or rule residue), and
     * widening would only import the neighbour's rulings.
     *
     * Mirrored by `_edge_ink_mass` in tools/training/evaluate.py, which is what
     * the published accuracy figures are measured with.
     */
    fun edgeInkMass(cell: Gray): Pair<Float, Float> {
        val w = cell.w
        val h = cell.h
        val d = inkMap(cell)
        var maxV = 0f
        for (v in d) if (v > maxV) maxV = v
        if (maxV <= 1f) return 0f to 0f
        val stripped = stripBorderRules(d, w, h)
        var sMax = 0f
        for (v in stripped) if (v > sMax) sMax = v
        if (sMax <= 1f) return 0f to 0f
        val thr = max(10f, 0.28f * sMax)
        var total = 0
        var left = 0
        var right = 0
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                if (stripped[row + x] >= thr) {
                    total++
                    if (x < EDGE_INK_COLUMNS) left++
                    if (x >= w - EDGE_INK_COLUMNS) right++
                }
            }
        }
        if (total < 20) return 0f to 0f
        return left.toFloat() / total to right.toFloat() / total
    }

    /** Minimum ink mass in the outer [EDGE_INK_COLUMNS] columns that marks a
     *  genuinely clipped glyph (vs rule residue kissing the crop edge). */
    const val EDGE_INK_MASS_MIN = 0.02f

    /** How far (in page pixels) a clipped side is widened on the re-warp. */
    const val EDGE_PAD_PX = 8f

    /** Width of the edge bands inspected for clipped glyphs. */
    const val EDGE_INK_COLUMNS = 2

    /**
     * How much ink the cell contains, as a fraction of its area.  Used to tell
     * an intentionally blank cell from one that is merely faint, so that blanks
     * are recorded as blank and faint marks are flagged for review instead of
     * being silently dropped.
     */
    fun inkFraction(cell: Gray): Double {
        val d = inkMap(cell)
        var m = 0f
        for (v in d) if (v > m) m = v
        if (m <= 1f) return 0.0
        val thr = max(8f, 0.30f * m)
        var n = 0
        for (v in d) if (v >= thr) n++
        return n.toDouble() / d.size
    }
}
