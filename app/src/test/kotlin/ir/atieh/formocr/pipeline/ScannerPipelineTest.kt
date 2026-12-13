package ir.atieh.formocr.pipeline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Scene builders shared by the scanner tests.
 *
 * Every test below runs on synthetic frames whose geometry is known exactly, so
 * a failure names a measurement rather than "it looked wrong".  The scenes are
 * the two that matter: a sheet on a desk (the camera case) and a scan that
 * already fills its frame (the gallery case).
 */
object ScannerScenes {

    /** Fill a polygon with [inside], everything else with [outside]. */
    fun scene(
        w: Int,
        h: Int,
        outside: Int,
        corners: List<Pair<Int, Int>>,
        inside: Int
    ): Gray {
        val g = Gray.of(w, h, outside)
        for (y in 0 until h) {
            val xs = ArrayList<Double>(4)
            for (i in corners.indices) {
                val a = corners[i]
                val b = corners[(i + 1) % corners.size]
                val ya = a.second.toDouble()
                val yb = b.second.toDouble()
                if (y + 0.5 < minOf(ya, yb) || y + 0.5 >= maxOf(ya, yb)) continue
                xs += a.first + (b.first - a.first) * ((y + 0.5 - ya) / (yb - ya))
            }
            xs.sort()
            var i = 0
            while (i + 1 < xs.size) {
                val x0 = xs[i].toInt().coerceIn(0, w - 1)
                val x1 = xs[i + 1].toInt().coerceIn(0, w - 1)
                for (x in x0..x1) g[x, y] = inside
                i += 2
            }
        }
        return g
    }

    /** A dark box drawn on [g] with the given thickness. */
    fun box(g: Gray, left: Int, top: Int, right: Int, bottom: Int, value: Int, thickness: Int) {
        for (y in top..bottom) {
            for (t in 0 until thickness) {
                if (y < g.h) {
                    val xl = (left + t).coerceIn(0, g.w - 1)
                    val xr = (right - t).coerceIn(0, g.w - 1)
                    g[xl, y] = value
                    g[xr, y] = value
                }
            }
        }
        for (x in left..right) {
            for (t in 0 until thickness) {
                if (x < g.w) {
                    val yt = (top + t).coerceIn(0, g.h - 1)
                    val yb = (bottom - t).coerceIn(0, g.h - 1)
                    g[x, yt] = value
                    g[x, yb] = value
                }
            }
        }
    }

    /** A page on a desk: bright sheet, dark surround, page inside the frame. */
    fun deskPhoto(): Gray {
        val g = scene(
            720, 960, 55,
            listOf(110 to 90, 610 to 120, 590 to 850, 90 to 820),
            232
        )
        // A few printed rules, so the frame has real structure to focus on.
        for (k in 1..8) {
            val y = 150 + k * 75
            for (x in 130 until 580) if (y < g.h) g[x, y] = 60
        }
        return g
    }

    /** The true corners of [deskPhoto]'s sheet, TL TR BR BL. */
    val deskPhotoCorners = DocumentDetector.Quad(
        floatArrayOf(110f, 610f, 590f, 90f),
        floatArrayOf(90f, 120f, 850f, 820f)
    )

    /**
     * A scan: paper all round, so there is no sheet edge to find.
     *
     * The printed frame is drawn at 200 against 245 paper and the rules at 150:
     * that is what a real scan of this form looks like (the reference scans
     * measure 0.01-0.12 of brightness step across their own frame).  A
     * near-black frame would be a photograph's signature, not a scan's, and
     * testing against one would prove nothing about gallery imports.
     */
    fun scanLike(): Gray {
        val g = Gray.of(700, 990, 245)
        // No enclosing frame: a real scan (measured: brightness step 0.01-0.12
        // across its own printed frame) has paper all round, which is precisely
        // why nothing may be cropped out of it.
        for (k in 1..13) {
            val y = 130 + k * 55
            if (y >= g.h) break
            for (x in 70 until 630) g[x, y] = 150
        }
        // A couple of vertical rules, so the page is not featureless.
        for (x in intArrayOf(140, 420)) {
            for (y in 180 until 860) g[x, y] = 150
        }
        return g
    }
}

