package ir.atieh.formocr.pipeline

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Connected-component labelling over a binary [Gray] mask.
 *
 * Two-pass union-find, iterative throughout.  There is no recursion here on
 * purpose: a large blank sheet is one component of hundreds of thousands of
 * pixels and a recursive fill would overflow the stack on a phone.
 */
object Components {

    class Region(
        val area: Int,
        val minX: Int,
        val minY: Int,
        val maxX: Int,
        val maxY: Int,
        /** Boundary points in order along the perimeter, in image coordinates. */
        val outline: List<FloatArray>
    )

    /**
     * @param mask    non-zero means foreground
     * @param minArea regions smaller than this are dropped before their outline
     *                is traced, which is most of the cost
     */
    fun labelled(mask: Gray, minArea: Int): List<Region> {
        val w = mask.w
        val h = mask.h
        val labels = IntArray(w * h) { -1 }
        val parent = ArrayList<Int>()

        fun find(x: Int): Int {
            var r = x
            while (parent[r] != r) r = parent[r]
            // path compression, iteratively
            var c = x
            while (parent[c] != c) {
                val next = parent[c]
                parent[c] = r
                c = next
            }
            return r
        }

        fun union(a: Int, b: Int) {
            val ra = find(a)
            val rb = find(b)
            if (ra != rb) parent[max(ra, rb)] = min(ra, rb)
        }

        var next = 0
        for (y in 0 until h) {
            for (x in 0 until w) {
                val i = y * w + x
                if ((mask.data[i].toInt() and 0xFF) == 0) continue
                var up = -1
                var left = -1
                if (x > 0 && labels[i - 1] >= 0) left = labels[i - 1]
                if (y > 0 && labels[i - w] >= 0) up = labels[i - w]
                // 8-connectivity
                var upLeft = -1
                var upRight = -1
                if (y > 0) {
                    if (x > 0 && labels[i - w - 1] >= 0) upLeft = labels[i - w - 1]
                    if (x < w - 1 && labels[i - w + 1] >= 0) upRight = labels[i - w + 1]
                }
                val candidates = intArrayOf(left, up, upLeft, upRight).filter { it >= 0 }
                if (candidates.isEmpty()) {
                    labels[i] = next
                    parent.add(next)
                    next++
                } else {
                    val l = candidates.min()
                    labels[i] = l
                    for (c in candidates) union(l, c)
                }
            }
        }

        // Resolve roots and accumulate statistics.
        val rootOf = IntArray(next) { find(it) }
        val areas = HashMap<Int, Int>()
        val bounds = HashMap<Int, IntArray>()
        for (y in 0 until h) {
            for (x in 0 until w) {
                val l = labels[y * w + x]
                if (l < 0) continue
                val r = rootOf[l]
                areas[r] = (areas[r] ?: 0) + 1
                val b = bounds[r]
                if (b == null) {
                    bounds[r] = intArrayOf(x, y, x, y)
                } else {
                    if (x < b[0]) b[0] = x
                    if (y < b[1]) b[1] = y
                    if (x > b[2]) b[2] = x
                    if (y > b[3]) b[3] = y
                }
            }
        }

        val keep = areas.filter { it.value >= minArea }
        if (keep.isEmpty()) return emptyList()

        // Normalise kept roots to 0..n-1 so the outline pass is an array lookup.
        val remap = IntArray(next) { -1 }
        var k = 0
        for (root in keep.keys) remap[root] = k++

        val labelImage = IntArray(w * h) {
            val l = labels[it]
            if (l < 0) -1 else remap[rootOf[l]]
        }

        val outlines = Array(k) { ArrayList<FloatArray>() }
        // A boundary pixel is foreground with at least one 4-neighbour that is
        // not, or that is on the image border.  Tracing those in raster order
        // gives the outline as a closed loop for any simply-connected region.
        for (y in 0 until h) {
            for (x in 0 until w) {
                val id = labelImage[y * w + x]
                if (id < 0) continue
                val border =
                    x == 0 || y == 0 || x == w - 1 || y == h - 1 ||
                        labelImage[y * w + x - 1] != id ||
                        labelImage[y * w + x + 1] != id ||
                        labelImage[(y - 1) * w + x] != id ||
                        labelImage[(y + 1) * w + x] != id
                if (border) outlines[id].add(floatArrayOf(x.toFloat(), y.toFloat()))
            }
        }

        val out = ArrayList<Region>(k)
        for (root in keep.keys) {
            val id = remap[root]
            val b = bounds[root] ?: continue
            val outline = outlines[id]
            if (outline.size < 8) continue
            out.add(Region(keep.getValue(root), b[0], b[1], b[2], b[3], tracePerimeter(outline, w)))
        }
        return out
    }

