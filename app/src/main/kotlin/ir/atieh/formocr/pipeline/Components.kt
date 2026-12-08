package ir.atieh.formocr.pipeline

import kotlin.math.abs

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
     * Turn the unordered set of border pixels into an ordered loop.
     *
     * Walking nearest-neighbour is enough here and far cheaper than a true
     * boundary follower: the points are one pixel apart on a rasterised outline,
     * so the nearest unvisited point is almost always the next one along.  The
     * result is only used to estimate corner positions, so a slightly ragged
     * order in a tight concavity does not matter.
     */
    private fun tracePerimeter(points: List<FloatArray>, @Suppress("UNUSED_PARAMETER") w: Int): List<FloatArray> {
        if (points.size <= 4) return points
        val remaining = points.toMutableList()
        val out = ArrayList<FloatArray>(points.size)
        // Start at the topmost-then-leftmost point so the walk is deterministic.
        var current = remaining.minByOrNull { it[1] * 100000f + it[0] } ?: return points
        out.add(current)
        remaining.remove(current)
        while (remaining.isNotEmpty()) {
            var bestI = -1
            var bestD = Float.MAX_VALUE
            for (i in remaining.indices) {
                val p = remaining[i]
                val d = abs(p[0] - current[0]) + abs(p[1] - current[1])
                if (d < bestD) { bestD = d; bestI = i }
                if (bestD <= 1.5f) break
            }
            if (bestI < 0) break
            current = remaining.removeAt(bestI)
            out.add(current)
        }
        return out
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
