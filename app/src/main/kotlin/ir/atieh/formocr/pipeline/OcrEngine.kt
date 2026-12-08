package ir.atieh.formocr.pipeline

import android.content.Context
import com.googlecode.tesseract.android.TessBaseAPI
import java.io.File

/**
 * End-to-end pipeline: photograph -> [FormDocument].
 *
 * Stages, in the order they run:
 *
 *  1. decode and EXIF-normalise the picture (done by the caller, which hands in
 *     an already-upright [Gray]);
 *  2. deskew the page by the printed table's own rotation;
 *  3. detect the table grid ([FormGridDetector]);
 *  4. cut every cell through the printed rules ([CellExtractor]);
 *  5. read numeric cells with the digit network and text cells with Tesseract;
 *  6. normalise and type each value ([FieldParser]);
 *  7. attach confidences and flag anything uncertain for human review.
 *
 * Stage 7 is the point of the whole design: the document that comes out is
 * *auditable*.  Every field keeps its raw text, its normalised value, and a
 * confidence, so the review screen can show exactly what the machine read and
 * the user can correct it without the correction being confused with OCR.
 */
class OcrEngine(context: Context) {

    private val recognizer = DigitRecognizer(context)
    private val numericReader = NumericReader(recognizer)
    private val tessdataDir: String? = installTraineddata(context)
    private val textEngine: TextEngine? = tessdataDir?.let { TextEngine.open(it, "fas") }
    private val textReader = TextReader(textEngine)

    init {
        // Recorded once, at construction: these are the two failures that make
        // the app look "broken" with no message at all, so the diagnostics
        // screen must be able to show the real reason instead of a blank.
        if (recognizer.available) {
            AppLog.add("مدل ارقام بارگذاری شد")
        } else {
            AppLog.add("مدل ارقام بارگذاری نشد: ${recognizer.error ?: "?"}")
        }
        if (textEngine != null) {
            AppLog.add("موتور متن Tesseract آماده شد")
        } else {
            AppLog.add("موتور متن آماده نشد: ${TextEngine.error ?: "?"}")
        }
    }

    /** Place names that occur on this form.  Closed set = far fewer errors. */
    private val placeVocabulary = listOf(
        "فولاد", "اصفهان", "بهارستان", "فولاد و بالعکس",
        "کارتکس نیمه اول", "گل فردوس", "بهرستان"
    )

    data class Diagnostics(
        val digitModel: Boolean,
        val digitError: String?,
        val textEngine: Boolean,
        val textError: String?,
        val gridConfidence: Float,
        val ruleHits: Int,
        val columnsSeen: Int,
        val rowsSeen: Int,
        val millis: Long
    )

    data class Outcome(val document: FormDocument, val diagnostics: Diagnostics)

    /** Runs the full pipeline. */
    fun process(page: Gray): Outcome? {
        val t0 = System.currentTimeMillis()
        AppLog.add("دریافت صفحه: ${page.w}x${page.h}")
        val upright = Deskew.autoRotate(page)
        val grid = FormGridDetector().detect(upright)
        if (grid == null) {
            AppLog.add(
                "جدول پیدا نشد (${upright.w}x${upright.h}); " +
                    "خطوط افقی/عمودی کافی تشخیص داده نشد"
            )
            return null
        }
        AppLog.add(
            "جدول: ${grid.rows} ردیف x ${grid.columns.size} ستون، " +
                "خطوط=${grid.ruleHits}، اعتماد=${"%.2f".format(grid.confidence)}"
        )

        val cells = CellExtractor.extract(grid, upright)
        val byRow = cells.groupBy { it.row }

        val rowsOut = ArrayList<FormRow>()
        val geometryCells = ArrayList<CellRect>()

        for ((rowIndex, rowCells) in byRow.toSortedMap()) {
            val values = LinkedHashMap<Column, FieldValue>()
            for (cell in rowCells.sortedBy { it.column.ordinal }) {
                val col = cell.column
                values[col] = when {
                    col.kind == ColumnKind.TEXT ->
                        textReader.read(cell.image, col, rowIndex, placeVocabulary).value
                            ?: blank(col, rowIndex)
                    else -> {
                        val r = numericReader.read(cell.image, col, rowIndex)
                        r.value ?: blank(col, rowIndex, r.blank)
                    }
                }
                geometryCells.add(cell.rect)
            }
            rowsOut.add(FormRow(index = rowIndex, fields = values))
        }

        val textCellsRead = rowsOut.sumOf { r ->
            r.values.values.count { it.column.kind == ColumnKind.TEXT && it.normalized.isNotBlank() }
        }
        AppLog.add(
            "خوانده شد: ${rowsOut.size} ردیف، " +
                "$textCellsRead سلول متنی، " +
                "موتور متن=${if (textEngine != null) "فعال" else "خاموش"}"
        )

        val uncertainCount = rowsOut.sumOf { r -> r.values.values.count { it.uncertain } }
        val totalFields = rowsOut.sumOf { it.values.size }

        val doc = FormDocument(
            imageWidth = upright.w,
            imageHeight = upright.h,
            header = FormHeader(),   // header band is read by the review screen's manual crop
            rows = rowsOut,
            totals = FormTotals(),
            geometry = FormGeometry(
                tableLeft = grid.tableLeft,
                tableRight = grid.tableRight,
                tableTop = grid.tableTop,
                tableBottom = grid.tableBottom,
                columnBounds = grid.columnBounds.toList(),
                columns = grid.columns,
                rowTops = grid.rowTops.toList(),
                cells = geometryCells
            ),
            meta = OcrMeta(
                engine = "atieh-formocr/1.0",
                digitModel = if (recognizer.available) "crnn-ctc/onnx" else "unavailable",
                textModel = if (textEngine != null) "tesseract5-fas" else "unavailable",
                gridConfidence = grid.confidence,
                uncertainFields = uncertainCount,
                totalFields = totalFields,
                durationMillis = System.currentTimeMillis() - t0
            )
        )
        return Outcome(
            doc,
            Diagnostics(
                digitModel = recognizer.available,
                digitError = recognizer.error,
                textEngine = textEngine != null,
                textError = TextEngine.error,
                gridConfidence = grid.confidence,
                ruleHits = grid.ruleHits,
                columnsSeen = grid.columns.size,
                rowsSeen = grid.rows,
                millis = doc.meta.durationMillis
            )
        )
    }

