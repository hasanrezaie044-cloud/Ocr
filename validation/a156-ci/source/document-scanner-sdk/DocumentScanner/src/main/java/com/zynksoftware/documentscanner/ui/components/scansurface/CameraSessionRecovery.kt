package com.zynksoftware.documentscanner.ui.components.scansurface

/** Application calls on main thread; keeps no Activity or bitmap references. */
object CameraSessionRecovery {
    fun installLogger(sink: (String) -> Unit) { ScanSurfaceView.diagnosticSink = sink }
    fun reset() { ScanSurfaceView.resetPendingSession() }
}
