package com.zynksoftware.documentscanner

import android.view.LayoutInflater
import android.view.View
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.zynksoftware.documentscanner.common.extensions.applyScannerInsets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ScannerInsetsTest {
    @Test
    fun repeatedInsetsPreserveOriginalPaddingWithoutAccumulating() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val root = View(instrumentation.targetContext)
            root.setPadding(3, 5, 7, 11)
            root.applyScannerInsets()
            fun dispatch(bottom: Int) {
                val insets = WindowInsetsCompat.Builder()
                    .setInsets(WindowInsetsCompat.Type.systemBars(), Insets.of(0, 24, 0, bottom))
                    .build()
                ViewCompat.dispatchApplyWindowInsets(root, insets)
            }
            dispatch(48)
            dispatch(48)
            assertEquals(59, root.paddingBottom)
            assertEquals(29, root.paddingTop)
            dispatch(24)
            assertEquals(35, root.paddingBottom)
            dispatch(0)
            assertEquals(11, root.paddingBottom)
            assertEquals(3, root.paddingLeft)
            assertEquals(7, root.paddingRight)
        }
    }

    @Test
    fun cropAndProcessingConfirmButtonsStayAboveNavigationArea() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            for (layout in listOf(R.layout.fragment_image_crop, R.layout.fragment_image_processing)) {
                val root = LayoutInflater.from(instrumentation.targetContext).inflate(layout, null)
                root.applyScannerInsets()
                val insets = WindowInsetsCompat.Builder()
                    .setInsets(WindowInsetsCompat.Type.systemBars(), Insets.of(0, 24, 0, 80))
                    .build()
                ViewCompat.dispatchApplyWindowInsets(root, insets)
                root.measure(
                    View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY)
                )
                root.layout(0, 0, 1080, 1920)
                val bar = root.findViewById<View>(R.id.bottomBar)
                val confirm = root.findViewById<View>(R.id.confirmButton)
                assertTrue(bar.bottom <= 1920 - 80)
                assertTrue(confirm.height > 0)
                assertTrue(confirm.bottom <= bar.height)
            }
        }
    }
}