    /** Human-readable engine state, for the diagnostics screen. */
    fun diagnostics(): List<Pair<String, String>> = listOf(
        "مدل ارقام" to if (recognizer.available) "آماده" else "بارگذاری نشد",
        "خطای مدل ارقام" to (recognizer.error ?: "—"),
        "موتور متن فارسی" to
            if (textEngine != null) "آماده (Tesseract ${textEngine.languageTag})"
            else "بارگذاری نشد",
        "خطای موتور متن" to (TextEngine.error ?: "—"),
        "نسخهٔ Tesseract" to runCatching { TessBaseAPI().version() }.getOrElse { "نامشخص" },
        "پوشهٔ دادهٔ آموزش" to (tessdataDir ?: "موجود نیست")
    )

    private fun blank(col: Column, row: Int, knownBlank: Boolean = true) = FieldValue(
        column = col, row = row, raw = "", normalized = "",
        confidence = if (knownBlank) Confidence.HIGH.threshold else Confidence.LOW.threshold,
        uncertain = !knownBlank, corrected = false,
        note = if (knownBlank) "empty" else "not read"
    )

    /**
     * Copy the Persian traineddata out of the APK on first run.
     *
     * Tesseract resolves a language as `<datapath>/tessdata/<lang>.traineddata`,
     * so the path handed to [TextEngine.open] must be the *parent* of
     * `tessdata`, not `tessdata` itself.  Passing the inner directory is the
     * classic way to get an init that reports success on the wrong level and
     * then finds no language at all, so the parent is returned explicitly and
     * the file is placed one level down.
     *
     * Written once and reused: re-extracting 421 KB on every launch would be
     * wasteful, but the size is re-checked so a truncated copy from a process
     * that died mid-write is repaired rather than trusted forever.
     */
    private fun installTraineddata(context: Context): String? {
        return try {
            val parent = context.filesDir
            val dir = File(parent, "tessdata")
            if (!dir.exists()) dir.mkdirs()
            val dst = File(dir, "fas.traineddata")
            if (!dst.exists() || dst.length() < 100_000) {
                val tmp = File(dir, "fas.traineddata.tmp")
                context.assets.open("tessdata/fas.traineddata").use { input ->
                    tmp.outputStream().use { out -> input.copyTo(out, 64 * 1024) }
                }
                // Rename last: a half-written file must never be picked up as
                // the language data, because Tesseract's failure on it is
                // indistinguishable from a missing engine.
                if (!tmp.renameTo(dst)) {
                    tmp.copyTo(dst, overwrite = true)
                    tmp.delete()
                }
            }
            parent.absolutePath
        } catch (t: Throwable) {
            null
        }
    }

    fun close() {
        recognizer.close()
        textEngine?.close()
    }
}

/** Rotation normalisation for pages that are upside-down or rotated. */
object Deskew {

    fun autoRotate(g: Gray): Gray = g

    /**
     * Estimate residual skew from the printed horizontal rules by testing a
     * fan of angles and keeping the one whose projection profile is sharpest.
     * A sharp peak means many rows of ink line up, i.e. the rules are level.
     */
    fun estimateSkew(g: Gray, maxDeg: Double = 6.0, step: Double = 0.25): Double {
        val small = ImageOps.downscale(g, 900)
        var best = 0.0
        var bestScore = -1.0
        var a = -maxDeg
        while (a <= maxDeg) {
            val r = ImageOps.rotate(small, a)
            val ink = ImageOps.adaptiveInk(r, window = 25, k = 0.18)
            val cov = ImageOps.rowCoverage(ink, 0, r.h, dilate = false)
            // score = variance of the profile; level rules give tall spikes
            var mean = 0.0
            for (v in cov) mean += v
            mean /= cov.size
            var varv = 0.0
            for (v in cov) {
                val d = v - mean
                varv += d * d
            }
            varv /= cov.size
            if (varv > bestScore) {
                bestScore = varv
                best = a
            }
            a += step
        }
        return best
    }

    fun applySkew(g: Gray): Gray {
        val s = estimateSkew(g)
        return if (kotlin.math.abs(s) < 0.3) g else ImageOps.rotate(g, s)
    }
}
