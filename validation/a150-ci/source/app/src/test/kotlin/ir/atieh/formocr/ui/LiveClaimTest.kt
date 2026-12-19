package ir.atieh.formocr.ui

import ir.atieh.formocr.pipeline.DocumentDetector
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Only a measured and accepted paper edge may be drawn green.
 *
 * The 2026-12-13 report (five screenshots) shows a green box the size of a table
 * with the sheet inside it, and «برگه آماده ثبت است» underneath.  That quad was
 * the bright region's bounding box — a real crop, a false claim.
 */
class LiveClaimTest {

    private fun claim(
        kind: DocumentDetector.Kind,
        gate: Boolean?,
        estimated: Boolean = false,
        hasQuad: Boolean = true
    ) = LiveClaimRules.of(hasQuad, kind, estimated, gate)

    @Test
    fun `no quad at all is searching, never a box`() {
        assertEquals(LiveClaim.SEARCHING, claim(DocumentDetector.Kind.NONE, null, hasQuad = false))
        assertEquals(LiveClaim.SEARCHING, claim(DocumentDetector.Kind.EDGE, true, hasQuad = false))
    }

    @Test
    fun `a measured edge that the paper gate accepted is green`() {
        assertEquals(LiveClaim.MEASURED, claim(DocumentDetector.Kind.EDGE, gate = true))
        // "not measured" (null verdict) is not a refusal: nothing contradicted it.
        assertEquals(LiveClaim.MEASURED, claim(DocumentDetector.Kind.EDGE, gate = null))
    }

    @Test
    fun `an extent crop is amber even though a quad exists`() {
        // The reported case: white paper on light wood, bbox = paper + wood.
        assertEquals(LiveClaim.GUESSED, claim(DocumentDetector.Kind.EXTENT, gate = true))
    }

    @Test
    fun `an outline the gate refused is amber`() {
        assertEquals(LiveClaim.GUESSED, claim(DocumentDetector.Kind.EDGE, gate = false))
    }

    @Test
    fun `an outline inferred from the printed table is amber`() {
        assertEquals(
            LiveClaim.GUESSED,
            claim(DocumentDetector.Kind.EDGE, gate = true, estimated = true)
        )
    }
}
