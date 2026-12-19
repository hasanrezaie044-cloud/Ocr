package ir.atieh.formocr.pipeline

import org.junit.Assert.*
import org.junit.Test

class GaussianAdaptiveThresholdTest {
    @Test fun shadowGradientBecomesWhiteWhileDarkStrokesRemainBlack() {
        val source = Gray.of(80, 48)
        for (y in 0 until source.h) for (x in 0 until source.w) {
            source[x, y] = 120 + x
        }
        for (y in 10..37) for (x in 35..36) source[x, y] = 30
        val evidence = source.data.copyOf()
        val binary = GaussianAdaptiveThreshold.apply(source)
        assertEquals(source.w, binary.w)
        assertEquals(source.h, binary.h)
        assertArrayEquals(evidence, source.data)
        assertTrue(GaussianAdaptiveThreshold.isBinary(binary))
        assertEquals(255, binary[10, 20])
        assertEquals(255, binary[60, 20])
        assertEquals(0, binary[35, 20])
    }

    @Test fun alreadyBinaryImportIsPreferredWithoutChangingAnyPixels() {
        val page = Gray.of(48, 48)
        for (y in 10..35) for (x in 10..35) page[x, y] = 0
        val choice = OcrPrep.choose(page)
        assertEquals("black_white", choice.name)
        assertSame(page, choice.image)
        assertTrue(Enhancer.checkForOcr(page, choice.image).safe)
    }

    @Test fun exactBinaryThresholdIsNeverReplacedByRawBecauseOfEdgeEnergy() {
        val source = Gray.of(32, 32, 200)
        for (y in 0 until 32) for (x in 0 until 32) source[x, y] = if (x % 2 == 0) 190 else 200
        val binary = Gray.of(32, 32)
        for (y in 0 until 32) for (x in 0 until 32) binary[x, y] = if (x % 2 == 0) 0 else 255
        val choice = OcrPrep.choose(source) { binary }
        val candidate = choice.candidates.single { it.name == "black_white" }
        assertTrue(candidate.strokeRatio > 1.6)
        assertTrue(candidate.safe)
        assertSame(binary, choice.image)
        assertTrue(Enhancer.checkForOcr(source, binary).safe)
    }

    @Test fun thresholdCannotSilentlyChangeGeometry() {
        try {
            OcrPrep.choose(Gray.of(32, 32)) { Gray.of(16, 16) }
            fail("Changed geometry must be rejected")
        } catch (_: IllegalArgumentException) {
            // Deliberately not an edge-energy or contrast restriction.
        }
    }
}
