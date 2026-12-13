package ir.atieh.formocr.data

import org.json.JSONArray
import org.json.JSONObject
import java.io.InputStream
import java.io.OutputStream

/**
 * Full backup / restore of every record, cell and correction.
 *
 * The format is plain JSON so a backup can be inspected and diffed, and so a
 * restore can never depend on the app version that produced it.  A `schema`
 * field guards forward compatibility: an unknown newer schema is refused
 * rather than partially applied, because a half-restored database is worse than
 * a clear error.
 */
object Backup {

    const val SCHEMA = 3
    const val MAGIC = "atieh-formocr-backup"

    /**
     * Training data carried by a backup.
     *
     * The database alone was never a complete backup: the corrected cell crops
     * live as files and the confirmed lattices live in `layout-geometry/`, so a
     * restore that only replayed records produced an app whose training screen
     * still looked empty.  Samples are therefore embedded with their crop bytes
     * (small PNGs, base64) and the geometries as the store's own text format --
     * both self-describing, both restorable without the app version that wrote
     * them.
     */
    data class Training(
        val samples: List<Sample> = emptyList(),
        val geometries: String = ""
    ) {
        val isEmpty: Boolean get() = samples.isEmpty() && geometries.isBlank()
    }

    data class Sample(
        val text: String,
        val category: String,
        val groupId: String,
        val verified: Boolean,
        val source: String,
        val note: String?,
        val createdAt: Long,
        val contentHash: String,
        val cropBase64: String?
    )

    fun write(
        records: List<Record>,
        cellsByRecord: Map<Long, List<Cell>>,
        out: OutputStream,
        training: Training? = null
    ) {
        val root = JSONObject()
        root.put("magic", MAGIC)
        root.put("schema", SCHEMA)
        root.put("createdAt", System.currentTimeMillis())
        val arr = JSONArray()
        for (r in records) {
            val o = JSONObject()
            o.put("id", r.id)
            o.put("capturedAt", r.capturedAt)
            o.put("monthKey", r.monthKey ?: JSONObject.NULL)
            o.put("pageLabel", r.pageLabel ?: JSONObject.NULL)
            o.put("account", r.account ?: JSONObject.NULL)
            o.put("rowCount", r.rowCount)
            o.put("imagePath", r.imagePath ?: JSONObject.NULL)
            o.put("gridConfidence", r.gridConfidence.toDouble())
            o.put("engineNotes", r.engineNotes ?: JSONObject.NULL)
            o.put("modelTag", r.modelTag ?: JSONObject.NULL)
            o.put("corrections", r.corrections)
            val cs = JSONArray()
            for (c in cellsByRecord[r.id].orEmpty()) {
                val co = JSONObject()
                co.put("rowIndex", c.rowIndex)
                co.put("columnKey", c.columnKey)
                co.put("rawText", c.rawText)
                co.put("normalizedText", c.normalizedText)
                co.put("confidence", c.confidence.toDouble())
                co.put("uncertain", c.uncertain)
                co.put("note", c.note ?: JSONObject.NULL)
                co.put("correctedText", c.correctedText ?: JSONObject.NULL)
                co.put("correctedAt", c.correctedAt ?: JSONObject.NULL)
                cs.put(co)
            }
            o.put("cells", cs)
            arr.put(o)
        }
        root.put("records", arr)
        if (training != null && !training.isEmpty) {
            val t = JSONObject()
            val sa = JSONArray()
            for (s in training.samples) {
                val o = JSONObject()
                o.put("text", s.text)
                o.put("category", s.category)
                o.put("groupId", s.groupId)
                o.put("verified", s.verified)
                o.put("source", s.source)
                o.put("note", s.note ?: JSONObject.NULL)
                o.put("createdAt", s.createdAt)
                o.put("contentHash", s.contentHash)
                o.put("crop", s.cropBase64 ?: JSONObject.NULL)
                sa.put(o)
            }
            t.put("samples", sa)
            t.put("geometries", training.geometries)
            root.put("training", t)
        }
        out.write(root.toString(1).toByteArray(Charsets.UTF_8))
        out.flush()
    }

