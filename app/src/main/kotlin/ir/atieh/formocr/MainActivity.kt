package ir.atieh.formocr

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import ir.atieh.formocr.ui.FormOcrNavHost
import ir.atieh.formocr.ui.theme.FormOcrTheme

/**
 * Single-activity host.
 *
 * The whole UI is forced to [LayoutDirection.Rtl]: the form, the language and
 * the users are Persian, and mixing directions inside one screen is the fastest
 * way to make a data table unreadable.  Numeric cells are laid out
 * left-to-right *inside* their own box, which is the correct behaviour for
 * digits in Persian text.
 */
class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            FormOcrTheme {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    FormOcrNavHost()
                }
            }
        }
    }
}
