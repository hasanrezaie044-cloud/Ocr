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

enum class PreparationProvenance { UNVERIFIED_INPUT, CALLER_PREPARED, ENGINE_PREPARED, EXACT_CONFIRMED_FRAME }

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
