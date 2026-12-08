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

    const val SCHEMA = 2
    const val MAGIC = "atieh-formocr-backup"

    fun write(records: List<Record>, cellsByRecord: Map<Long, List<Cell>>, out: OutputStream) {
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
        sink: suspend (Record, List<Cell>) -> Unit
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
        return RestoreResult(nRec, nCell)
    }

    private fun JSONObject.stringOrNull(key: String): String? =
        if (isNull(key)) null else optString(key).takeIf { it.isNotEmpty() }
}