    class RestoreResult(val records: Int, val cells: Int)

    class RestoreException(message: String) : Exception(message)

    /**
     * Parses a backup and hands each record to [sink]; the database stays
     * responsible for the actual insert so this stays testable.
     */
    suspend fun restore(
        input: InputStream,
        sink: suspend (Record, List<Cell>) -> Unit,
        onTraining: suspend (Training) -> Unit = {}
    ): RestoreResult {
        val text = input.readBytes().toString(Charsets.UTF_8)
        val root = try {
            JSONObject(text)
        } catch (t: Throwable) {
            throw RestoreException("فایل پشتیبان معتبر نیست (JSON خراب است)")
        }
        if (root.optString("magic") != MAGIC) {
            throw RestoreException("این فایل، پشتیبان این برنامه نیست")
        }
        val schema = root.optInt("schema", 0)
        if (schema > SCHEMA) {
            throw RestoreException(
                "نسخهٔ فایل پشتیبان ($schema) از این برنامه جدیدتر است"
            )
        }
        val arr = root.optJSONArray("records") ?: JSONArray()
        var nRec = 0
        var nCell = 0
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val rec = Record(
                id = 0,
                capturedAt = o.optLong("capturedAt"),
                monthKey = o.stringOrNull("monthKey"),
                pageLabel = o.stringOrNull("pageLabel"),
                account = o.stringOrNull("account"),
                rowCount = o.optInt("rowCount"),
                imagePath = o.stringOrNull("imagePath"),
                gridConfidence = o.optDouble("gridConfidence", 0.0).toFloat(),
                engineNotes = o.stringOrNull("engineNotes"),
                modelTag = o.stringOrNull("modelTag"),
                corrections = o.optString("corrections", "{}")
            )
            val cs = o.optJSONArray("cells") ?: JSONArray()
            val cells = ArrayList<Cell>(cs.length())
            for (j in 0 until cs.length()) {
                val c = cs.getJSONObject(j)
                cells.add(
                    Cell(
                        recordId = 0,
                        rowIndex = c.optInt("rowIndex"),
                        columnKey = c.optString("columnKey"),
                        rawText = c.optString("rawText"),
                        normalizedText = c.optString("normalizedText"),
                        confidence = c.optDouble("confidence", 0.0).toFloat(),
                        uncertain = c.optBoolean("uncertain"),
                        note = c.stringOrNull("note"),
                        correctedText = c.stringOrNull("correctedText"),
                        correctedAt = if (c.isNull("correctedAt")) null else c.optLong("correctedAt")
                    )
                )
            }
            sink(rec, cells)
            nRec++
            nCell += cells.size
        }
        // Training data is restored after the records, so a failure here cannot
        // cost the user their documents.
        val t = root.optJSONObject("training")
        if (t != null) {
            val samples = ArrayList<Sample>()
            val sa = t.optJSONArray("samples") ?: JSONArray()
            for (i in 0 until sa.length()) {
                val o = sa.getJSONObject(i)
                samples.add(
                    Sample(
                        text = o.optString("text", ""),
                        category = o.optString("category", ""),
                        groupId = o.optString("groupId", ""),
                        verified = o.optBoolean("verified", false),
                        source = o.optString("source", "cell"),
                        note = o.stringOrNull("note"),
                        createdAt = o.optLong("createdAt", 0L),
                        contentHash = o.optString("contentHash", ""),
                        cropBase64 = o.stringOrNull("crop")
                    )
                )
            }
            onTraining(Training(samples, t.optString("geometries", "")))
        }
        return RestoreResult(nRec, nCell)
    }

    private fun JSONObject.stringOrNull(key: String): String? =
        if (isNull(key)) null else optString(key).takeIf { it.isNotEmpty() }
}
