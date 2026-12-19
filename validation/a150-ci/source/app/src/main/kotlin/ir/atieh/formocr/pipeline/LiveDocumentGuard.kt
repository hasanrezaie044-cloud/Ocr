package ir.atieh.formocr.pipeline

import kotlin.math.max

/** A live lock is only meaningful when the entire detected outline is visible.
 * CameraX FILL_CENTER can hide a large part of the analysis frame. In
 * particular, the bright-extent fallback is not proof of a page edge when its
 * bounding box touches the sensor boundary. This guard is intentionally only
 * used for live guidance; already-cropped gallery scans still use the normal
 * detection and OCR path.
 */
object LiveDocumentGuard {
    fun isVisible(q: DocumentDetector.Quad, frameWidth: Int, frameHeight: Int,
                  viewWidth: Int, viewHeight: Int): Boolean {
        if (frameWidth <= 0 || frameHeight <= 0 || viewWidth <= 0 || viewHeight <= 0) return false
        val scale = max(viewWidth.toFloat() / frameWidth, viewHeight.toFloat() / frameHeight)
        val dx = (viewWidth - frameWidth * scale) / 2f
        val dy = (viewHeight - frameHeight * scale) / 2f
        val margin = 2f
        for (i in 0 until 4) {
            val x = q.x[i]
            val y = q.y[i]
            if (!x.isFinite() || !y.isFinite() || x <= margin || y <= margin ||
                x >= frameWidth - 1 - margin || y >= frameHeight - 1 - margin) return false
            val vx = x * scale + dx
            val vy = y * scale + dy
            if (vx < 0f || vy < 0f || vx > viewWidth || vy > viewHeight) return false
        }
        return true
    }
}
