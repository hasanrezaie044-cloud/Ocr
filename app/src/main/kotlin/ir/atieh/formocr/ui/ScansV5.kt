package ir.atieh.formocr.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ir.atieh.formocr.data.Record
import ir.atieh.formocr.ui.theme.AppNavBar
import ir.atieh.formocr.ui.theme.FormOcrColors
import ir.atieh.formocr.ui.theme.FormOcrRadius
import ir.atieh.formocr.ui.theme.FormOcrSpacing
import ir.atieh.formocr.ui.theme.GlassIconButton
import ir.atieh.formocr.ui.theme.HazeBackground
import ir.atieh.formocr.ui.theme.StateBlock
import ir.atieh.formocr.ui.theme.StateKind
import ir.atieh.formocr.ui.theme.navContentInset
import ir.atieh.formocr.ui.theme.statusBarInset
import ir.atieh.formocr.ui.theme.Tag
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class ScanSort(val label: String) { Newest("جدیدترین"), Oldest("قدیمی‌ترین") }

/**
 * Last scans.
 *
 * What the list must answer without opening the record: what is it (title or
 * printed label), when, how many rows, and whether it needs review. What the user
 * can do to it: open, rename, share the page, delete (with a confirmation that
 * names the record). Search covers title, OCR text, month and account; sort flips
 * between newest and oldest; the grid mode is for eyeballing page shapes.
 */
