package ir.atieh.formocr.pipeline

import java.security.MessageDigest

/** Exact pixel identity: unlike the layout fingerprint this is not a similarity score. */
data class GeometryFrame(val width: Int, val height: Int, val sha256: String) {
    companion object {
        fun of(page: Gray): GeometryFrame {
            val digest = MessageDigest.getInstance("SHA-256").digest(page.data)
            return GeometryFrame(page.w, page.h, digest.joinToString("") { "%02x".format(it) })
        }
    }
    val key: String get() = "$width:$height:$sha256"
}

enum class PreparationProvenance { UNVERIFIED_INPUT, CALLER_PREPARED, ENGINE_PREPARED, ENGINE_RECTIFICATION_FAILED, EXACT_CONFIRMED_FRAME }

/** Owns serialized values, never caller-owned arrays; every consumer gets a fresh copy. */
class GeometryRunSnapshot private constructor(
    val frame: GeometryFrame,
    val revision: String,
    val provenance: PreparationProvenance,
    private val serialized: String
) {
    fun geometryFor(actual: GeometryFrame): TableGeometry? =
        if (actual == frame) TableGeometry.fromText(serialized)?.takeIf { it.isValid() } else null

    companion object {
        fun capture(geometry: TableGeometry, frame: GeometryFrame): GeometryRunSnapshot? {
            if (!geometry.confirmed || !geometry.isValid() ||
                geometry.pageWidth != frame.width || geometry.pageHeight != frame.height) return null
            val text = geometry.toText()
            val revision = MessageDigest.getInstance("SHA-256")
                .digest((frame.key + "\n" + text).toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
            return GeometryRunSnapshot(frame, revision, PreparationProvenance.EXACT_CONFIRMED_FRAME, text)
        }
    }
}

/** Immutable output geometry for every run, including automatically detected grids. */
class GeometryResultSnapshot private constructor(
    val frame: GeometryFrame,
    val revision: String,
    val provenance: PreparationProvenance,
    private val geometry: FormGeometry
) {
    fun geometryCopy(): FormGeometry = copyOf(geometry)
    fun matches(actualFrame: GeometryFrame, actualGeometry: FormGeometry): Boolean =
        frame == actualFrame && geometry == actualGeometry

    companion object {
        private fun copyOf(g: FormGeometry): FormGeometry = g.copy(
            columnBounds = g.columnBounds.toList(), columns = g.columns.toList(),
            rowTops = g.rowTops.toList(), cells = g.cells.toMap(), rowBands = g.rowBands.toMap()
        )
        fun capture(g: FormGeometry, frame: GeometryFrame, provenance: PreparationProvenance): GeometryResultSnapshot {
            require(frame.width > 0 && frame.height > 0)
            require((g.cells.values + g.rowBands.values).all {
                it.left.isFinite() && it.top.isFinite() && it.right.isFinite() && it.bottom.isFinite()
            }) { "Non-finite output geometry" }
            val owned = copyOf(g)
            val canonical = owned.copy(cells = owned.cells.toSortedMap(), rowBands = owned.rowBands.toSortedMap())
            val revision = MessageDigest.getInstance("SHA-256")
                .digest((frame.key + "\n" + canonical).toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
            return GeometryResultSnapshot(frame, revision, provenance, owned)
        }
    }
}
