package ir.atieh.formocr.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.background
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import ir.atieh.formocr.data.Record
import ir.atieh.formocr.pipeline.PersianText
import ir.atieh.formocr.ui.theme.ReviewColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The list of scanned forms.
 *
 * Deliberately a dense list, not a gallery: the user is checking month totals,
 * so the month, page and number of uncertain cells are the important columns.
 * Every uncertain count is clickable-through to the review screen where the
 * flagged cells are filtered to the top.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    records: List<Record>,
    progress: AppViewModel.Progress?,
    onOpen: (Long) -> Unit,
    onCamera: () -> Unit,
    onImport: () -> Unit,
    onSettings: () -> Unit,
    onDelete: (Long) -> Unit,
    onSearch: suspend (String) -> List<Record>,
    onDismissProgress: () -> Unit
) {
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<Record>?>(null) }
    var confirmDelete by remember { mutableStateOf<Record?>(null) }
    val scope = rememberCoroutineScope()

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("فرم‌خوان آتیه", style = MaterialTheme.typography.titleLarge)
                        Text(
                            "اسکن و خواندن صورت‌حساب رانندگان",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                actions = {
                    IconButton(onClick = onSettings) {
                        Icon(Icons.Default.Settings, contentDescription = "تنظیمات")
                    }
                }
            )
        }
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            OutlinedTextField(
                value = query,
                onValueChange = { q ->
                    query = q
                    scope.launch { results = if (q.isBlank()) null else onSearch(q) }
                },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                label = { Text("جست‌وجو در مقصد، مبداء، ماه، شماره صفحه") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                singleLine = true,
                shape = RoundedCornerShape(16.dp)
            )

            // ---- hero: the primary verb, front and centre, CamScanner-style.
            HeroScanCard(onCamera = onCamera, onImport = onImport)

            if (progress != null && !progress.finished) {
                ProcessingBanner(progress)
            }
            if (progress?.error != null) {
                ErrorBanner(progress.error!!) { onDismissProgress() }
            }

            val list = results ?: records
            if (results == null && records.isNotEmpty()) {
                Text(
                    "اسکن‌های اخیر",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 2.dp)
                )
            }
            if (list.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        "هنوز فرمی اسکن نشده است.\nبرای شروع یک عکس بگیرید یا از گالری انتخاب کنید.",
                        textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 96.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(list, key = { it.id }) { rec ->
                        RecordCard(
                            rec = rec,
                            onClick = { onOpen(rec.id) },
                            onDelete = { confirmDelete = rec }
                        )
                    }
                }
            }
        }
    }

    confirmDelete?.let { rec ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("حذف فرم؟") },
            text = {
                Text("فرم «${rec.pageLabel ?: "بدون شماره"}» و همهٔ مقادیر استخراج‌شده و اصلاحات آن حذف می‌شود. این کار برگشت‌پذیر نیست.")
            },
            confirmButton = {
                TextButton(onClick = {
                    onDelete(rec.id)
                    confirmDelete = null
                    results = results?.filterNot { it.id == rec.id }
                }) { Text("حذف", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = null }) { Text("انصراف") }
            }
        )
    }
}

@Composable
private fun RecordCard(rec: Record, onClick: () -> Unit, onDelete: () -> Unit) {
    val uncertain = System.currentTimeMillis() > 0 && (rec.engineNotes?.contains("نامطمئن:") == true)
    Card(onClick = onClick, colors = CardDefaults.cardColors()) {
        Row(
            Modifier.fillMaxWidth().padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    rec.pageLabel ?: "فرم بدون شماره",
                    style = MaterialTheme.typography.titleMedium
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    "ماه ${PersianText.toPersianDigits(rec.monthKey ?: "—")} • " +
                        "${PersianText.toPersianDigits(rec.rowCount.toString())} ردیف • " +
                        fmt(rec.capturedAt),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (!rec.engineNotes.isNullOrBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        rec.engineNotes!!,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            IconButton(onClick = onDelete) {
                Icon(
                    Icons.Default.Delete, contentDescription = "حذف",
                    tint = MaterialTheme.colorScheme.error
                )
            }
        }
    }
}

@Composable
private fun ProcessingBanner(p: AppViewModel.Progress) {
    Card(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
    ) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(12.dp))
                Text(p.stage, style = MaterialTheme.typography.titleMedium)
            }
            Spacer(Modifier.height(8.dp))
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun ErrorBanner(message: String, onDismiss: () -> Unit) {
    Card(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        colors = CardDefaults.cardColors(containerColor = ReviewColors.uncertainBg)
    ) {
        Column(Modifier.padding(14.dp)) {
            Text("پردازش انجام نشد", style = MaterialTheme.typography.titleMedium, color = ReviewColors.uncertain)
            Spacer(Modifier.height(4.dp))
            Text(message, style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(6.dp))
            AssistChip(
                onClick = onDismiss,
                label = { Text("بستن") },
                colors = AssistChipDefaults.assistChipColors()
            )
        }
    }
}

private fun fmt(millis: Long): String =
    SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.US).format(Date(millis))
