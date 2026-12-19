package com.zynksoftware.documentscanner.common.utils

/** CameraX target resolution is expressed in target-display coordinates, not sensor coordinates.
 * Capture UI is portrait. Passing 1920x1080 here asks for a landscape crop in that UI.
 * Keep the selected pixel budget but request the entire portrait field. */
internal object StillCaptureSize {
    fun portrait(width: Int, height: Int): Pair<Int, Int> {
        require(width > 0 && height > 0)
        return minOf(width, height) to maxOf(width, height)
    }
}
