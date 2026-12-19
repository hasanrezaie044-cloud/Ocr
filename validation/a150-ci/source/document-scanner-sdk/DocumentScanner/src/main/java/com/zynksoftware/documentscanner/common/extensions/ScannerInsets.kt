package com.zynksoftware.documentscanner.common.extensions

import android.view.View
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.doOnAttach
import androidx.core.view.updatePadding

/** Keep the complete scanner UI, including fixed-height action bars, in the safe area. */
internal fun View.applyScannerInsets() {
    val originalLeft = paddingLeft
    val originalTop = paddingTop
    val originalRight = paddingRight
    val originalBottom = paddingBottom
    ViewCompat.setOnApplyWindowInsetsListener(this) { view, windowInsets ->
        val safe = windowInsets.getInsets(
            WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
        )
        // Always use the original values: repeated dispatches must not accumulate padding.
        // Pad the root rather than the fixed-height bar so its controls retain their height.
        view.updatePadding(
            left = originalLeft + safe.left,
            top = originalTop + safe.top,
            right = originalRight + safe.right,
            bottom = originalBottom + safe.bottom
        )
        // This root owns the safe area; descendants must not apply the same insets twice.
        WindowInsetsCompat.CONSUMED
    }
    doOnAttach { ViewCompat.requestApplyInsets(it) }
}
