package ir.atieh.formocr.pipeline.training

import java.io.File

/**
 * Verified document-level layout annotations, one file per page.
 *
 * One record is a *document*, not a cell: a 38×11 form is a single example with
 * 418 cells in it, and counting those cells as 418 independent samples is the
 * mistake that made the old dataset look healthier than it was.  The record also
 * keeps the page image path it was drawn on, because a layout label without its
 * pixels cannot be retrained or audited.
 *
 * Nothing here is a prediction.  A record exists only after the user pressed
 * "verify"; the auto-annotation that seeded it is a candidate and is discarded
 * if it is not corrected and confirmed.
 */
object LayoutAnnotationStore {

    const val DIR = "layout_annotations"

    data class Record(
        val id: String,
        val pagePath: String?,
        val rows: Int,
        val cols: Int,
        val cells: Int,
        val mergedCells: Int,
        val assignedRegions: Int,
        val updatedAt: Long,
        /** Where the starting boundaries came from: `model`, `geometry`, `blank`. */
        val seededFrom: String
    )

    data class Counts(val documents: Int, val cells: Int, val merged: Int, val assigned: Int) {
        val isEmpty: Boolean get() = documents == 0
    }

    fun dir(root: File): File = File(root, DIR).apply { mkdirs() }

    fun save(
        root: File,
        id: String,
        pagePath: String?,
        annotator: LayoutAnnotator,
        seededFrom: String,
        updatedAt: Long = System.currentTimeMillis()
    ): Record {
        val payload = LinkedHashMap<String, Any?>(annotator.toJson()).apply {
            put("id", id)
            put("page", pagePath)
            put("seeded_from", seededFrom)
            put("updated_at", updatedAt)
            put("verified", true)
        }
        File(dir(root), "$id.json").writeText(Json.write(payload))
        return recordOf(id, payload, annotator)
    }

    fun list(root: File): List<Record> {
        val files = dir(root).listFiles { f -> f.isFile && f.name.endsWith(".json") } ?: return emptyList()
        return files.mapNotNull { f ->
            val text = runCatching { f.readText() }.getOrNull() ?: return@mapNotNull null
            val o = Json.parse(text) as? Map<*, *> ?: return@mapNotNull null
            val ann = LayoutAnnotator.fromJson(text) ?: return@mapNotNull null
            val id = (o["id"] as? String) ?: f.nameWithoutExtension
            recordOf(id, o, ann)
        }.sortedByDescending { it.updatedAt }
    }

    fun annotator(root: File, id: String): LayoutAnnotator? {
        val f = File(dir(root), "$id.json")
        if (!f.isFile) return null
        return LayoutAnnotator.fromJson(runCatching { f.readText() }.getOrElse { "" })
    }

    fun counts(root: File): Counts {
        val records = list(root)
        return Counts(
            documents = records.size,
            cells = records.sumOf { it.cells },
            merged = records.sumOf { it.mergedCells },
            assigned = records.sumOf { it.assignedRegions }
        )
    }

    fun delete(root: File, id: String) {
        runCatching { File(dir(root), "$id.json").delete() }
    }

    private fun recordOf(id: String, o: Map<*, *>, ann: LayoutAnnotator): Record = Record(
        id = id,
        pagePath = o["page"] as? String,
        rows = ann.rowCount,
        cols = ann.colCount,
        cells = ann.cells.size,
        mergedCells = ann.cells.count { it.isMerged },
        assignedRegions = ann.assignments.size,
        updatedAt = (o["updated_at"] as? Number)?.toLong() ?: 0L,
        seededFrom = (o["seeded_from"] as? String) ?: "unknown"
    )
}