@Composable
fun ScansV5(
    records: List<Record>,
    onOpen: (Long) -> Unit,
    onDelete: (Long) -> Unit,
    onRename: (Long, String?) -> Unit,
    onShare: (Long) -> Unit,
    onHome: () -> Unit,
    onTraining: () -> Unit,
    onSettings: () -> Unit
) {
    var query by remember { mutableStateOf("") }
    var sort by remember { mutableStateOf(ScanSort.Newest) }
    var grid by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<Record?>(null) }
    var deleting by remember { mutableStateOf<Record?>(null) }

    val shown = remember(records, query, sort) {
        val q = query.trim()
        val filtered = if (q.isBlank()) records else records.filter { rec ->
            listOfNotNull(rec.title, rec.pageLabel, rec.account, rec.monthKey, rec.engineNotes)
                .any { it.contains(q, ignoreCase = true) }
        }
        if (sort == ScanSort.Newest) filtered.sortedByDescending { it.capturedAt }
        else filtered.sortedBy { it.capturedAt }
    }

    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        HazeBackground(false)
        Column(Modifier.fillMaxSize()) {
            // ---- header
            Row(
                Modifier.fillMaxWidth().padding(
                    start = FormOcrSpacing.screen,
                    end = FormOcrSpacing.screen,
                    top = 12.dp + statusBarInset()
                ),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text("آخرین اسکن‌ها", style = MaterialTheme.typography.headlineMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        "${records.size} فرم • ${records.count { it.gridConfidence < 0.85f }} نیازمند بررسی",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1
                    )
                }
                GlassIconButton(
                    icon = if (grid) Icons.Default.List else Icons.Default.GridView,
                    contentDescription = if (grid) "نمای فهرست" else "نمای شبکه",
                    onClick = { grid = !grid }
                )
            }
            Spacer(Modifier.height(12.dp))

            // ---- search + sort
            Row(
                Modifier.fillMaxWidth().padding(horizontal = FormOcrSpacing.screen),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                    shape = RoundedCornerShape(50),
                    textStyle = MaterialTheme.typography.bodyMedium,
                    placeholder = { Text("جست‌وجو در نام، متن و ماه", style = MaterialTheme.typography.bodySmall) },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(20.dp)) },
                    trailingIcon = {
                        if (query.isNotEmpty()) {
                            IconButton(onClick = { query = "" }) {
                                Icon(Icons.Default.Close, contentDescription = "پاک کردن جست‌وجو", modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                )
                Surface(
                    shape = RoundedCornerShape(50),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.clickable {
                        sort = if (sort == ScanSort.Newest) ScanSort.Oldest else ScanSort.Newest
                    }
                ) {
                    Text(
                        sort.label,
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        maxLines = 1
                    )
                }
            }
            Spacer(Modifier.height(10.dp))

            when {
                records.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    StateBlock(
                        kind = StateKind.Empty,
                        title = "هنوز اسکنی ندارید",
                        body = "از خانه یک فرم را با دوربین، گالری یا PDF وارد کنید؛ همین‌جا فهرست می‌شود.",
                        actionLabel = "رفتن به خانه",
                        onAction = onHome
                    )
                }
                shown.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    StateBlock(
                        kind = StateKind.Empty,
                        title = "چیزی پیدا نشد",
                        body = "عبارت دیگری را امتحان کنید یا جست‌وجو را پاک کنید.",
                        actionLabel = "پاک کردن جست‌وجو",
                        onAction = { query = "" }
                    )
                }
                grid -> LazyVerticalGrid(
                    columns = GridCells.Fixed(2),
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = FormOcrSpacing.screen,
                        end = FormOcrSpacing.screen,
                        bottom = navContentInset()
                    ),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    items(shown, key = { it.id }) { rec ->
                        GridCard(
                            rec = rec,
                            onOpen = { onOpen(rec.id) },
                            onRename = { renaming = rec },
                            onShare = { onShare(rec.id) },
                            onDelete = { deleting = rec }
                        )
                    }
                }
                else -> LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = FormOcrSpacing.screen,
                        end = FormOcrSpacing.screen,
                        bottom = navContentInset()
                    ),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(shown, key = { it.id }) { rec ->
                        ListCard(
                            rec = rec,
                            onOpen = { onOpen(rec.id) },
                            onRename = { renaming = rec },
                            onShare = { onShare(rec.id) },
                            onDelete = { deleting = rec }
                        )
                    }
                }
            }
        }

        AppNavBar(
            items = MainNavItems,
            selected = 1,
            onSelect = { i ->
                when (i) {
                    0 -> onHome()
                    2 -> onTraining()
                    3 -> onSettings()
                }
            },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = FormOcrSpacing.screen, vertical = FormOcrSpacing.navMargin)
        )
    }

    renaming?.let { rec ->
        RenameDialog(
            initial = rec.title ?: rec.pageLabel ?: "",
            onDismiss = { renaming = null },
            onConfirm = { name ->
                onRename(rec.id, name.ifBlank { null })
                renaming = null
            }
        )
    }

    deleting?.let { rec ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("حذف این اسکن؟") },
            text = {
                Text(
                    (rec.title ?: rec.pageLabel ?: "این فرم") +
                        " برای همیشه حذف می‌شود؛ تصویر و خانه‌های خوانده‌شده هم پاک می‌شوند."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    onDelete(rec.id)
                    deleting = null
                }) { Text("حذف", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("انصراف") } }
        )
    }
}

@Composable
private fun RenameDialog(initial: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var value by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("تغییر نام اسکن") },
        text = {
            Column {
                Text(
                    "این نام در فهرست و در خروجی‌ها استفاده می‌شود؛ متن خوانده‌شده دست‌نخورده می‌ماند.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = value,
                    onValueChange = { value = it },
                    singleLine = true,
                    label = { Text("نام") }
                )
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(value) }) { Text("ذخیره") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("انصراف") } }
    )
}

