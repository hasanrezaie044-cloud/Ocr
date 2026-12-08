package ir.atieh.formocr.pipeline

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Flattens a photographed sheet into an upright rectangle.
 *
 * This stage did not exist, and its absence is why a camera photo and a gallery
 * scan behaved completely differently.  [FormGridDetector] fits a template whose
 * pitch and column widths are fixed *in pixels of the reference scan*.  A photo
 * taken from 40 cm at an angle has the page at 60 % of the frame, keystoned, and
 * rotated a couple of degrees; the table is then neither at the expected scale
 * nor square to the sensor, and every downstream profile is smeared.
 *
 * Correcting the perspective restores the two properties the detector assumes:
 * the paper is axis-aligned, and its size is known, so `scale` and `pitch` mean
 * something again.
 *
 * What this deliberately does *not* do is binarise, sharpen, denoise or
 * threshold.  The digit network was trained on natural greyscale crops with soft
 * lighting; aggressive "cleaning" is exactly the kind of preprocessing that
 * destroys thin handwriting, and it would silently invalidate the measured
 * accuracy figures because those were computed on untouched crops.
 */
object Perspective {

    /**
     * Long edge of the rectified page, in pixels.
     *
     * 1700 rather than the page's native 2556: it is the width the reference
     * scans were validated at, it keeps the working set inside a phone's memory
     * budget, and every threshold downstream (rule length, inset, pitch
     * tolerance) was tuned at this scale.
     */
    const val TARGET_LONG_EDGE = 1700

    /**
     * Rectify [src] so the region inside [quad] becomes an upright rectangle.
     *
     * @param quad four corners in TL, TR, BR, BL order, in [src] coordinates
     * @return the rectified page, or null when the quad is degenerate or the
     *   resulting page would be implausibly small
     */
    fun rectify(src: Gray, quad: DocumentDetector.Quad): Gray? {
        val wTop = hypot(quad.x[1] - quad.x[0], quad.y[1] - quad.y[0])
        val wBot = hypot(quad.x[2] - quad.x[3], quad.y[2] - quad.y[3])
        val hLeft = hypot(quad.x[3] - quad.x[0], quad.y[3] - quad.y[0])
        val hRight = hypot(quad.x[2] - quad.x[1], quad.y[2] - quad.y[1])
        val srcW = (wTop + wBot) / 2f
        val srcH = (hLeft + hRight) / 2f
        if (srcW < 60f || srcH < 60f) return null

        // Keep the measured aspect ratio: the form is 1:1.414 and a warp that
        // flattens it to a square would squash every digit vertically.
        val longEdge = max(srcW, srcH)
        val k = TARGET_LONG_EDGE / longEdge
        var outW = (srcW * k).roundToInt()
        var outH = (srcH * k).roundToInt()
        if (outW < 120) outW = 120
        if (outH < 120) outH = 120

        // If the capture came in landscape, present it upright.  The detector
        // reads rows as horizontal rules; a sideways page has its rules running
        // vertically and every profile is meaningless.
        val landscape = outW > outH
        if (landscape) {
            val t = outW; outW = outH; outH = t
        }

        // Destination corners in the rectified frame, TL TR BR BL.  When the
        // page was landscape in the photo it must be rotated a quarter turn on
        // the way out, which is expressed here by permuting the source
        // correspondence rather than rotating afterwards -- one resample instead
        // of two.
        val dst = doubleArrayOf(
            0.0, 0.0,
            outW.toDouble(), 0.0,
            outW.toDouble(), outH.toDouble(),
            0.0, outH.toDouble()
        )
        val srcPts = if (!landscape) {
            doubleArrayOf(
                quad.x[0].toDouble(), quad.y[0].toDouble(),
                quad.x[1].toDouble(), quad.y[1].toDouble(),
                quad.x[2].toDouble(), quad.y[2].toDouble(),
                quad.x[3].toDouble(), quad.y[3].toDouble()
            )
        } else {
            // TL<-TR, TR<-BR, BR<-BL, BL<-TL: a clockwise quarter turn.
            doubleArrayOf(
                quad.x[1].toDouble(), quad.y[1].toDouble(),
                quad.x[2].toDouble(), quad.y[2].toDouble(),
                quad.x[3].toDouble(), quad.y[3].toDouble(),
                quad.x[0].toDouble(), quad.y[0].toDouble()
            )
        }

        // solveHomography maps dst -> src, which is the direction a backward
        // warp needs: iterate over output pixels and sample the source.
        val h = try {
            ImageOps.solveHomography(dst, srcPts)
        } catch (t: Throwable) {
            return null
        }
        if (h.none { it.isFinite() }) return null
        if (abs(h[8]) < 1e-12) return null

        val out = Gray.of(outW, outH, 255)
        for (y in 0 until outH) {
            for (x in 0 until outW) {
                val denom = h[6] * x + h[7] * y + h[8]
                if (abs(denom) < 1e-9) continue
                val sx = (h[0] * x + h[1] * y + h[2]) / denom
                val sy = (h[3] * x + h[4] * y + h[5]) / denom
                out[x, y] = ImageOps.bilinear(src, sx, sy)
            }
        }
        return out
    }

    /**
     * Even out the lighting across a rectified page.
     *
     * A phone flash or a desk lamp leaves one side of the paper markedly
     * brighter, and an adaptive threshold applied to that gradient can classify
     * a whole column as ink or as paper.  Dividing by a heavily blurred copy is
     * the standard correction and it is *mild* on purpose: it cannot invent
     * contrast where there is none, and unlike histogram equalisation it
     * preserves the relative darkness of a pencil stroke.
     *
     * Applied only after rectification, because before it the "background"
     * estimate includes the desk and the correction would darken the desk and
     * brighten the paper into a single flat field -- removing the very contrast
     * that [DocumentDetector] needs.
     */
    fun flattenLighting(page: Gray): Gray {
        val radius = max(12, min(page.w, page.h) / 24)
        val bg = ImageOps.boxBlur(page, radius)
        val out = Gray.of(page.w, page.h, 255)
        for (i in 0 until page.w * page.h) {
            val v = page.data[i].toInt() and 0xFF
            val b = bg.data[i].toInt() and 0xFF
            // Divide by the local background, but never brighten more than 1.4x:
            // in a genuinely dark corner that amplification turns sensor noise
            // into fake ink.
            out.data[i] = if (b < 20) v.toByte() else min(255, (v * 255 / b).coerceAtMost(360)).toByte()
        }
        return out
    }

    /** Aspect-ratio sanity for a page that is supposed to be A4-ish. */
    fun looksLikePage(g: Gray): Boolean {
        val longE = max(g.w, g.h).toFloat()
        val shortE = min(g.w, g.h).toFloat()
        val ar = longE / max(1f, shortE)
        return ar in 1.15f..1.9f
    }

    /** Unused placeholder kept out of the public surface. */
    private fun area(quad: DocumentDetector.Quad): Double {
        var a = 0.0
        for (i in 0 until 4) {
            val j = (i + 1) % 4
            a += quad.x[i].toDouble() * quad.y[j] - quad.x[j].toDouble() * quad.y[i]
        }
        return abs(a) / 2.0
    }

    @Suppress("unused")
    private fun diagonal(q: DocumentDetector.Quad): Double =
        sqrt(
            (q.x[2] - q.x[0]).toDouble() * (q.x[2] - q.x[0]) +
                (q.y[2] - q.y[0]).toDouble() * (q.y[2] - q.y[0])
        )
}
