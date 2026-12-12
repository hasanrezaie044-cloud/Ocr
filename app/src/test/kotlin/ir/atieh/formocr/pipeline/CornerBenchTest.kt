package ir.atieh.formocr.pipeline

import java.io.File
import java.io.InputStream
import kotlin.math.abs
import kotlin.math.hypot
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import ir.atieh.formocr.pipeline.training.Json

/**
 * Where the page locator actually lands, measured against a labelled paper.
 *
 * Until this class existed the repository had no corner-error number at all:
 * `LatticeBenchTest` asserts that a crop is *a* crop (20–70 % of the frame) and
 * `RealCaptureBenchmarkTest` asserts what the grid does with it, but nothing
 * answered "is the quad on the sheet, or on the printed table inside it?".  For
 * a form that fills its paper, both answers pass every previous test — which is
 * exactly the failure the user reported as «ستون‌ها جابه‌جا شده‌اند».
 *
 * The reference polygons come from `tools/bench/prepare_images.py`
 * (`bench/corners.json`): the paper's own corners, hand-labelled on the two real
 * captures and read back onto the photograph, and the frame itself for the four
 * scans, where the correct answer is *no crop*.  They are committed as numbers,
 * not re-derived here, so this test cannot agree with the code by construction.
 *
 * The numbers are written to `eval/corners.json` before any assertion, and CI
 * commits that file — the same mechanism `RealCaptureBenchmarkTest` uses, for
 * the same reason: a measurement that dies in a log nobody can read is not
 * evidence.
 */
class CornerBenchTest {

    // ---------------------------------------------------------------- inputs

    /** Minimal view of one fixture in `bench/corners.json`. */
    private class Fixture(
        val file: String,
        val w: Int,
        val h: Int,
        val expect: String,
        /** Paper polygon, TL,TR,BR,BL, in this fixture's pixels. */
        val paper: List<DoubleArray>,
        /** The printed table's polygon, for `expect: "table"` rows. */
        val table: List<DoubleArray>? = null
    )

    private fun labels(): List<Fixture>? {
        val stream = javaClass.getResourceAsStream("/bench/corners.json") ?: return null
        val text = stream.use { it.readBytes().toString(Charsets.UTF_8) }
        val root = Json.parseObjectOrEmpty(text)
        val list = root["fixtures"] as? List<*> ?: return null
        return list.mapNotNull { raw ->
            val f = raw as? Map<*, *> ?: return@mapNotNull null
            val pts = (f["paper"] as? List<*>)?.mapNotNull { p ->
                val pair = p as? List<*> ?: return@mapNotNull null
                doubleArrayOf(
                    (pair[0] as? Number)?.toDouble() ?: return@mapNotNull null,
                    (pair[1] as? Number)?.toDouble() ?: return@mapNotNull null
                )
            } ?: return@mapNotNull null
            if (pts.size != 4) return@mapNotNull null
            val tablePts = (f["table"] as? List<*>)?.mapNotNull { p ->
                val pair = p as? List<*> ?: return@mapNotNull null
                doubleArrayOf(
                    (pair[0] as? Number)?.toDouble() ?: return@mapNotNull null,
                    (pair[1] as? Number)?.toDouble() ?: return@mapNotNull null
                )
            }?.takeIf { it.size == 4 }
            Fixture(
                file = f["file"] as? String ?: return@mapNotNull null,
                w = (f["w"] as? Number)?.toInt() ?: 0,
                h = (f["h"] as? Number)?.toInt() ?: 0,
                expect = f["expect"] as? String ?: "crop",
                paper = pts,
                table = tablePts
            )
        }
    }

    private fun image(name: String): Gray? {
        val stream: InputStream = javaClass.getResourceAsStream("/bench/$name") ?: return null
        return stream.use { Pgm.read(it) }
    }

    // -------------------------------------------------------------- geometry

    private fun cross(ax: Double, ay: Double, bx: Double, by: Double) = ax * by - ay * bx

