package com.zynksoftware.documentscanner.ui.components.scansurface

/** Measures sensor capture cadence, not analyzer throughput or rendered display FPS. */
internal class PreviewFrameRate {
    data class Reading(val fps: Double, val sustainedLow: Boolean)
    private var first = 0L
    private var last = 0L
    private var intervals = 0
    private var lowWindows = 0
    @Synchronized fun reset() { first = 0; last = 0; intervals = 0; lowWindows = 0 }
    @Synchronized fun sample(timestampNs: Long): Reading? {
        if(timestampNs <= last) return null
        if(last == 0L) { first = timestampNs; last = timestampNs; return null }
        last = timestampNs
        intervals++
        val seconds = (timestampNs-first)/1_000_000_000.0
        if(seconds < 2) return null
        val fps = intervals/seconds
        lowWindows = if(fps < 20) lowWindows+1 else 0
        first = timestampNs; intervals = 0
        return Reading(fps, lowWindows >= 2)
    }
}
