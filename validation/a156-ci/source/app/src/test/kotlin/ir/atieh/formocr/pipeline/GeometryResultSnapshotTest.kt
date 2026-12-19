package ir.atieh.formocr.pipeline

import org.junit.Assert.*
import org.junit.Test

class GeometryResultSnapshotTest {
    private fun geometry(cells: Map<String, CellRect>) = FormGeometry(
        0, 220, 0, 240, listOf(0, 220), listOf(TableColumn.of(Column.KM)),
        listOf(0, 240), cells = cells
    )
    private val frame = GeometryFrame(220, 240, "test-exact-frame")

    @Test fun snapshotsAutomaticResultsAndDetectsMutationBeforePersistence() {
        val cells = linkedMapOf("1:km" to CellRect(1f, 2f, 200f, 220f))
        val g = geometry(cells)
        val snapshot = GeometryResultSnapshot.capture(g, frame, PreparationProvenance.CALLER_PREPARED)
        assertTrue(snapshot.matches(frame, g))
        assertFalse(snapshot.matches(frame.copy(sha256 = "other"), g))
        cells["1:km"] = CellRect(1f, 3f, 200f, 220f)
        assertFalse(snapshot.matches(frame, g))
        assertEquals(2f, snapshot.geometryCopy().cells.getValue("1:km").top, 0f)
    }

    @Test fun mapOrderDoesNotChangeRevision() {
        val a = "1:km" to CellRect(1f, 2f, 100f, 110f)
        val b = "2:km" to CellRect(1f, 112f, 100f, 220f)
        val p = PreparationProvenance.UNVERIFIED_INPUT
        assertEquals(GeometryResultSnapshot.capture(geometry(linkedMapOf(a, b)), frame, p).revision,
            GeometryResultSnapshot.capture(geometry(linkedMapOf(b, a)), frame, p).revision)
    }

    @Test fun rejectsNonFiniteOutputRectangles() {
        for (bad in listOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY)) {
            try {
                GeometryResultSnapshot.capture(geometry(mapOf("1:km" to CellRect(bad, 0f, 2f, 3f))),
                    frame, PreparationProvenance.UNVERIFIED_INPUT)
                fail("non-finite rectangle accepted")
            } catch (_: IllegalArgumentException) { }
        }
    }
}