    private fun signedArea(p: List<DoubleArray>): Double {
        var s = 0.0
        for (i in p.indices) {
            val j = (i + 1) % p.size
            s += p[i][0] * p[j][1] - p[j][0] * p[i][1]
        }
        return s / 2.0
    }

    /** Sutherland–Hodgman: [subject] clipped by the convex [clip], both CCW-normalised. */
    private fun clip(subject: List<DoubleArray>, clip: List<DoubleArray>): List<DoubleArray> {
        val c = if (signedArea(clip) < 0) clip.reversed() else clip
        var out: List<DoubleArray> = if (signedArea(subject) < 0) subject.reversed() else subject
        for (i in c.indices) {
            if (out.isEmpty()) return out
            val a = c[i]
            val b = c[(i + 1) % c.size]
            val input = out
            val result = ArrayList<DoubleArray>(input.size + 2)
            for (j in input.indices) {
                val p = input[j]
                val q = input[(j + 1) % input.size]
                val dp = cross(b[0] - a[0], b[1] - a[1], p[0] - a[0], p[1] - a[1])
                val dq = cross(b[0] - a[0], b[1] - a[1], q[0] - a[0], q[1] - a[1])
                if (dp >= 0) result.add(p)
                if ((dp >= 0) != (dq >= 0)) {
                    val t = dp / (dp - dq)
                    result.add(doubleArrayOf(p[0] + (q[0] - p[0]) * t, p[1] + (q[1] - p[1]) * t))
                }
            }
            out = result
        }
        return out
    }

    private fun area(p: List<DoubleArray>): Double = if (p.size < 3) 0.0 else abs(signedArea(p))

    private fun quadOf(q: DocumentDetector.Quad): List<DoubleArray> =
        (0 until 4).map { doubleArrayOf(q.x[it].toDouble(), q.y[it].toDouble()) }

    /** Mean corner distance divided by the frame diagonal, in percent. */
    private fun cornerErrorPct(q: List<DoubleArray>, paper: List<DoubleArray>, w: Int, h: Int): Double {
        var sum = 0.0
        for (i in 0 until 4) sum += hypot(q[i][0] - paper[i][0], q[i][1] - paper[i][1])
        return 100.0 * (sum / 4.0) / hypot(w.toDouble(), h.toDouble())
    }

    // --------------------------------------------------------------- measure

