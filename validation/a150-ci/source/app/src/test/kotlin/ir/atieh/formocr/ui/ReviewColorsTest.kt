package ir.atieh.formocr.ui

import androidx.compose.ui.graphics.Color
import ir.atieh.formocr.ui.theme.ReviewColors
import org.junit.Assert.*
import org.junit.Test

class ReviewColorsTest {
    @Test fun probableKeepsAmberAndConfidentKeepsGreen() {
        assertEquals(Color(0xFFA9741E), ReviewColors.probable)
        assertEquals(Color(0xFFFAF0DC), ReviewColors.probableBg)
        assertEquals(Color(0xFF17875A), ReviewColors.confident)
        assertEquals(Color(0xFFE2F3E9), ReviewColors.confidentBg)
    }
    @Test fun uncertainIsRedAndDistinctFromProbable() {
        assertEquals(Color(0xFFB3261E), ReviewColors.uncertain)
        assertEquals(Color(0xFFFCE8E6), ReviewColors.uncertainBg)
        assertNotEquals(ReviewColors.probable, ReviewColors.uncertain)
        assertNotEquals(ReviewColors.probableBg, ReviewColors.uncertainBg)
    }
}
