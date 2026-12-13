package ir.atieh.formocr.pipeline

/**
 * "Where the paper could be", from colour rather than brightness alone.
 *
 * The grey cascade in [DocumentDetector] looks at luma.  A white sheet on a
 * *patterned* background — a carpet, a wooden desk, a printed tablecloth — has
 * luma that overlaps the background's, and the outline is lost.  Colour
 * separates them: paper is bright **and unsaturated**, a carpet is saturated.
 *
 * This is deliberately a *mask*, not a detector.  The output is a normal [Gray]
 * (paper 255, everything else 0) which is fed to the same [DocumentDetector]
 * cascade, so the geometry code, its thresholds and its corner refinement are
 * unchanged and there is no second detector to keep in step.
 *
 * What it cannot do, measured on the real frames in `samples/live-scene-*.jpg`:
 * a white sheet on a **white floor** is bright and unsaturated too, so the mask
 * joins them.  It removes the carpet, it does not separate paper from white
 * tiles.  That is why it is an *extra attempt* after the grey path fails, never
 * a replacement, and why its result is only accepted when the detector's own
 * checks pass.
 */
object PageColorMask {

    /** Chroma above this is background: a printed carpet is 60-200, paper is < 20. */
    const val MAX_SATURATION: Int = 45

    /** Below this luma nothing is paper, whatever its colour. */
    const val MIN_LUMA: Int = 150

    /** Local luma variance above this is texture, not a sheet. */
    const val MAX_LOCAL_VARIANCE: Double = 90.0

    /**
     * @param luma        the frame, as the analyser already has it
     * @param saturation  per-pixel `max(R,G,B) - min(R,G,B)` (or the equivalent
     *                    `max(|U-128|, |V-128|) * 2` from a YUV frame), same size
     * @return a mask of the same size; 255 where the pixel can be paper
     */
    fun mask(luma: Gray, saturation: ByteArray): Gray {
        require(saturation.size == luma.w * luma.h) {
            "saturation ${saturation.size} does not match ${luma.w}x${luma.h}"
        }
        val w = luma.w
        val h = luma.h
        val out = Gray.of(w, h, 0)
        if (w < 3 || h < 3) return out
        // The bright level of *this* frame: the 60th percentile of luma.  A
        // fixed number fails on a dim capture (nothing is paper) and on a
        // blown-out one (everything is).
        val hist = IntArray(256)
        for (i in 0 until w * h) hist[luma.data[i].toInt() and 0xFF]++
        var seen = 0
        var bright = MIN_LUMA
        val target = (w * h) * 6 / 10
        for (v in 255 downTo 0) {
            seen += hist[v]
            if (seen >= target) {
                bright = maxOf(MIN_LUMA, v)
                break
            }
        }
        val lumaRow = IntArray(w)
        for (y in 1 until h - 1) {
            for (x in 0 until w) lumaRow[x] = luma.data[y * w + x].toInt() and 0xFF
            for (x in 1 until w - 1) {
                if (lumaRow[x] < bright) continue
                if ((saturation[y * w + x].toInt() and 0xFF) > MAX_SATURATION) continue
                var sum = 0.0
                var sum2 = 0.0
                for (dy in -1..1) {
                    val base = (y + dy) * w
                    for (dx in -1..1) {
                        val v = luma.data[base + x + dx].toInt() and 0xFF
                        sum += v
                        sum2 += v.toDouble() * v
                    }
                }
                val mean = sum / 9.0
                val variance = sum2 / 9.0 - mean * mean
                if (variance <= MAX_LOCAL_VARIANCE) out.data[y * w + x] = 255.toByte()
            }
        }
        return out
    }

    /**
     * Saturation for a YUV_420_888 frame, sampled at full size.
     *
     * Android delivers chroma at half resolution, so one chroma sample covers a
     * 2x2 block of luma.  `abs(U-128)+abs(V-128)` is the cheap saturation proxy;
     * it is scaled by two so it lands in the same 0..255 range as the RGB
     * difference [mask] is documented against.
     */
    fun saturationFromYuv(
        w: Int,
        h: Int,
        u: ByteArray,
        uRowStride: Int,
        uPixelStride: Int,
        v: ByteArray,
        vRowStride: Int,
        vPixelStride: Int
    ): ByteArray {
        val out = ByteArray(w * h)
        for (y in 0 until h) {
            val cy = y / 2
            for (x in 0 until w) {
                val cx = x / 2
                val ui = cy * uRowStride + cx * uPixelStride
                val vi = cy * vRowStride + cx * vPixelStride
                if (ui < 0 || ui >= u.size || vi < 0 || vi >= v.size) continue
                val du = (u[ui].toInt() and 0xFF) - 128
                val dv = (v[vi].toInt() and 0xFF) - 128
                val sat = (kotlin.math.abs(du) + kotlin.math.abs(dv)) * 2
                out[y * w + x] = sat.coerceIn(0, 255).toByte()
            }
        }
        return out
    }
}