    @Test
    fun `the page locator is measured against the labelled paper`() {
        val fixtures = labels()
        assumeTrue("bench/corners.json was not prepared", fixtures != null && fixtures.isNotEmpty())
        val measured = ArrayList<Map<String, Any?>>()
        val missing = ArrayList<String>()
        for (f in fixtures!!) {
            val gray = image(f.file)
            if (gray == null) {
                if (System.getenv("CI") != null) {
                    throw AssertionError("/bench/${f.file} is missing on CI")
                }
                continue
            }
            val started = System.currentTimeMillis()
            val page = PageLocator.locate(gray)
            val elapsed = System.currentTimeMillis() - started
            val q = page.quad
            val row = LinkedHashMap<String, Any?>()
            row["file"] = f.file
            row["w"] = gray.w
            row["h"] = gray.h
            row["expect"] = f.expect
            row["source"] = page.source.name
            // Degrees the frame had to be turned to find the page (0 when it
            // was found as given).  The quad below is in the frame as passed in.
            row["turn"] = page.turn
            row["reason"] = page.reason
            row["elapsedMs"] = elapsed
            val tableLabel = f.table
            if (q == null) {
                row["quad"] = null
                row["cornerErrorPct"] = null
                row["iou"] = null
                row["paperCoverage"] = null
                row["tableCoverage"] = null
                if (f.expect == "crop" || f.expect == "table") missing.add(f.file)
            } else {
                val quad = quadOf(q)
                val inter = area(clip(quad, f.paper))
                val aq = area(quad)
                val ap = area(f.paper)
                row["quad"] = quad.map { listOf(it[0], it[1]) }
                row["cornerErrorPct"] = round1(cornerErrorPct(quad, f.paper, gray.w, gray.h))
                row["iou"] = round3(if (aq + ap - inter <= 0.0) 0.0 else inter / (aq + ap - inter))
                row["paperCoverage"] = round3(if (ap <= 0.0) 0.0 else inter / ap)
                // For a "table" row the question is the opposite one: the crop may
                // stop at the printed frame, but it must contain all of it, and it
                // must not be the whole photograph wearing a crop's clothes.
                row["tableCoverage"] = if (tableLabel == null) null else
                    round3(area(clip(quad, tableLabel)) / area(tableLabel))
                row["cropOfTable"] = if (tableLabel == null) null else
                    round3(aq / area(tableLabel))
            }
            measured.add(row)
        }
        write("eval/corners.json", Json.write(LinkedHashMap<String, Any?>().apply {
            put("measured_by", "CornerBenchTest")
            put("note", "paper polygon per fixture from tools/bench/prepare_images.py; " +
                "cornerErrorPct is mean corner distance / frame diagonal; " +
                "paperCoverage below ~0.9 means the crop found the printed table, not the sheet")
            put("fixtures", measured)
        }) + "\n")

        assertTrue("no fixture could be measured", measured.isNotEmpty())
        assertTrue(
            "the sheet must be found on every capture that has one in the frame: $missing",
            missing.isEmpty()
        )
        // The crop is the form's printed table, and that is the right answer for
        // a form scanner - the sheet's margin carries nothing the grid reads.
        // What must hold is that the table is *inside* the crop with room to
        // spare: the density box is quantised to 16 px blocks, so before
        // LatticeLocator grew the crop by 1.5 % the boundary and the printed
        // border were the same line and two of the four sides cut it.  Measured
        // baseline (run 48771604967): 0.808 and 0.799; after the pad: 0.878 and
        // 0.885 on the two captures.
        // A capture whose paper edge is unusable but whose printed table is in
        // plain sight (the sheet on a patterned carpet, 2400x1800).  The sheet's
        // margin carries nothing the grid reads, so the crop is allowed to stop
        // at the table -- but it has to contain the table, and it has to be a
        // crop: the whole frame is 4.2x the table's area and would pass a
        // coverage test while having found nothing.
        for (row in measured) {
            if (row["expect"] != "table") continue
            val file = row["file"]
            val labelled = row["tableCoverage"] as? Double
            assertTrue("$file: a crop must be produced", labelled != null)
            val coverage = labelled ?: 0.0
            assertTrue(
                "$file: the crop covers only ${"%.3f".format(coverage)} of the printed " +
                    "table - part of the form is outside the crop",
                coverage >= 0.90
            )
            val ratio = row["cropOfTable"] as? Double ?: 0.0
            assertTrue(
                "$file: the crop is ${"%.2f".format(ratio)}x the table's area - that is a " +
                    "crop of the photograph, not of the form",
                ratio in 0.90..1.45
            )
        }
        for (row in measured) {
            if (row["expect"] != "crop") continue
            val coverage = row["paperCoverage"] as? Double ?: continue
            val file = row["file"]
            assertTrue(
                "$file: the crop covers only ${"%.3f".format(coverage)} of the sheet's " +
                    "area - the printed table is at or outside its own boundary",
                coverage >= 0.85
            )
        }
    }

    private fun round1(v: Double) = Math.round(v * 10.0) / 10.0
    private fun round3(v: Double) = Math.round(v * 1000.0) / 1000.0

    private fun write(path: String, body: String) {
        val root = sequenceOf("..", ".", "../..").map { File(it) }.firstOrNull {
            File(it, "eval").isDirectory
        } ?: return
        val file = File(root, path)
        file.parentFile?.mkdirs()
        file.writeText(body)
    }
}
