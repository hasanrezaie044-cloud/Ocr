package ir.atieh.formocr.export

import org.junit.Assert.*
import org.junit.Test

class PdfRowLayoutTest {
    @Test fun fontBoxStaysInsideRowsIncludingTheReportedPdfHeights() {
        for (height in listOf(14f, 17.12195f, 17.55f, 22f)) {
            for (top in listOf(0f, 94f, 700f)) {
                for ((fontTop, fontBottom) in listOf(-11f to 3f, -18f to 6f, -5f to 1f)) {
                    val p = PdfRowLayout.place(top, height, fontTop, fontBottom)
                    assertTrue(p.textScale > 0f && p.textScale <= 1f)
                    assertTrue(p.baseline + fontTop * p.textScale >= top + .999f)
                    assertTrue(p.baseline + fontBottom * p.textScale <= top + height - .999f)
                }
            }
        }
    }

    @Test fun doesNotEnlargeSmallFontsOrAccumulateDrift() {
        for (row in 0 until 100) {
            val top = 94f + row * 17.55f
            val p = PdfRowLayout.place(top, 17.55f, -6f, 2f)
            assertEquals(1f, p.textScale, 0f)
            assertEquals(top + (17.55f - 8f) / 2f + 6f, p.baseline, .001f)
        }
    }

    @Test fun rejectsInvalidGeometry() {
        for (bad in listOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY)) {
            assertThrows(IllegalArgumentException::class.java) { PdfRowLayout.place(bad, 14f, -8f, 2f) }
            assertThrows(IllegalArgumentException::class.java) { PdfRowLayout.place(0f, bad, -8f, 2f) }
            assertThrows(IllegalArgumentException::class.java) { PdfRowLayout.place(0f, 14f, bad, 2f) }
            assertThrows(IllegalArgumentException::class.java) { PdfRowLayout.place(0f, 14f, -8f, bad) }
        }
        assertThrows(IllegalArgumentException::class.java) { PdfRowLayout.place(0f, 2f, -8f, 2f) }
        assertThrows(IllegalArgumentException::class.java) { PdfRowLayout.place(0f, 14f, 2f, 2f) }
    }
}
