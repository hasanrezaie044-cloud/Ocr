package ir.atieh.formocr.pipeline

import kotlin.math.*

/** Immutable selection in the exact, rotated source frame. No confirmed lattice is reused. */
data class EngineInputFrame(val sourceWidth: Int, val sourceHeight: Int,
    val left: Int, val top: Int, val right: Int, val bottom: Int,
    val outputWidth: Int, val outputHeight: Int) {
    fun validFor(page: Gray): Boolean = sourceWidth == page.w && sourceHeight == page.h &&
        left >= 0 && top >= 0 && right <= page.w && bottom <= page.h &&
        right-left >= 64 && bottom-top >= 64 && outputWidth in 64..3200 && outputHeight in 64..3200 &&
        outputWidth <= right-left && outputHeight <= bottom-top &&
        outputWidth.toLong()*outputHeight <= 8_000_000 &&
        abs(outputWidth.toDouble()/outputHeight - (right-left).toDouble()/(bottom-top)) < .01

    fun render(page: Gray): Gray {
        require(validFor(page)) { "کادر با تصویر اصلی سازگار نیست" }
        return ImageOps.cropResize(page,left,top,right,bottom,outputWidth,outputHeight)
    }

    companion object {
        /** Size is a ceiling: never manufacture source detail through enlargement. */
        fun manual(w: Int, h: Int, requestedW: Int, requestedH: Int,
            zoom: Float, centerX: Float, centerY: Float): EngineInputFrame? {
            if (w < 64 || h < 64 || requestedW !in 640..3200 || requestedH !in 640..3200 ||
                requestedW.toLong()*requestedH > 8_000_000 || !zoom.isFinite() || zoom !in 1f..4f ||
                !centerX.isFinite() || !centerY.isFinite()) return null
            val ratio = requestedW.toDouble()/requestedH
            val cw = (min(w.toDouble(),h*ratio)/zoom).roundToInt().coerceIn(64,w)
            val ch = (cw/ratio).roundToInt().coerceIn(64,h)
            val x = (centerX*w-cw/2.0).roundToInt().coerceIn(0,w-cw)
            val y = (centerY*h-ch/2.0).roundToInt().coerceIn(0,h-ch)
            val scale = min(1.0,min(requestedW.toDouble()/cw,requestedH.toDouble()/ch))
            return EngineInputFrame(w,h,x,y,x+cw,y+ch,max(64,(cw*scale).roundToInt()),max(64,(ch*scale).roundToInt()))
        }

        fun automatic(page: Gray): EngineInputFrame? {
            val grid = FormGridDetector().detectForRecognition(page) ?: return null
            if (!grid.templateMatched || grid.columns.size != 11 || grid.ruleHits < 9 || grid.rows < 20) return null
            val left = (grid.columnBounds.first()-16).coerceAtLeast(0)
            val right = (grid.columnBounds.last()+17).coerceAtMost(page.w)
            // Preserve printed header, not merely the data body.
            val bottom = (grid.rowTops.last()+17).coerceAtMost(page.h)
            val scale = min(1.0, 3000.0/max(right-left,bottom))
            return EngineInputFrame(page.w,page.h,left,0,right,bottom,
                ((right-left)*scale).roundToInt(),(bottom*scale).roundToInt()).takeIf { it.validFor(page) }
        }
    }
}