class ScanQualityTest {

    @Test
    fun `a flat frame is blurry and a textured one is not`() {
        val flat = Gray.of(400, 500, 170)
        val flatQ = ScanQuality.analyze(flat)
        assertTrue("flat frame must be blurry, got ${flatQ.laplacianVariance}", flatQ.isBlurry)

        val textured = Gray.of(400, 500, 200)
        var seed = 1234567L
        for (i in textured.data.indices) {
            seed = seed * 6364136223846793005L + 1442695040888963407L
            textured.data[i] = (180 + ((seed shr 33) % 60)).toByte()
        }
        val texturedQ = ScanQuality.analyze(textured)
        assertFalse("noise must not be called blurry", texturedQ.isBlurry)
        assertTrue(texturedQ.laplacianVariance > ScanQuality.BLUR_VARIANCE)
    }

    @Test
    fun `a dark frame is reported dark and a bright one is not`() {
        val dark = ScanQuality.analyze(Gray.of(300, 400, 45))
        assertTrue(dark.isTooDark)
        // A dark, flat frame must not be called ready whatever else is true.
        assertTrue("readiness ${dark.readiness} should be low", dark.readiness < 0.5f)
        assertNotNull(dark.hintFa)

        val bright = ScanQuality.analyze(ScannerScenes.scanLike())
        assertFalse("a scan at 245 is not dark", bright.isTooDark)
    }

    @Test
    fun `glare is measured as clipped pixels`() {
        val glare = Gray.of(300, 400, 250)
        // A blown-out band across a third of the frame.
        for (y in 0 until 130) for (x in 0 until 300) glare[x, y] = 255
        val q = ScanQuality.analyze(glare)
        assertTrue("bright share ${q.brightFraction}", q.hasGlare)
    }

    @Test
    fun `motion is zero for identical frames and large for a pan`() {
        val a = ScannerScenes.deskPhoto()
        assertEquals(0.0, ScanQuality.motionScore(a, a), 1e-9)

        val b = Gray.of(a.w, a.h, 20)
        assertTrue(
            "a completely different frame must read as motion",
            ScanQuality.motionScore(a, b) > ScanQuality.MOTION_MEAN
        )
        // Different sizes must not be compared: zero, not a false alarm.
        assertEquals(0.0, ScanQuality.motionScore(a, Gray.of(10, 10, 0)), 1e-9)
    }

    @Test
    fun `paper share estimates how much of the frame the sheet fills`() {
        val half = Gray.of(200, 200, 30)
        for (y in 0 until 200) for (x in 0 until 100) half[x, y] = 240
        val q = ScanQuality.analyze(half)
        assertTrue("paper share ${q.paperShare} should be about half", q.paperShare in 0.35..0.65)
    }
}

class CornerRefinerTest {

    @Test
    fun `corners are pulled out to the measured paper edge`() {
        val photo = ScannerScenes.deskPhoto()
        val truth = ScannerScenes.deskPhotoCorners
        // Start from a quad that is six pixels inside the sheet on every edge:
        // exactly the bias a thresholded outline has.
        val inward = DocumentDetector.Quad(
            floatArrayOf(truth.x[0] + 7f, truth.x[1] - 7f, truth.x[2] - 7f, truth.x[3] + 7f),
            floatArrayOf(truth.y[0] + 7f, truth.y[1] + 7f, truth.y[2] - 7f, truth.y[3] - 7f)
        )
        val out = CornerRefiner.refine(photo, inward)
        val moved = CornerRefiner.maxDisplacement(inward, out)
        assertTrue("the refiner must move the corners, moved $moved", moved > 1.0)
        // And it must move them *towards* the real edge, not away from it.
        var errBefore = 0.0
        var errAfter = 0.0
        for (i in 0 until 4) {
            errBefore += kotlin.math.hypot(
                (inward.x[i] - truth.x[i]).toDouble(),
                (inward.y[i] - truth.y[i]).toDouble()
            )
            errAfter += kotlin.math.hypot(
                (out.x[i] - truth.x[i]).toDouble(),
                (out.y[i] - truth.y[i]).toDouble()
            )
        }
        assertTrue(
            "corner error must shrink: before=$errBefore after=$errAfter",
            errAfter < errBefore
        )
        assertTrue("corners must stay ordered", ImageOps.isConvexQuad(out.x, out.y))
    }

