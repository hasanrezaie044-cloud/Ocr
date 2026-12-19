package ir.atieh.formocr.pipeline

import ir.atieh.formocr.data.TableGeometryStore
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

class GeometryRunSafetyTest {
    private fun page() = Gray(220, 240, ByteArray(220 * 240) { (it % 251).toByte() })
    private fun geometry() = TableGeometry(220, 240,
        floatArrayOf(10f, 100f, 230f), floatArrayOf(5f, 100f, 210f),
        confirmed = true, headerRows = 1)

    @Test fun rejectsAllNonFiniteCoordinates() {
        for (bad in listOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY)) {
            val g = geometry()
            assertFalse(g.copy(rowLines = floatArrayOf(10f, bad, 230f)).isValid())
            assertFalse(g.copy(colLines = floatArrayOf(bad, 100f, 210f)).isValid())
            assertFalse(g.copy(documentQuad = FloatArray(8) { bad }).isValid())
            assertFalse(g.copy(confidence = bad).isValid())
            assertFalse(g.copy(cells = listOf(GeometryCell(0, 0, confidence = bad))).isValid())
        }
    }

    @Test fun snapshotOwnsArraysAndReturnsIndependentCopies() {
        val p = page(); val g = geometry(); val frame = GeometryFrame.of(p)
        val snapshot = GeometryRunSnapshot.capture(g, frame)!!
        g.rowLines[1] = 199f
        val a = snapshot.geometryFor(frame)!!
        assertEquals(100f, a.rowLines[1], 0f)
        a.rowLines[1] = 201f
        assertEquals(100f, snapshot.geometryFor(frame)!!.rowLines[1], 0f)
    }

    @Test fun transformedOrDifferentFrameCannotReuseConfirmation() {
        val p = page(); val f = GeometryFrame.of(p)
        val s = GeometryRunSnapshot.capture(geometry(), f)!!
        assertNull(s.geometryFor(GeometryFrame.of(ImageOps.rotateRightAngle(p, 180))))
        val shifted = Gray(p.w, p.h, p.data.copyOf().also { it[100] = (it[100] + 1).toByte() })
        assertNull(s.geometryFor(GeometryFrame.of(shifted)))
        assertNull(s.geometryFor(f.copy(width = f.width * 2)))
        assertNotNull(s.geometryFor(f))
    }

    @Test fun revisionChangesWithGeometryAndRejectsDimensionMismatch() {
        val f = GeometryFrame.of(page()); val g = geometry()
        val a = GeometryRunSnapshot.capture(g, f)!!
        assertEquals(a.revision, GeometryRunSnapshot.capture(g, f)!!.revision)
        assertNotEquals(a.revision, GeometryRunSnapshot.capture(g.copy(headerRows = 0), f)!!.revision)
        assertNull(GeometryRunSnapshot.capture(g, f.copy(height = 999)))
    }

    @Test fun exactValidSnapshotPreservesElevenColumnsHeadersAndRowCoordinates() {
        val rows = FloatArray(42) { 5f + it * 5f }
        val columns = FloatArray(12) { 5f + it * 18f }
        val original = TableGeometry(220, 240, rows, columns, headerRows = 3, confirmed = true)
        val frame = GeometryFrame.of(page())
        val restored = GeometryRunSnapshot.capture(original, frame)!!.geometryFor(frame)!!
        assertEquals(original.toText(), restored.toText())
        val a = original.toGrid(Column.LTR.map { TableColumn.of(it) })
        val b = restored.toGrid(Column.LTR.map { TableColumn.of(it) })
        assertArrayEquals(a.rowTops, b.rowTops)
        assertArrayEquals(a.columnBounds, b.columnBounds)
        assertEquals(a.columns, b.columns)
        assertEquals(3, restored.headerRows)
        assertEquals(38, restored.dataRows)
    }

    @Test fun legacySerializationRemainsCompatibleButNotExactConfirmation() {
        val root = Files.createTempDirectory("geometry-safety").toFile()
        try {
            val p = page(); val g = geometry(); val sig = TableGeometry.signature(p)
            val restored = TableGeometry.fromText(g.toText())!!
            assertArrayEquals(g.rowLines, restored.rowLines, 0f)
            TableGeometryStore.save(root, g, sig, id = "legacy")
            assertNotNull(TableGeometryStore.findConfirmed(root, sig)) // candidate only
            assertNull(TableGeometryStore.findExact(root, GeometryFrame.of(p)))
            assertTrue(TableGeometryStore.matchForRecognition(root, p) is TableGeometryStore.RecognitionMatch.TemplateCandidate)
        } finally { root.deleteRecursively() }
    }

    @Test fun exactMetadataSurvivesBackupAndSimilarFingerprintIsOnlyCandidate() {
        val root = Files.createTempDirectory("geometry-exact").toFile()
        val target = Files.createTempDirectory("geometry-restore").toFile()
        try {
            val p = page(); val f = GeometryFrame.of(p); val sig = TableGeometry.signature(p)
            TableGeometryStore.save(root, geometry(), sig, exactFrame = f.key)
            assertEquals(1, TableGeometryStore.importText(target, TableGeometryStore.exportText(root)))
            assertNotNull(TableGeometryStore.findExact(target, f))
            assertTrue(TableGeometryStore.matchForRecognition(target, p) is TableGeometryStore.RecognitionMatch.Exact)
            val changed = Gray(p.w, p.h, p.data.copyOf().also { it[100] = (it[100] + 1).toByte() })
            assertNotNull(TableGeometryStore.findConfirmed(target, TableGeometry.signature(changed)))
            assertNull(TableGeometryStore.findExact(target, GeometryFrame.of(changed)))
            assertTrue(TableGeometryStore.matchForRecognition(target, changed) is TableGeometryStore.RecognitionMatch.TemplateCandidate)
        } finally { root.deleteRecursively(); target.deleteRecursively() }
    }
}