    /**
     * Walk a region's boundary as an ordered loop.
     *
     * This was originally a nearest-neighbour sort over the border pixel set,
     * which is O(n^2): a sheet's outline at the analyser's working width is
     * already ~2000 pixels, so every frame spent roughly two million distance
     * comparisons ordering a list whose only purpose is corner estimation.  On
     * the live preview that is the difference between 5 fps and 20.
     *
     * Moore boundary tracing instead.  Start at the topmost-leftmost foreground
     * pixel, which is guaranteed to be on the outer boundary, then repeatedly
     * examine the eight neighbours clockwise from where we came from and step to
     * the first one still inside the region.  Each pixel is visited a constant
     * number of times, so the walk is O(perimeter) -- and it produces a
     * genuinely ordered loop, which the old version did not.
     */
    private fun tracePerimeter(points: List<FloatArray>, w: Int): List<FloatArray> {
        if (points.size <= 4) return points
        val inside = HashSet<Long>(points.size * 2)
        var maxY = 0
        for (p in points) {
            inside.add(p[1].toLong() * w + p[0].toLong())
            if (p[1].toInt() > maxY) maxY = p[1].toInt()
        }
        val h = maxY + 1
        // Moore neighbourhood, clockwise from north.  `bdir` is the direction
        // pointing back at the pixel we came from; the scan for the next
        // boundary pixel starts just past it, which is what keeps the walk on
        // the outside instead of cutting through the region.
        val dx = intArrayOf(0, 1, 1, 1, 0, -1, -1, -1)
        val dy = intArrayOf(-1, -1, 0, 1, 1, 1, 0, -1)

        var sx = points[0][0].toInt()
        var sy = points[0][1].toInt()
        for (p in points) {
            val px = p[0].toInt()
            val py = p[1].toInt()
            if (py < sy || (py == sy && px < sx)) { sx = px; sy = py }
        }

        fun inb(x: Int, y: Int): Boolean =
            x >= 0 && y >= 0 && x < w && y < h && inside.contains(y.toLong() * w + x.toLong())

        val loop = ArrayList<FloatArray>()
        loop.add(floatArrayOf(sx.toFloat(), sy.toFloat()))
        var bx = sx - 1          // the start's topmost-leftmost position means
        var by = sy              // west of it is outside the region
        var cx = sx
        var cy = sy
        val limit = points.size * 4 + 64
        while (loop.size < limit) {
            var bdir = 0
            for (i in 0 until 8) {
                if (cx + dx[i] == bx && cy + dy[i] == by) { bdir = i; break }
            }
            var stepped = false
            for (k in 1..8) {
                val d = (bdir + k) % 8
                val nx = cx + dx[d]
                val ny = cy + dy[d]
                if (inb(nx, ny)) {
                    // Everything tested before this one is outside, so the last
                    // tested direction is a valid backtrack reference.
                    bx = cx + dx[(d - 1 + 8) % 8]
                    by = cy + dy[(d - 1 + 8) % 8]
                    cx = nx
                    cy = ny
                    loop.add(floatArrayOf(cx.toFloat(), cy.toFloat()))
                    stepped = true
                    break
                }
            }
            if (!stepped) break
            if (cx == sx && cy == sy && loop.size > 2) break
        }
        return if (loop.size >= 8) loop else points
    }
}

/**
 * Small binary-image primitives that [DocumentDetector] needs.
 *
 * These live here rather than in [ImageOps] because they operate on masks --
 * 0/255 bytes treated as booleans -- and mixing them with the greyscale helpers
 * would make it too easy to call one on the other.
 */
object BinaryOps {
    // intentionally empty; see ImageOps.close / openSquare
}
