package ir.atieh.formocr.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ir.atieh.formocr.ui.theme.FormOcrColors
import ir.atieh.formocr.ui.theme.FormOcrRadius
import ir.atieh.formocr.ui.theme.OverlayColors
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.RemoveRedEye
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Divider
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.sp
import ir.atieh.formocr.data.Cell
import ir.atieh.formocr.data.Record
import ir.atieh.formocr.pipeline.TableColumn
import ir.atieh.formocr.pipeline.Confidence
import ir.atieh.formocr.pipeline.Gray
import ir.atieh.formocr.pipeline.PersianText
import ir.atieh.formocr.pipeline.ScanMode
import ir.atieh.formocr.ui.theme.ReviewColors
import kotlinx.coroutines.launch

/**
 * The human-verification screen.
 *
 * This is the heart of the product: the specification requires that no
 * uncertain value is ever silently accepted, so every cell is presented with
 *
 *  * its OCR reading,
 *  * its confidence, colour-coded,
 *  * a tap target that opens an editor, and
 *  * the original image with the cell's rectangle highlighted, so the reviewer
 *    can compare against the paper rather than trusting a number.
 *
 * Corrections are written to a separate database column; the OCR output stays
 * intact and is used for accuracy reporting.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReviewScreen(
    record: Record?,
    cells: List<Cell>,
    image: Gray?,
    display: Gray? = null,
    mode: ScanMode = ScanMode.ORIGINAL,
    onMode: (ScanMode) -> Unit = {},
    onCorrect: (Cell, String?) -> Unit,
    onBack: () -> Unit,
    onExportCsv: (Uri) -> Unit,
    onExportXlsx: (Uri) -> Unit,
    onExportPdf: (Uri) -> Unit,
    /** The scanned page with an invisible text layer (see `SearchablePdf`). */
    onExportSearchablePdf: (Uri) -> Unit = {},
    /** The recognised cells as hOCR: XHTML with a box around each value. */
    onExportHocr: (Uri) -> Unit = {},
    onSharePdf: () -> Unit = {},
    onExportImage: (Uri) -> Unit = {},
    /**
     * Hands a corrected cell to the training centre as a verified sample.
     * Null when the collector is not wired (previews, tests).
     */
    onSaveSample: ((Cell, String) -> Unit)? = null,
    /** Renames the scan from the details tab; null restores the printed label. */
    onRename: (String?) -> Unit = {},
    /**
     * Stored-page pixels per decoded-page pixel.
     *
     * The cell rectangles are in the stored page's space; the viewer decodes that
     * page at a working width, so this factor is what maps one to the other.  It
     * comes from the loader (real file size vs decoded size) and is 1 for a page
     * that was not shrunk.
     */
    pageScale: Float = 1f
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var tab by remember { mutableStateOf(0) }
    var filterUncertain by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<Cell?>(null) }
    var menuOpen by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    // design/review.png: the eye on each row opens the image with that row
    // highlighted, so «مشاهده» compares the OCR values against the paper.
    var imageRow by remember(record?.id) { mutableStateOf<Int?>(null) }

    val imagePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("image/jpeg")
    ) { uri -> uri?.let { onExportImage(it) } }
    val csvPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/csv")
    ) { uri -> uri?.let { scope.launch { busy = true; onExportCsv(it); busy = false } } }
    val xlsxPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
        )
    ) { uri -> uri?.let { scope.launch { busy = true; onExportXlsx(it); busy = false } } }
    val pdfPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/pdf")
    ) { uri -> uri?.let { scope.launch { busy = true; onExportPdf(it); busy = false } } }
    val searchablePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/pdf")
    ) { uri -> uri?.let { scope.launch { busy = true; onExportSearchablePdf(it); busy = false } } }
    // hOCR is XHTML, served as text/html, and the system picker appends the
    // extension that MIME type maps to — naming the file "form_21.hocr" produced
    // "form_21.hocr.html" on a real device.  So the name carries ".html" and the
    // picker leaves it alone.
    val hocrPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/html")
    ) { uri -> uri?.let { scope.launch { busy = true; onExportHocr(it); busy = false } } }

    val columns = remember(cells) { TableColumn.order(cells.map { it.columnKey }) }
    val templatePrefs = remember { ctx.getSharedPreferences("learned_row_templates", android.content.Context.MODE_PRIVATE) }
    val templateKey = "columns:" + cells.map { it.columnKey }.distinct().sorted().joinToString(",")
    val expectedRows = templatePrefs.getInt(templateKey, if(cells.any { it.columnKey == "rownum" }) 40 else -1).takeIf { it >= 20 }
    val mappedRows = remember(cells, expectedRows) { ReviewRowMapping.build(cells, expectedRows) }
    LaunchedEffect(cells, image, pageScale) {
        val storedFirst = cells.groupBy { it.rowIndex }.toSortedMap().values.firstOrNull()
        ir.atieh.formocr.pipeline.AppLog.add("RowMapping: first stored row Y=${storedFirst?.let { CellOverlayMath.rowBand(it)?.top }}; image height=${image?.h}; UI sorted by physical Y (RTL affects columns only)")
        val firstY = storedFirst?.let { CellOverlayMath.rowBand(it)?.top }
        if(firstY != null && image != null && firstY * pageScale > image.h * .5f)
            ir.atieh.formocr.pipeline.AppLog.add("RowMapping: first stored row is near image bottom; suspect reversed identity or missing upper grid. UI uses measured Y order, never RTL reversal.")
        mappedRows.firstOrNull()?.let { ir.atieh.formocr.pipeline.AppLog.add(ReviewRowMapping.logLine(it)) }
    }
    val uncertainCount = cells.count { it.uncertain && !it.wasCorrected }
    val correctedCount = cells.count { it.wasCorrected }

    Scaffold(
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                ),
                title = {
                    Column {
                        Text(
                            record?.title ?: record?.pageLabel ?: "بازبینی فرم",
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            "ماه ${PersianText.toPersianDigits(record?.monthKey ?: "—")} • " +
                                "نامطمئن ${PersianText.toPersianDigits(uncertainCount.toString())} • " +
                                "اصلاح ${PersianText.toPersianDigits(correctedCount.toString())}",
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Default.ArrowForward, contentDescription = "بازگشت")
                    }
                },
                actions = {
                    IconButton(onClick = onSharePdf) {
                        Icon(Icons.Default.Share, contentDescription = "اشتراک‌گذاری PDF")
                    }
                    IconButton(onClick = { menuOpen = true }) {
                        Icon(Icons.Default.FileDownload, contentDescription = "خروجی")
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        DropdownMenuItem(
                            text = { Text("ذخیرهٔ عکس اسکن (JPEG)") },
                            onClick = {
                                menuOpen = false
                                imagePicker.launch("scan_${record?.id ?: 0}.jpg")
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("خروجی Excel (xlsx)") },
                            onClick = {
                                menuOpen = false
                                xlsxPicker.launch("form_${record?.id ?: 0}.xlsx")
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("خروجی CSV") },
                            onClick = {
                                menuOpen = false
                                csvPicker.launch("form_${record?.id ?: 0}.csv")
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("خروجی PDF") },
                            onClick = {
                                menuOpen = false
                                pdfPicker.launch("form_${record?.id ?: 0}.pdf")
                            }
                        )
                        // A second PDF, and a different artifact: the pages above
                        // rebuild the table and keep the scan as a thumbnail; this
                        // one *is* the scan, with the values invisible over it, so
                        // a search for «تهران» or for an amount lands on the form
                        // where it was printed.
                        DropdownMenuItem(
                            text = { Text("PDF قابل جست‌وجو (تصویر صفحه)") },
                            onClick = {
                                menuOpen = false
                                searchablePicker.launch("form_${record?.id ?: 0}_searchable.pdf")
                            }
                        )
                        // The same boxes as the searchable PDF, in the format that
                        // annotation and correction tools read: every recognised
                        // value with the rectangle it came from.
                        DropdownMenuItem(
                            text = { Text("خروجی hOCR (متن + مختصات)") },
                            onClick = {
                                menuOpen = false
                                hocrPicker.launch("form_${record?.id ?: 0}.html")
                            }
                        )
                    }
                }
            )
        },
        bottomBar = {
            Surface(
                color = MaterialTheme.colorScheme.surface,
                shadowElevation = 12.dp,
                tonalElevation = 3.dp
            ) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        // Without this the export buttons are drawn *under* the
                        // gesture bar on a full-screen phone: the 1.5.3
                        // screenshot shows «PDF / اکسل / CSV» cut in half.
                        .navigationBarsPadding()
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    // Four exports in one row on a 360dp phone leaves ~78dp each.
                    // A stacked icon + one short word fits that; a horizontal
                    // icon + «اشتراک» did not, and wrapped to "اش / تر / ا ک".
                    ExportTile("PDF", Icons.Default.PictureAsPdf, Modifier.weight(1f)) {
                        pdfPicker.launch("form_${record?.id ?: 0}.pdf")
                    }
                    ExportTile("اکسل", Icons.Default.List, Modifier.weight(1f)) {
                        xlsxPicker.launch("form_${record?.id ?: 0}.xlsx")
                    }
                    ExportTile("CSV", Icons.Default.List, Modifier.weight(1f)) {
                        csvPicker.launch("form_${record?.id ?: 0}.csv")
                    }
                    Surface(
                        modifier = Modifier
                            .weight(1.15f)
                            .height(56.dp)
                            .clip(RoundedCornerShape(20.dp))
                            .clickable(onClickLabel = "اشتراک PDF", onClick = onSharePdf),
                        shape = RoundedCornerShape(20.dp),
                        color = FormOcrColors.lime
                    ) {
                        Column(
                            Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.Center,
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Icon(
                                Icons.Default.Share,
                                contentDescription = null,
                                tint = FormOcrColors.limeInk,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                "اشتراک",
                                style = MaterialTheme.typography.labelSmall,
                                color = FormOcrColors.limeInk,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            ir.atieh.formocr.safety.SafetyPanel(record, cells)
            Text("جدول قدیمی زیر پیشنهاد OCR است؛ مقادیر نهایی و تاریخچه در بازبینی ایمن نمایش داده می‌شوند.")
            RowTemplatePanel(record, columns.map { it.key })
            if (columns.any { it.isGeneric }) {
                Surface(
                    color = MaterialTheme.colorScheme.tertiaryContainer,
                    shape = RoundedCornerShape(26.dp),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.tertiary)
                        Spacer(Modifier.width(8.dp))
                        Text("قالب اصلی شناسایی نشد؛ ستون‌ها عمومی‌اند. مرزها و مقادیر را با تصویر بررسی کنید.", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            ViewerTabBar(selected = tab, onSelect = { tab = it })

            when (tab) {
                0 -> DataTable(
                    columns = columns,
                    mappedRows = mappedRows,
                    filterUncertain = filterUncertain,
                    onToggleFilter = { filterUncertain = !filterUncertain },
                    onEdit = { editing = it },
                    onView = { row ->
                        imageRow = row
                        tab = 1
                    }
                )
                1 -> ImageCompare(
                    image = image, display = display, mode = mode, onMode = onMode,
                    cells = cells, highlightRow = imageRow, pageScale = pageScale
                )
                2 -> ConfidenceReport(cells = cells, record = record)
                else -> RecordDetails(
                    record = record,
                    cells = cells,
                    onRename = onRename
                )
            }
        }
    }

    editing?.let { cell ->
        EditDialog(
            cell = cell,
            onDismiss = { editing = null },
            onSave = { v ->
                onCorrect(cell, v)
                editing = null
            },
            onSaveSample = onSaveSample?.let { save ->
                { v ->
                    save(cell, v)
                    editing = null
                }
            }
        )
    }
}

// ------------------------------------------------------------------ table

@Composable
private fun DataTable(
    columns: List<TableColumn>,
    mappedRows: List<ReviewRowMapping.Row>,
    filterUncertain: Boolean,
    onToggleFilter: () -> Unit,
    onEdit: (Cell) -> Unit,
    onView: (Int) -> Unit
) {
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FilterChip(
                selected = filterUncertain,
                onClick = onToggleFilter,
                label = { Text("فقط نامطمئن‌ها") },
                leadingIcon = {
                    Icon(
                        Icons.Default.Warning, contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                }
            )
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    "برای اصلاح، روی هر خانه بزنید",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(4.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    LegendDot("مطمئن", ReviewColors.confident)
                    LegendDot("احتمالی", ReviewColors.probable)
                    LegendDot("نامطمئن", ReviewColors.uncertain)
                    LegendDot("اصلاح", ReviewColors.corrected)
                }
            }
        }
        Divider()

        // horizontal scroll so 11 columns stay readable on a phone
        val hScroll = rememberScrollState()
        Row(Modifier.fillMaxWidth().height(40.dp).background(MaterialTheme.colorScheme.primaryContainer)) {
            // 82dp = eye column (36) + row-number column (46), matching the rows.
            Box(
                Modifier.width(82.dp).fillMaxHeight(),
                contentAlignment = Alignment.Center
            ) { Text("ردیف", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onPrimaryContainer) }
            Row(
                Modifier.fillMaxHeight().horizontalScroll(hScroll)
            ) {
                columns.forEach { c ->
                    Box(
                        Modifier.width(colWidth(c)).fillMaxHeight().padding(horizontal = 4.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            c.labelFa,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center,
                            maxLines = 2,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                }
            }
        }
        Divider()

        val missingRows = mappedRows.count { it.sourceKey == null }
        if(missingRows > 0) Text("$missingRows ردیف از قالب تشخیص داده نشده؛ جای فیزیکی آن‌ها نامعلوم است (فقط جای‌نگهدار نمایشی)",
            modifier = Modifier.padding(8.dp), style = MaterialTheme.typography.labelSmall,
            color = ReviewColors.uncertain)
        LazyColumn(Modifier.fillMaxSize()) {
            val rows = mappedRows.filter { row ->
                !filterUncertain || row.sourceKey == null || row.cells.any { it.uncertain && !it.wasCorrected }
            }
            items(rows, key = { it.uiIndex }) { mapped ->
                val rowIdx = mapped.uiIndex
                val rowCells = mapped.cells
                val byCol = rowCells.associateBy { it.columnKey }
                Row(Modifier.fillMaxWidth().height(48.dp)) {
                    // design/review.png: eye at the row's right edge opens the
                    // image tab with this row highlighted.
                    Box(
                        Modifier.width(48.dp).fillMaxHeight(),
                        contentAlignment = Alignment.Center
                    ) {
                        // 48dp, not 32: the row is dense but the eye is a real
                        // control and a 32dp target is under the Android floor.
                        IconButton(
                            enabled = mapped.sourceKey != null && mapped.band != null,
                            onClick = {
                                ir.atieh.formocr.pipeline.AppLog.add(ReviewRowMapping.logLine(mapped))
                                mapped.sourceKey?.let(onView)
                            },
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(
                                Icons.Default.RemoveRedEye,
                                contentDescription = "مشاهدهٔ ردیف در تصویر",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                    Box(
                        Modifier.width(46.dp).fillMaxHeight(),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            PersianText.toPersianDigits("$rowIdx (grid ${mapped.gridIndex ?: "—"})"),
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                    Row(Modifier.fillMaxHeight().horizontalScroll(hScroll)) {
                        columns.forEach { c ->
                            val cell = byCol[c.key]
                            CellBox(cell = cell, width = colWidth(c), onClick = { cell?.let(onEdit) })
                        }
                    }
                }
                Divider()
            }
        }
    }
}

private fun colWidth(c: TableColumn) = when (c.kind) {
    ir.atieh.formocr.pipeline.ColumnKind.TEXT -> 132.dp
    ir.atieh.formocr.pipeline.ColumnKind.DATE -> 104.dp
    else -> 86.dp
}

@Composable
private fun CellBox(cell: Cell?, width: androidx.compose.ui.unit.Dp, onClick: () -> Unit) {
    val (fg, bg) = when {
        cell == null -> ReviewColors.blank to ReviewColors.blankBg
        cell.wasCorrected -> ReviewColors.corrected to ReviewColors.correctedBg
        cell.uncertain -> ReviewColors.uncertain to ReviewColors.uncertainBg
        cell.effectiveText.isBlank() -> ReviewColors.blank to ReviewColors.blankBg
        cell.confidence >= Confidence.HIGH.threshold -> ReviewColors.confident to ReviewColors.confidentBg
        cell.confidence >= Confidence.MEDIUM.threshold -> ReviewColors.probable to ReviewColors.probableBg
        else -> ReviewColors.uncertain to ReviewColors.uncertainBg
    }
    Box(
        Modifier
            .width(width)
            .fillMaxHeight()
            .padding(2.dp)
            .background(bg, RoundedCornerShape(6.dp))
            .border(1.dp, if (cell?.uncertain == true) fg.copy(alpha = 0.5f) else Color.Transparent, RoundedCornerShape(6.dp))
            .clickable(enabled = cell != null, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            cell?.effectiveText?.takeIf { it.isNotBlank() } ?: "—",
            color = fg,
            style = MaterialTheme.typography.bodyMedium,
            fontSize = 13.sp,
            textAlign = TextAlign.Center,
            maxLines = 2
        )
        if (cell?.wasCorrected == true) {
            Icon(
                Icons.Default.Edit, contentDescription = "اصلاح‌شده",
                tint = fg.copy(alpha = 0.6f),
                modifier = Modifier.align(Alignment.TopEnd).size(10.dp)
            )
        }
    }
}

/** A colour and what it means, for the table header. */
@Composable
private fun LegendDot(label: String, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(7.dp).background(color, RoundedCornerShape(2.dp)))
        Spacer(Modifier.width(4.dp))
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

// ------------------------------------------------------- segmented tabs

/**
 * CamScanner-style segmented control: one rounded container, three equal
 * segments, the selected one filled teal.  Replaces the Material TabRow whose
 * underline read as a text link and competed with the content.
 */
/** One export control: icon above a single short word, 56dp tall, 48dp+ wide. */
@Composable
private fun ExportTile(
    label: String,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Surface(
        modifier = modifier
            .height(56.dp)
            .clip(RoundedCornerShape(20.dp))
            .clickable(onClickLabel = "خروجی $label", onClick = onClick),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceVariant
    ) {
        Column(
            Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
            Text(
                label,
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                softWrap = false
            )
        }
    }
}

/**
 * The four tabs of the viewer: data, image, confidence, record.
 *
 * They are icons first — four text labels in Persian do not fit 360dp without
 * shrinking below the legibility floor, which is exactly how «گزارش اطمینان»
 * used to be clipped to «گزارش اطم». Each tab keeps a visible label underneath
 * the icon, a 56dp touch target, and a content description for TalkBack, and the
 * selected tab is the lime pill, so the state is not colour-only.
 */
@Composable
private fun ViewerTabBar(selected: Int, onSelect: (Int) -> Unit) {
    val tabs = listOf(
        Triple("داده", Icons.Default.List as ImageVector, "جدول داده"),
        Triple("تصویر", Icons.Default.Image as ImageVector, "تصویر صفحه"),
        Triple("اطمینان", Icons.Default.CheckCircle as ImageVector, "گزارش اطمینان"),
        Triple("جزئیات", Icons.Default.Info as ImageVector, "جزئیات اسکن")
    )
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
        shape = RoundedCornerShape(FormOcrRadius.cardSmall),
        color = MaterialTheme.colorScheme.surface,
        border = androidx.compose.foundation.BorderStroke(1.dp, FormOcrColors.hairline)
    ) {
        Row(
            Modifier.padding(5.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            tabs.forEachIndexed { index, (label, icon, description) ->
                val isSelected = index == selected
                Box(
                    Modifier
                        .weight(1f)
                        .heightIn(min = 56.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(if (isSelected) FormOcrColors.lime else Color.Transparent)
                        .clickable(onClickLabel = description) { onSelect(index) }
                        .semantics { contentDescription = description },
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            icon,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                            tint = if (isSelected) FormOcrColors.limeInk
                            else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            label,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isSelected) FormOcrColors.limeInk
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}

/**
 * Everything the scan knows about itself: what was read, by which models, and
 * what the engine warned about. It is the honest half of the result — the table
 * tab shows the values, this one shows how much to trust them.
 */
@Composable
private fun RecordDetails(
    record: ir.atieh.formocr.data.Record?,
    cells: List<ir.atieh.formocr.data.Cell>,
    onRename: (String?) -> Unit
) {
    var editing by remember { mutableStateOf(false) }
    var name by remember(record?.title) { mutableStateOf(record?.title ?: record?.pageLabel ?: "") }
    val uncertain = cells.count { it.uncertain }
    val corrected = cells.count { it.correctedText != null }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Surface(
                shape = RoundedCornerShape(FormOcrRadius.card),
                color = MaterialTheme.colorScheme.surface,
                border = androidx.compose.foundation.BorderStroke(1.dp, FormOcrColors.hairline)
            ) {
                Column(Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("نام اسکن", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                        androidx.compose.material3.TextButton(onClick = { editing = true }) { Text("تغییر نام") }
                    }
                    Text(
                        record?.title ?: "بدون نام — از دکمهٔ تغییر نام استفاده کنید",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
        if (editing) {
            item {
                Surface(
                    shape = RoundedCornerShape(FormOcrRadius.cardSmall),
                    color = MaterialTheme.colorScheme.surface
                ) {
                    Column(Modifier.padding(14.dp)) {
                        androidx.compose.material3.OutlinedTextField(
                            value = name,
                            onValueChange = { name = it },
                            singleLine = true,
                            label = { Text("نام جدید") },
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            androidx.compose.material3.TextButton(onClick = { editing = false }) { Text("انصراف") }
                            androidx.compose.material3.TextButton(onClick = {
                                onRename(name.trim().ifBlank { null })
                                editing = false
                            }) { Text("ذخیره") }
                        }
                    }
                }
            }
        }
        item {
            DetailCard(
                title = "خوانده‌شده",
                rows = listOf(
                    "ردیف‌ها" to PersianText.toPersianDigits(record?.rowCount?.toString() ?: "—"),
                    "خانه‌ها" to PersianText.toPersianDigits(cells.size.toString()),
                    "نامطمئن" to PersianText.toPersianDigits(uncertain.toString()),
                    "اصلاح‌شده" to PersianText.toPersianDigits(corrected.toString()),
                    "اطمینان شبکه" to "٪" + PersianText.toPersianDigits(
                        ((record?.gridConfidence ?: 0f) * 100).toInt().toString()
                    ),
                    "ماه" to PersianText.toPersianDigits(record?.monthKey ?: "—"),
                    "صفحه" to (record?.pageLabel ?: "—")
                )
            )
        }
        item {
            DetailCard(
                title = "مدل‌ها",
                rows = listOf("برچسب مدل" to (record?.modelTag ?: "—"))
            )
        }
        item {
            DetailCard(
                title = "یادداشت موتور",
                rows = listOf(
                    "خلاصه" to (record?.engineNotes ?: "یادداشتی ثبت نشده است.")
                ),
                wrap = true
            )
        }
        item {
            Text(
                "زمان ثبت: " + PersianText.toPersianDigits(
                    java.text.SimpleDateFormat("yyyy/MM/dd HH:mm", java.util.Locale.US)
                        .format(java.util.Date(record?.capturedAt ?: 0L))
                ),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun DetailCard(title: String, rows: List<Pair<String, String>>, wrap: Boolean = false) {
    Surface(
        shape = RoundedCornerShape(FormOcrRadius.cardSmall),
        color = MaterialTheme.colorScheme.surface,
        border = androidx.compose.foundation.BorderStroke(1.dp, FormOcrColors.hairline)
    ) {
        Column(Modifier.padding(14.dp)) {
            Text(title, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(6.dp))
            rows.forEach { (k, v) ->
                Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                    Text(
                        k,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.width(96.dp)
                    )
                    Text(
                        v,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f),
                        textAlign = TextAlign.End,
                        maxLines = if (wrap) 8 else 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun ImageCompare(
    image: Gray?,
    display: Gray?,
    mode: ScanMode,
    onMode: (ScanMode) -> Unit,
    cells: List<Cell>,
    highlightRow: Int? = null,
    pageScale: Float = 1f
) {
    if (image == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("تصویر اصلی ذخیره نشده است.")
        }
        return
    }
    // Eye action uses a persisted full-width grid band, never text bounds.
    // A chip tapped in the strip above the mode selector marks one cell and
    // takes precedence; a new row from the eye clears it.
    var chipCell by remember { mutableStateOf<Cell?>(null) }
    LaunchedEffect(highlightRow) { chipCell = null }
    val marked = remember(highlightRow, chipCell, cells) {
        chipCell?.let { listOf(it) }
            ?: if (highlightRow == null) emptyList()
            else cells.filter { it.rowIndex == highlightRow }
    }
    // The shown page is whichever mode is selected.  While the enhancement is
    // still being computed (a second or so on a mid-range phone) the original is
    // shown rather than a blank -- a blank looks like the import failed.
    val shown = display ?: image
    val shownBitmap = remember(shown) { shown.previewBitmap(1600) }

    // Page on top, controls *below* it.  The chips used to be drawn over the
    // page (`align(BottomCenter)`), which covered the last printed rows — the
    // 1.13.0 screenshot shows the caption sitting on top of row 30.
    Column(Modifier.fillMaxSize().background(OverlayColors.base)) {
      if(highlightRow != null && chipCell == null) {
          val band = CellOverlayMath.rowBand(marked)
          Text(if(band == null) "مرز فیزیکی این ردیف ثبت نشده؛ برجسته‌سازی انجام نمی‌شود" else
              "grid ${marked.firstOrNull()?.gridRowIndex ?: highlightRow} • Y=${band.top.toInt()}..${band.bottom.toInt()}",
              color = Color.White, style = MaterialTheme.typography.labelSmall)
      }
      Box(Modifier.fillMaxWidth().weight(1f)) {
        Canvas(Modifier.fillMaxSize()) {
            // The page fills the pane (contain).  One image, edge to edge of
            // what fits, instead of a postage stamp on a matte.
            val sc = minOf(size.width / shown.w, size.height / shown.h)
            val dw = shown.w * sc
            val dh = shown.h * sc
            val ox = (size.width - dw) / 2f
            val oy = (size.height - dh) / 2f
            drawImage(
                image = shownBitmap,
                srcOffset = androidx.compose.ui.unit.IntOffset.Zero,
                srcSize = androidx.compose.ui.unit.IntSize(shownBitmap.width, shownBitmap.height),
                dstOffset = androidx.compose.ui.unit.IntOffset(ox.toInt(), oy.toInt()),
                dstSize = androidx.compose.ui.unit.IntSize(dw.toInt(), dh.toInt()),
                filterQuality = androidx.compose.ui.graphics.FilterQuality.Medium
            )
            if (chipCell != null) {
                marked.forEach { drawCellOverlay(it, ox, oy, sc, pageScale) }
            } else {
                CellOverlayMath.rowBand(marked)?.let { band ->
                    val box = CellOverlayMath.project(band, pageScale, sc, ox, oy)
                    // Compose centers strokes on the path. Keep its OUTER edge
                    // inside the already-inset crop, even when zoomed far out.
                    val stroke = minOf(4f, box.right - box.left, box.bottom - box.top).coerceAtLeast(0f)
                    val path = CellOverlayMath.insideStroke(box, stroke)
                    drawRect(
                        color = OverlayColors.caution,
                        topLeft = Offset(path.left, path.top),
                        size = Size((path.right - path.left).coerceAtLeast(0f),
                            (path.bottom - path.top).coerceAtLeast(0f)),
                        style = Stroke(width = stroke)
                    )
                }
            }
        }
      }

        // ---- mode chips: a strip of its own, below the page ----
        Column(Modifier.fillMaxWidth()) {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .background(OverlayColors.scrim)
            ) {
                items(VISIBLE_MODES) { m ->
                    val selected = m == mode
                    FilterChip(
                        selected = selected,
                        onClick = { onMode(m) },
                        label = {
                            Text(
                                m.labelFa,
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 1
                            )
                        },
                        shape = RoundedCornerShape(50),
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = OverlayColors.detecting,
                            selectedLabelColor = FormOcrColors.limeInk,
                            containerColor = Color(0x2EFFFFFF),
                            labelColor = Color.White.copy(alpha = 0.91f)
                        )
                    )
                }
            }
            // caption for the selected mode, small and quiet
            Text(
                when (mode) {
                    ScanMode.ORIGINAL -> "تصویر اصلی — خواندن ارقام همیشه از همین تصویر انجام شده است"
                    ScanMode.SMART -> "اسکن هوشمند: سایه‌ها برداشته شده، حس نوشته دست‌نخورده"
                    ScanMode.MAGIC_COLOR -> "اسکن جادویی: لبه‌ها تیز و رنگ حفظ شده است"
                    ScanMode.BLACK_WHITE -> "سیاه و سفید تطبیقی؛ برای خواندن روی صفحه"
                    ScanMode.GRAYSCALE -> "خاکستری خالص، بدون هیچ پردازش افزوده"
                    ScanMode.HIGH_CONTRAST -> "کنتراست بالا؛ برای خواندن روی صفحه"
                    ScanMode.DOCUMENT -> "سفیدسازی پس‌زمینه و تیز کردن لبه‌ها"
                    ScanMode.CUSTOM -> "تنظیمات سفارشی شما"
                    ScanMode.AUTO -> "انتخاب خودکار بر اساس وضوح و نور"
                },
                color = Color(0xA6FFFFFF),
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier
                    .background(OverlayColors.scrim)
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 6.dp)
            )
            // uncertain-cell chips, scrollable above the mode strip
            val flagged = cells.filter { it.uncertain || it.wasCorrected }.take(60)
            if (flagged.isNotEmpty()) {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.background(OverlayColors.scrim)
                ) {
                    items(flagged) { c ->
                        AssistChip(
                            onClick = { chipCell = c },
                            label = {
                                Text(
                                    "r${PersianText.toPersianDigits(c.rowIndex.toString())} " +
                                        "${TableColumn.fromKey(c.columnKey).labelFa}: " +
                                        c.effectiveText.ifBlank { "—" },
                                    maxLines = 1
                                )
                            },
                            colors = AssistChipDefaults.assistChipColors(
                                containerColor = if (c.wasCorrected) ReviewColors.correctedBg else ReviewColors.uncertainBg,
                                labelColor = if (c.wasCorrected) ReviewColors.corrected else ReviewColors.uncertain
                            )
                        )
                    }
                }
            }
        }
    }
}

/**
 * The mode chips shown on the page, in the order a reviewer actually reaches
 * for them.  Five, not nine: ORIGINAL (what the OCR read), the two scans, and
 * the two monochrome clean-ups.  The rest stay available programmatically.
 */
private val VISIBLE_MODES = listOf(
    ScanMode.ORIGINAL, ScanMode.SMART, ScanMode.MAGIC_COLOR, ScanMode.BLACK_WHITE, ScanMode.GRAYSCALE
)

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawCellOverlay(
    cell: Cell, ox: Float, oy: Float, sc: Float, pageScale: Float = 1f
) {
    // Cells created before geometry was stored (v2 records) carry null rects.
    // Drawing a guessed box would be a lie the reviewer cannot detect, so the
    // old fabricated rectangle is gone; no rect, no overlay.
    val l = cell.cellLeft ?: return
    val t = cell.cellTop ?: return
    val r = cell.cellRight ?: return
    val b = cell.cellBottom ?: return
    // Rectangles are stored in the *page*'s pixel space; the pane shows the page
    // decoded at a working width.  CellOverlayMath multiplies by exactly that
    // ratio, so the box lands on the band the cell was cut from at any decode
    // width and any pane size.  Without it the box drifts further from its row
    // the further down the page it is — which is how "row 1" pointed at row 3.
    val box = CellOverlayMath.project(
        rect = CellOverlayMath.Rect(l.toFloat(), t.toFloat(), r.toFloat(), b.toFloat()),
        pageToDecoded = pageScale,
        decodedToCanvas = sc,
        originX = ox,
        originY = oy
    )
    drawRect(
        color = OverlayColors.caution,
        topLeft = Offset(box.left, box.top),
        size = Size(box.right - box.left, box.bottom - box.top),
        style = Stroke(width = 4f)
    )
}

// --------------------------------------------------------- confidence view

@Composable
private fun ConfidenceReport(cells: List<Cell>, record: Record?) {
    val total = cells.size
    val high = cells.count { it.confidence >= Confidence.HIGH.threshold && !it.uncertain }
    val medium = cells.count {
        it.confidence >= Confidence.MEDIUM.threshold && it.confidence < Confidence.HIGH.threshold
    }
    val low = total - high - medium
    val corrected = cells.count { it.wasCorrected }
    val share = if (total == 0) 0f else high.toFloat() / total

    Column(
        Modifier
            .fillMaxSize()
            .padding(16.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // The one number that matters, first and large.  A list of five counts
        // makes the reader do the arithmetic; a percentage plus the fraction it
        // came from does not.
        Surface(
            color = MaterialTheme.colorScheme.primaryContainer,
            shape = RoundedCornerShape(22.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(Modifier.padding(18.dp)) {
                Text(
                    "گزارش اطمینان",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        fa((share * 100).toInt()) + "٪",
                        style = MaterialTheme.typography.displaySmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "${fa(high)} خانه از ${fa(total)} با اطمینان بالا خوانده شد",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(bottom = 8.dp)
                    )
                }
                Spacer(Modifier.height(10.dp))
                // Hand-drawn bar rather than a progress indicator: the colour
                // has to be the theme's, and one Box is one less API to keep
                // compatible across Compose versions.
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(MaterialTheme.colorScheme.surface)
                ) {
                    Box(
                        Modifier
                            .fillMaxWidth(share.coerceIn(0f, 1f))
                            .fillMaxHeight()
                            .background(MaterialTheme.colorScheme.primary)
                    )
                }
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            StatPill("مطمئن", high, ReviewColors.confident, Modifier.weight(1f))
            StatPill("احتمالی", medium, ReviewColors.probable, Modifier.weight(1f))
            StatPill("نامطمئن", low, ReviewColors.uncertain, Modifier.weight(1f))
        }

        Surface(
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
            shape = RoundedCornerShape(FormOcrRadius.chip),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(Modifier.size(10.dp).background(ReviewColors.corrected, RoundedCornerShape(3.dp)))
                Spacer(Modifier.width(10.dp))
                Text("اصلاح‌شده توسط کاربر", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                Text(fa(corrected), style = MaterialTheme.typography.titleMedium)
            }
        }

        Surface(
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
            shape = RoundedCornerShape(FormOcrRadius.chip),
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                "این گزارش فقط می‌گوید موتور تا چه حد به خوانده‌های خودش اطمینان دارد؛ " +
                    "معیار صحت واقعی، مقایسه با دادهٔ مرجع (ground truth) است که جداگانه " +
                    "در پوشهٔ eval گزارش شده است. اعتماد بالا به‌معنای صحت صددرصدی نیست.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(16.dp)
            )
        }

        Text(
            "نکات موتور",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(top = 4.dp)
        )
        Surface(
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
            shape = RoundedCornerShape(FormOcrRadius.chip),
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                record?.engineNotes ?: "—",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(16.dp)
            )
        }
    }
}

/** Persian digits for a count; the UI never shows Latin numerals. */
private fun fa(n: Int): String = PersianText.toPersianDigits(n.toString())

/** One of the three confidence counts, as a card rather than a table row. */
@Composable
private fun StatPill(label: String, value: Int, color: Color, modifier: Modifier = Modifier) {
    Surface(
        color = color.copy(alpha = 0.14f),
        shape = RoundedCornerShape(FormOcrRadius.chip),
        modifier = modifier
    ) {
        Column(Modifier.padding(vertical = 14.dp, horizontal = 12.dp)) {
            Text(fa(value), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = color)
            Spacer(Modifier.height(2.dp))
            Text(label, style = MaterialTheme.typography.labelSmall, color = color)
        }
    }
}

// ------------------------------------------------------------------ editor

@Composable
private fun EditDialog(
    cell: Cell,
    onDismiss: () -> Unit,
    onSave: (String?) -> Unit,
    onSaveSample: ((String) -> Unit)? = null
) {
    var text by remember { mutableStateOf(cell.effectiveText) }
    val isNumeric = TableColumn.fromKey(cell.columnKey).kind !=
        ir.atieh.formocr.pipeline.ColumnKind.TEXT
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text("اصلاح ${TableColumn.fromKey(cell.columnKey).labelFa} — ردیف ${PersianText.toPersianDigits(cell.rowIndex.toString())}")
        },
        text = {
            Column {
                if (cell.rawText.isNotBlank()) {
                    Text(
                        "خواندهٔ ماشین: ${cell.rawText}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(8.dp))
                }
                if(cell.columnKey == "date") {
                    Text("سال خام: ${cell.rawYear ?: "—"} • سال پیشنهادی: ${cell.correctedYear ?: "—"}")
                    cell.suggestedDate?.let { Text("پیشنهاد: $it • اعتماد OCR: ${cell.ocrConfidence ?: cell.confidence}") }
                }
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    singleLine = true,
                    label = { Text("مقدار صحیح") },
                    keyboardOptions = KeyboardOptions(
                        keyboardType = if (isNumeric) KeyboardType.Number else KeyboardType.Text
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    "مقدار شما جدا از خواندهٔ ماشین ذخیره می‌شود و در گزارش صحت تأثیری ندارد. " +
                        "«به نمونه‌های آموزش» همین خانه را با تصویرش برای بهبود موتور ذخیره می‌کند.",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            Row {
                if (onSaveSample != null) {
                    TextButton(onClick = { onSaveSample(text) }, enabled = text.isNotBlank()) {
                        Text("به نمونه‌های آموزش")
                    }
                }
                TextButton(onClick = { onSave(text.ifBlank { null }) }) { Text("ذخیره") }
            }
        },
        dismissButton = {
            Row {
                TextButton(onClick = { onSave(null) }) { Text("پاک‌کردن اصلاح") }
                TextButton(onClick = onDismiss) { Text("انصراف") }
            }
        }
    )
}