@Composable
private fun ScanMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    onOpen: () -> Unit,
    onRename: () -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit
) {
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        DropdownMenuItem(
            text = { Text("باز کردن") },
            leadingIcon = { Icon(Icons.Default.List, contentDescription = null) },
            onClick = { onDismiss(); onOpen() }
        )
        DropdownMenuItem(
            text = { Text("تغییر نام") },
            leadingIcon = { Icon(Icons.Default.Edit, contentDescription = null) },
            onClick = { onDismiss(); onRename() }
        )
        DropdownMenuItem(
            text = { Text("اشتراک تصویر") },
            leadingIcon = { Icon(Icons.Default.Share, contentDescription = null) },
            onClick = { onDismiss(); onShare() }
        )
        DropdownMenuItem(
            text = { Text("حذف") },
            leadingIcon = { Icon(Icons.Default.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
            onClick = { onDismiss(); onDelete() }
        )
    }
}

@Composable
private fun ListCard(
    rec: Record,
    onOpen: () -> Unit,
    onRename: () -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit
) {
    var menu by remember { mutableStateOf(false) }
    val confident = rec.gridConfidence >= 0.85f
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(FormOcrRadius.card))
            .clickable(onClickLabel = "باز کردن", onClick = onOpen),
        shape = RoundedCornerShape(FormOcrRadius.card),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, FormOcrColors.hairline)
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    rec.title ?: rec.pageLabel ?: rec.account ?: "فرم بدون نام",
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    "${stamp(rec.capturedAt)} • ${rec.rowCount} ردیف",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Tag(
                        if (confident) "تأیید شده" else "نیازمند بررسی",
                        if (confident) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.tertiary,
                        if (confident) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.tertiaryContainer
                    )
                    Tag("${(rec.gridConfidence * 100).toInt()}٪", MaterialTheme.colorScheme.onSurfaceVariant, MaterialTheme.colorScheme.surfaceVariant)
                }
            }
            Spacer(Modifier.width(10.dp))
            Thumb(rec, Modifier.size(width = 56.dp, height = 72.dp))
            Box {
                IconButton(onClick = { menu = true }) {
                    Icon(Icons.Default.MoreVert, contentDescription = "گزینه‌های بیشتر")
                }
                ScanMenu(menu, { menu = false }, onOpen, onRename, onShare, onDelete)
            }
        }
    }
}

@Composable
private fun GridCard(
    rec: Record,
    onOpen: () -> Unit,
    onRename: () -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit
) {
    var menu by remember { mutableStateOf(false) }
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(FormOcrRadius.cardSmall))
            .clickable(onClickLabel = "باز کردن", onClick = onOpen),
        shape = RoundedCornerShape(FormOcrRadius.cardSmall),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, FormOcrColors.hairline)
    ) {
        Column(Modifier.padding(10.dp)) {
            Box(Modifier.fillMaxWidth().aspectRatio(0.78f).clip(RoundedCornerShape(18.dp))) {
                Thumb(rec, Modifier.fillMaxSize())
                Box(Modifier.align(Alignment.TopStart)) {
                    IconButton(onClick = { menu = true }) {
                        Icon(Icons.Default.MoreVert, contentDescription = "گزینه‌های بیشتر", tint = Color.White)
                    }
                    ScanMenu(menu, { menu = false }, onOpen, onRename, onShare, onDelete)
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                rec.title ?: rec.pageLabel ?: "فرم بدون نام",
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                stamp(rec.capturedAt),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun Thumb(rec: Record, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val bmp by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, rec.id) {
        value = withContext(Dispatchers.IO) {
            val path = rec.imagePath ?: return@withContext null
            val file = File(File(context.filesDir, "pages"), path)
            if (!file.isFile) return@withContext null
            runCatching {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.absolutePath, bounds)
                var sample = 1
                while (bounds.outWidth / (sample * 2) >= 200 && bounds.outHeight / (sample * 2) >= 280) sample *= 2
                BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample })
                    ?.asImageBitmap()
            }.getOrNull()
        }
    }
    Box(
        modifier.clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center
    ) {
        val image = bmp
        if (image != null) {
            Image(image, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        } else {
            Icon(
                Icons.Default.History,
                contentDescription = null,
                modifier = Modifier.size(22.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

private fun stamp(millis: Long): String =
    SimpleDateFormat("d MMM yyyy • HH:mm", Locale("fa")).format(Date(millis))
