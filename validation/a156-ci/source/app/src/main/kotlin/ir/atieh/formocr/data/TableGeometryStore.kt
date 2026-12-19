package ir.atieh.formocr.data

import ir.atieh.formocr.pipeline.TableGeometry
import java.io.File

/**
 * Persistent store of confirmed table geometries.
 *
 * One text file per confirmed lattice, tagged with the page fingerprint, so the
 * OCR pipeline can find the geometry a human accepted for *this* document
 * instead of detecting a second, slightly different one.  Files rather than the
 * database on purpose: the geometry is a document artefact, it must survive an
 * app update without a migration, and it has to be trivially includable in a
 * backup.
 *
 * The store never invents anything.  [findConfirmed] picks the closest
 * fingerprint within a tolerance and returns it with the distance; a strict
 * match is available by passing `maxDistance = 0.0`.
 */
object TableGeometryStore {

    private const val DIR = "layout-geometry"
    private const val EXT = ".geo"
    private const val SEP = "\n---\n"

    data class Stored(
        val id: String,
        val savedAt: Long,
        val signature: String,
        val geometry: TableGeometry,
        val note: String?,
        val exactFrame: String? = null
    ) {
        /** Header + body, the same shape [TableGeometryStore.exportText] writes. */
        fun toText(): String = buildString {
            append("id=").append(id).append('\n')
            append("savedAt=").append(savedAt).append('\n')
            append("signature=").append(signature).append('\n')
            exactFrame?.let { append("exactFrame=").append(it).append('\n') }
            if (note != null) append("note=").append(note.replace('\n', ' ')).append('\n')
            append("geometry{\n")
            append(geometry.toText())
            append("}\n")
        }

        companion object {
            fun fromText(text: String): Stored? {
                val gStart = text.indexOf("geometry{")
                if (gStart < 0) return null
                val gEnd = text.lastIndexOf('}')
                if (gEnd <= gStart) return null
                val head = text.substring(0, gStart)
                val body = text.substring(gStart + "geometry{".length, gEnd)
                val map = HashMap<String, String>()
                for (line in head.lineSequence()) {
                    val i = line.indexOf('=')
                    if (i <= 0) continue
                    map[line.substring(0, i).trim()] = line.substring(i + 1).trim()
                }
                val geo = TableGeometry.fromText(body) ?: return null
                return Stored(
                    id = map["id"] ?: "geo",
                    savedAt = map["savedAt"]?.toLongOrNull() ?: 0L,
                    signature = map["signature"] ?: "",
                    geometry = geo,
                    note = map["note"],
                    exactFrame = map["exactFrame"]
                )
            }
        }
    }

    private fun dir(root: File): File = File(root, DIR).apply { if (!exists()) mkdirs() }

    fun save(
        root: File,
        geometry: TableGeometry,
        signature: String,
        note: String? = null,
        id: String = "geo-" + System.currentTimeMillis(),
        exactFrame: String? = null
    ): File {
        val stored = Stored(
            id = id,
            savedAt = System.currentTimeMillis(),
            signature = signature,
            geometry = geometry,
            note = note,
            exactFrame = exactFrame
        )
        val f = File(dir(root), id + EXT)
        f.writeText(stored.toText(), Charsets.UTF_8)
        return f
    }

    fun all(root: File): List<Stored> {
        val d = dir(root)
        val files = d.listFiles { f -> f.isFile && f.name.endsWith(EXT) } ?: return emptyList()
        val out = ArrayList<Stored>(files.size)
        for (f in files) {
            val parsed = Stored.fromText(runCatching { f.readText(Charsets.UTF_8) }.getOrDefault(""))
                ?: continue
            out.add(parsed)
        }
        return out.sortedByDescending { it.savedAt }
    }

    fun count(root: File): Int = dir(root).listFiles { f -> f.isFile && f.name.endsWith(EXT) }?.size ?: 0

    /**
     * The confirmed geometry for a page, or null.
     *
     * [maxDistance] is a share of the 256 fingerprint cells; 0.12 tolerates a
     * re-photograph of the same form and refuses a different one.  Only
     * `confirmed` geometries are ever returned -- an automatic proposal must
     * never masquerade as a human decision.
     */
    sealed interface RecognitionMatch {
        data class Exact(val snapshot: ir.atieh.formocr.pipeline.GeometryRunSnapshot) : RecognitionMatch
        data class TemplateCandidate(val storedId: String) : RecognitionMatch
    }

    fun matchForRecognition(root: File, page: ir.atieh.formocr.pipeline.Gray): RecognitionMatch? {
        val frame = ir.atieh.formocr.pipeline.GeometryFrame.of(page)
        findExact(root, frame)?.let { stored ->
            ir.atieh.formocr.pipeline.GeometryRunSnapshot.capture(stored.geometry, frame)?.let {
                return RecognitionMatch.Exact(it)
            }
        }
        return findConfirmed(root, TableGeometry.signature(page))?.let {
            RecognitionMatch.TemplateCandidate(it.id)
        }
    }

    /** Only exact image identity grants automatic confirmation. Legacy/similar entries
     * remain template candidates through findConfirmed, never execution authority. */
    fun findExact(root: File, frame: ir.atieh.formocr.pipeline.GeometryFrame): Stored? =
        all(root).firstOrNull {
            it.exactFrame == frame.key && it.geometry.confirmed && it.geometry.isValid() &&
                it.geometry.pageWidth == frame.width && it.geometry.pageHeight == frame.height
        }

    fun findConfirmed(root: File, signature: String, maxDistance: Double = 0.12): Stored? {
        var best: Stored? = null
        var bestD = Double.MAX_VALUE
        for (s in all(root)) {
            if (!s.geometry.confirmed) continue
            if (s.geometry.problems().isNotEmpty()) continue
            val d = TableGeometry.signatureDistance(signature, s.signature)
            if (d < bestD) {
                bestD = d
                best = s
            }
        }
        return if (bestD <= maxDistance) best else null
    }

    fun delete(root: File, id: String): Boolean =
        File(dir(root), id + EXT).let { it.exists() && it.delete() }

    /** Every stored geometry as one block of text, for the backup file. */
    fun exportText(root: File): String = all(root).joinToString(SEP) { it.toText() }

    /** Restores what [exportText] wrote; returns how many were written. */
    fun importText(root: File, text: String): Int {
        if (text.isBlank()) return 0
        var n = 0
        for (chunk in text.split(SEP)) {
            val s = Stored.fromText(chunk) ?: continue
            if (s.geometry.problems().isNotEmpty()) continue
            save(
                root = root,
                geometry = s.geometry,
                signature = s.signature,
                note = s.note,
                id = s.id,
                exactFrame = s.exactFrame
            )
            n++
        }
        return n
    }
}
