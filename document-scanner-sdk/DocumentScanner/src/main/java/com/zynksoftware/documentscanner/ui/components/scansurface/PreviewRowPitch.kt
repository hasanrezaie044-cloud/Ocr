package com.zynksoftware.documentscanner.ui.components.scansurface

import org.opencv.core.Mat
import org.opencv.imgproc.Imgproc
import kotlin.math.abs

/** Measured horizontal-rule spacing, not page-height / assumed row count. */
internal object PreviewRowPitch {
    fun measure(rgba: Mat): Double? {
        val gray = Mat(); val edges = Mat(); val lines = Mat()
        try {
            Imgproc.cvtColor(rgba, gray, Imgproc.COLOR_RGBA2GRAY)
            Imgproc.Canny(gray, edges, 60.0, 150.0)
            Imgproc.HoughLinesP(edges, lines, 1.0, Math.PI/180.0, 35,
                minOf(rgba.cols(),rgba.rows())*.35, 8.0)
            // Device frames can be sensor-landscape while the paper is portrait.
            val ys = mutableListOf<Double>(); val xs = mutableListOf<Double>()
            for(i in 0 until lines.rows()) {
                val l = lines.get(i,0) ?: continue
                val dx = abs(l[2]-l[0]); val dy = abs(l[3]-l[1])
                if(dy <= dx*.06) ys += (l[1]+l[3])/2
                if(dx <= dy*.06) xs += (l[0]+l[2])/2
            }
            fun pitch(positions: List<Double>): Double? {
                val grouped = mutableListOf<Double>()
                for(y in positions.sorted()) if(grouped.isEmpty() || y-grouped.last() > 3) grouped += y
                val gaps = grouped.zipWithNext { a,b -> b-a }.filter { it >= 4 }.sorted()
                if(gaps.size < 8) return null
                val median = gaps[gaps.size/2]
                return median.takeIf { gaps.count { abs(it-median) < median*.3 } >= gaps.size*.6 }
            }
            return pitch(if(ys.size >= xs.size) ys else xs)
        } finally { lines.release(); edges.release(); gray.release() }
    }
}
