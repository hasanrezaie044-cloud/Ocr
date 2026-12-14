package ir.atieh.formocr.pipeline

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class OpenCvMagicColorTest {
    @Test fun nativeAdaptiveThresholdUsesGaussian15C10AndPreservesEvidence() {
        val page = Gray.of(80, 48)
        for (y in 0 until page.h) for (x in 0 until page.w) page[x, y] = 120 + x
        for (y in 10..37) for (x in 35..36) page[x, y] = 30
        val evidence = page.data.copyOf()
        val result = OcrPrep.choose(page, OpenCvMagicColor::apply)
        assertEquals("black_white", result.name)
        assertTrue(GaussianAdaptiveThreshold.isBinary(result.image))
        assertArrayEquals(evidence, page.data)
        assertEquals(0, result.image[35, 20])
        assertEquals(255, result.image[10, 20])
        assertTrue(Enhancer.checkForOcr(page, result.image).safe)
    }
}
