package ir.atieh.formocr.pipeline

import org.junit.Assert.*
import org.junit.Test

class DateTessWitnessTest {
    @Test fun hashesExactBytesWithoutMutatingThem() {
        val pixels = "abc".toByteArray()
        val before = pixels.copyOf()
        val line = DateTessWitness.describe("no-digit", 9, 3, 1, pixels, "x")
        assertTrue(line.contains("sha256=ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"))
        assertTrue(line.contains("slot=9 input=3x1"))
        assertArrayEquals(before, pixels)
    }

    @Test fun escapesControlCharactersAndBoundsRawEvidence() {
        val line = DateTessWitness.describe("multiple-digits", 2, 1, 1, byteArrayOf(0), "\n\t۳".repeat(1000))
        assertFalse(line.contains('\n'))
        assertFalse(line.contains('\t'))
        assertTrue(line.contains("rawUnits=000a,0009,06f3"))
        assertTrue(line.contains("rawLength=3000"))
        assertTrue(line.length < 300)
    }

    @Test fun distinguishesUnavailableInputWithoutFakeHash() {
        val line = DateTessWitness.describe("engine-unavailable", 0, 0, 0, null, null)
        assertTrue(line.contains("sha256=none rawUnits=none rawLength=0"))
    }
}