    @Test
    fun `a frame with no gradient keeps the quad it was given`() {
        val flat = Gray.of(500, 600, 180)
        val q = DocumentDetector.Quad(
            floatArrayOf(100f, 420f, 420f, 100f),
            floatArrayOf(120f, 120f, 500f, 500f)
        )
        val out = CornerRefiner.refine(flat, q)
        assertEquals(0.0, CornerRefiner.maxDisplacement(q, out), 1e-6)
    }

    @Test
    fun `a wild line fit cannot fold the quad`() {
        // Half paper, half noise: the gradient places a line wherever it likes.
        val g = ScannerScenes.deskPhoto()
        for (y in 0 until 40) for (x in 0 until g.w) g[x, y] = (x * 7 % 250)
        val q = ScannerScenes.deskPhotoCorners
        val out = CornerRefiner.refine(g, q)
        assertTrue("refined quad must stay convex", ImageOps.isConvexQuad(out.x, out.y))
        val a0 = ImageOps.quadArea(q.x, q.y)
        val a1 = ImageOps.quadArea(out.x, out.y)
        assertTrue("area must not collapse or explode: ${a1 / a0}", a1 / a0 in 0.70..1.30)
    }
}

class PageLocatorTest {

    @Test
    fun `a sheet on a desk is located`() {
        val photo = ScannerScenes.deskPhoto()
        val page = PageLocator.locate(photo)
        assertNotNull("the simulated photograph must yield a page: ${page.reason}", page.quad)
        assertTrue(
            "source was ${page.source}",
            page.source == PageLocator.Source.OUTLINE ||
                page.source == PageLocator.Source.EXTENT ||
                page.source == PageLocator.Source.HINT
        )
    }

    @Test
    fun `a good hint is used and reported as such`() {
        val photo = ScannerScenes.deskPhoto()
        val truth = ScannerScenes.deskPhotoCorners
        val page = PageLocator.locate(photo, hint = truth)
        assertEquals(PageLocator.Source.HINT, page.source)
        assertNotNull(page.quad)
    }

    @Test
    fun `a hint on the wrong thing is refused`() {
        val photo = ScannerScenes.deskPhoto()
        // A tiny quad in the desk corner: not the sheet, and the brightness
        // step across it is zero, so it must not be believed.
        val bogus = DocumentDetector.Quad(
            floatArrayOf(5f, 60f, 60f, 5f),
            floatArrayOf(5f, 5f, 60f, 60f)
        )
        val page = PageLocator.locate(photo, hint = bogus, allowExtent = false)
        assertTrue("bogus hint must not be used", page.source != PageLocator.Source.HINT)
    }

    @Test
    fun `a gallery scan yields no crop`() {
        val scan = ScannerScenes.scanLike()
        val page = PageLocator.locate(scan, allowExtent = false)
        assertNull("a scan has paper all round; nothing may be cropped: ${page.reason}", page.quad)
    }

    @Test
    fun `an all-bright frame is not cropped to itself`() {
        val white = Gray.of(600, 800, 250)
        val page = PageLocator.locate(white)
        assertNull("a frame that is entirely paper must not be 'found'", page.quad)
    }
}

class OcrPrepTest {

