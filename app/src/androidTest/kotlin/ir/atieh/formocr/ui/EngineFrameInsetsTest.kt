package ir.atieh.formocr.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import ir.atieh.formocr.pipeline.EngineInputFrame
import ir.atieh.formocr.pipeline.Gray
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Device tests: run with three-button AND gesture navigation, including IME.
 * JVM CI is not evidence of Samsung system-inset behaviour.
 */
@RunWith(AndroidJUnit4::class)
class EngineFrameInsetsTest {
    @get:Rule val compose = createComposeRule()

    @Test fun manualApplyStaysInsideSafeContentAndPublishesOnlyOnClick() {
        val image=Gray.of(400,600).apply { data.fill(255.toByte()) }
        var applied: EngineInputFrame?=null
        var density=1f
        compose.setContent { MaterialTheme {
            density=LocalDensity.current.density
            EngineInputFrameDialog(image,0,onDismiss={},onApply={applied=it})
        } }
        compose.onNodeWithText("دستی").performClick()
        compose.waitForIdle()
        compose.waitUntil(15_000) {
            runCatching { compose.onNodeWithText("اعمال کادر").assertIsEnabled(); true }.getOrDefault(false)
        }
        assertNull(applied)
        compose.onNodeWithText("اعمال کادر").assertIsDisplayed().assertIsEnabled()
        val safe=compose.onNodeWithTag("engine-frame-safe-content").fetchSemanticsNode().boundsInRoot
        val button=compose.onNodeWithText("اعمال کادر").fetchSemanticsNode().boundsInRoot
        assertTrue(button.bottom <= safe.bottom)
        assertTrue(button.top >= safe.top)
        val dialog=compose.onNode(isDialog()).fetchSemanticsNode().boundsInRoot
        val actions=compose.onNodeWithTag("engine-frame-actions").fetchSemanticsNode().boundsInRoot
        assertTrue("Footer must have physical space below it even with zero reported insets",
            dialog.bottom-actions.bottom >= EngineFrameFooterPolicy.MIN_BOTTOM_DP*density-2f)
        compose.onNodeWithText("اعمال کادر").performClick()
        compose.runOnIdle { assertNotNull(applied); assertTrue(applied!!.validFor(image)) }
    }

    @Test fun applyRemainsVisibleWhileEditingResolution() {
        val image=Gray.of(400,600).apply { data.fill(255.toByte()) }
        compose.setContent { MaterialTheme {
            EngineInputFrameDialog(image,0,onDismiss={},onApply={})
        } }
        compose.onNodeWithText("دستی").performClick()
        compose.onNodeWithText("۲۰۰۰").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("اعمال کادر").assertIsDisplayed()
    }
}