    @Test
    fun `the original is always a candidate and always safe`() {
        val page = ScannerScenes.scanLike()
        val choice = OcrPrep.choose(page)
        val original = choice.candidates.first()
        assertEquals("original", original.name)
        assertTrue("the untouched page must always be allowed", original.safe)
        assertEquals(1.0, original.strokeRatio, 1e-9)
        assertEquals(1.0, original.inkRatio, 1e-9)
        // Whatever is chosen, it must be one of the measured candidates and it
        // must be a safe one.
        assertTrue(choice.candidates.any { it.name == choice.name })
        val chosen = choice.candidates.first { it.name == choice.name }
        assertTrue("chosen candidate must be safe", chosen.safe)
        assertTrue("scores must be bounded: ${chosen.score}", chosen.score in 0.0..1.0)
    }

    @Test
    fun `unsafe candidates score zero and can never win`() {
        val page = ScannerScenes.scanLike()
        val choice = OcrPrep.choose(page)
        for (c in choice.candidates) {
            if (!c.safe) assertEquals("${c.name} must score 0", 0.0, c.score, 1e-9)
            assertTrue("stroke ratio must be finite", c.strokeRatio.isFinite())
            assertTrue("ink ratio must be finite", c.inkRatio.isFinite())
        }
        val safe = choice.candidates.filter { it.safe }
        val best = safe.maxByOrNull { it.score }
        assertEquals(best?.name, choice.name)
    }

    @Test
    fun `the described table names every candidate`() {
        val choice = OcrPrep.choose(ScannerScenes.deskPhoto())
        val text = choice.describe()
        assertTrue(text.contains("آماده‌سازی OCR"))
        assertTrue(text.contains("اصلی"))
        for (c in choice.candidates) {
            assertTrue("log must mention ${c.labelFa}", text.contains(c.labelFa))
        }
    }

    @Test
    fun `median3 removes isolated speckle and keeps a real stroke`() {
        val g = Gray.of(40, 40, 235)
        // Isolated speckle: the one thing this filter exists to remove.
        g[5, 5] = 20
        // A three-pixel-wide vertical stroke, i.e. a printed rule or a pen stem.
        for (y in 10 until 30) for (x in 20..22) g[x, y] = 35

        val out = ImageOps.median3(g)
        assertTrue("speckle must be gone, got ${out[5, 5]}", out[5, 5] > 200)
        assertTrue("stroke must survive, got ${out[21, 20]}", out[21, 20] < 60)
    }
}

class ScanPipelineTest {

    @Test
    fun `a desk photograph becomes an upright page`() {
        val photo = ScannerScenes.deskPhoto()
        val result = ScanPipeline.run(photo, allowExtent = true)
        assertNotNull("the page must be found", result.quad)
        assertTrue(
            "a portrait page must stay portrait: ${result.rectified.w}x${result.rectified.h}",
            result.rectified.h > result.rectified.w
        )
        val longEdge = maxOf(result.rectified.w, result.rectified.h)
        // The page is no longer shrunk to the gallery target: the 2026-12-13
        // report measured a 1950x2600 capture warped down to 1418x1759, i.e.
        // 45 px per printed row, and every cell reader failed on it.  The
        // contract is now "at least the working size, at most the warp cap", so
        // that 38 rows get ~66 px each.
        assertTrue(
            "the OCR page must be at least the working size: $longEdge",
            longEdge >= ScanPipeline.TARGET_LONG_EDGE
        )
        assertTrue(
            "the OCR page must not exceed the warp cap: $longEdge",
            longEdge <= ScanPipeline.MAX_WARP_LONG_EDGE
        )
        assertEquals(result.rectified.w, result.corrected.w)
        assertEquals(result.rectified.h, result.corrected.h)
        assertTrue("the chosen OCR input must be named", result.ocrLabel.isNotBlank())
        assertTrue(result.summary().contains("اسکن"))
        assertTrue("the source must be kept as evidence", result.source === photo)
    }

    @Test
    fun `a gallery scan is not cropped and keeps its size`() {
        val scan = ScannerScenes.scanLike()
        val result = ScanPipeline.run(scan, allowExtent = false)
        assertNull("nothing may be warped on a scan", result.quad)
        // A scan is never cropped.  It may be *enlarged* when it is smaller than
        // the working size the recognisers assume -- the 772x1081 gallery pick in
        // the 1.5.2 device report produced 79x25 px date cells, and every date in
        // it was lost.  The aspect ratio is what must be preserved exactly.
        if (maxOf(scan.w, scan.h) >= ScanPipeline.MIN_LONG_EDGE) {
            assertEquals(scan.w, result.rectified.w)
            assertEquals(scan.h, result.rectified.h)
        } else {
            val before = scan.w.toDouble() / scan.h
            val after = result.rectified.w.toDouble() / result.rectified.h
            assertTrue("a small page must be enlarged, not kept: ${result.rectified.w}x${result.rectified.h}",
                maxOf(result.rectified.w, result.rectified.h) > maxOf(scan.w, scan.h))
            assertTrue("the enlargement must preserve the aspect ratio ($before vs $after)",
                kotlin.math.abs(before - after) < 0.02)
            assertTrue("the enlargement must stay inside the working size",
                maxOf(result.rectified.w, result.rectified.h) <= ScanPipeline.TARGET_LONG_EDGE + 8)
        }
    }

    @Test
    fun `a small page with no detected quad is enlarged to a readable size`() {
        // 400x560 is a thumbnail; the reader's thresholds are in pixels, so the
        // pipeline has to bring it up rather than hand a 400 px page to a
        // recogniser that expects 2400.
        val small = Gray.of(400, 560, 210)
        val result = ScanPipeline.run(small, allowExtent = false)
        assertTrue(
            "a 400 px page must be enlarged before OCR, got ${result.rectified.w}x${result.rectified.h}",
            maxOf(result.rectified.w, result.rectified.h) >= ScanPipeline.MIN_LONG_EDGE
        )
        assertTrue(
            "and never beyond the working size, got ${maxOf(result.rectified.w, result.rectified.h)}",
            maxOf(result.rectified.w, result.rectified.h) <= ScanPipeline.TARGET_LONG_EDGE + 8
        )
    }

    @Test
    fun `downscaleTo never enlarges`() {
        val small = Gray.of(300, 400, 200)
        assertTrue(ScanPipeline.downscaleTo(small, 2400) === small)
        val big = Gray.of(1200, 1600, 200)
        val shrunk = ScanPipeline.downscaleTo(big, 800)
        assertEquals(800, maxOf(shrunk.w, shrunk.h))
    }

    @Test
    fun `a quad hint drives the warp`() {
        val photo = ScannerScenes.deskPhoto()
        val truth = ScannerScenes.deskPhotoCorners
        val result = ScanPipeline.run(photo, hint = truth, allowExtent = true)
        assertEquals(PageLocator.Source.HINT, result.quadSource)
        assertNotNull(result.quad)
    }
}

class PerspectiveTargetTest {

    @Test
    fun `an explicit long edge is honoured`() {
        val photo = ScannerScenes.deskPhoto()
        val quad = ScannerScenes.deskPhotoCorners
        val page = Perspective.rectify(photo, quad, 2400)
        assertNotNull(page)
        page!!
        val longEdge = maxOf(page.w, page.h)
        // 2400 for the page plus the 1 % white margin on each side.
        assertTrue("unexpected long edge $longEdge", longEdge in 2380..2500)
    }

    @Test
    fun `the default long edge is unchanged for the existing pipeline`() {
        val photo = ScannerScenes.deskPhoto()
        val page = Perspective.rectify(photo, ScannerScenes.deskPhotoCorners)
        assertNotNull(page)
        val longEdge = maxOf(page!!.w, page.h)
        assertTrue("unexpected long edge $longEdge", longEdge in 1680..1760)
    }
}
