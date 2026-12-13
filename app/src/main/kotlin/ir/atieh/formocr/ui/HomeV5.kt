package ir.atieh.formocr.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.DocumentScanner
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.School
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ir.atieh.formocr.data.Record
import ir.atieh.formocr.pipeline.Gray
import ir.atieh.formocr.ui.theme.AppNavBar
import ir.atieh.formocr.ui.theme.BentoTile
import ir.atieh.formocr.ui.theme.FormOcrColors
import ir.atieh.formocr.ui.theme.FormOcrRadius
import ir.atieh.formocr.ui.theme.FormOcrSpacing
import ir.atieh.formocr.ui.theme.HazeBackground
import ir.atieh.formocr.ui.theme.PrimaryPill
import ir.atieh.formocr.ui.theme.navContentInset
import ir.atieh.formocr.ui.theme.statusBarInset
import ir.atieh.formocr.ui.theme.SectionRow
import ir.atieh.formocr.ui.theme.StatStrip
import ir.atieh.formocr.ui.theme.Tag
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** The four destinations of the floating nav, shared by home and the scans list. */
val MainNavItems: List<Pair<String, ImageVector>> = listOf(
    "خانه" to Icons.Default.Home,
    "اسکن‌ها" to Icons.Default.List,
    "آموزش" to Icons.Default.School,
    "تنظیمات" to Icons.Default.Settings
)

/**
 * Home, v5.
 *
 * Three rules that fixes the old screen:
 *  1. the whole page is one [LazyColumn] — the hero, the stats and the list all
 *     scroll, so a small phone or a large font never clips the last row;
 *  2. the gallery and PDF buttons are the system pickers themselves, so a tap is
 *     one tap and there is no intermediate «choose a source» page;
 *  3. the floating nav is a sibling of the list, and the list keeps
 *     [FormOcrSpacing.navInset] at the end, so nothing hides under it.
 */
@Composable
fun HomeV5(
    records: List<Record>,
    progress: AppViewModel.Progress?,
    autoProcess: Boolean,
    busy: String?,
    onOpen: (Long) -> Unit,
    onCamera: () -> Unit,
    onGallery: () -> Unit,
    onPdf: () -> Unit,
    /** Opens the Google ML Kit Document Scanner (capture only). */
    onScanner: () -> Unit = {},
    /** False when Google Play Services — and so the scanner — is not on this phone. */
    scannerAvailable: Boolean = true,
    onScans: () -> Unit,
    onTraining: () -> Unit,
    onSettings: () -> Unit,
    onError: (String) -> Unit,
    onDismissProgress: () -> Unit,
    onToggleAutoProcess: () -> Unit
) {
    val stats = remember(records) {
        val avg = if (records.isEmpty()) 0 else (records.sumOf { it.gridConfidence.toDouble() } / records.size * 100).toInt()
        val review = records.count { it.gridConfidence < 0.85f }
        Triple(records.size, avg, review)
    }

    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        HazeBackground(MaterialTheme.colorScheme.background.luminanceDark())
        val context = LocalContext.current
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(
                start = FormOcrSpacing.screen,
                end = FormOcrSpacing.screen,
                top = 10.dp + statusBarInset(),
                bottom = navContentInset()
            ),
            verticalArrangement = Arrangement.spacedBy(FormOcrSpacing.cardGap)
        ) {
            item { HomeHeader() }
            item {
                HeroCard(
                    autoProcess = autoProcess,
                    onCamera = onCamera,
                    onGallery = onGallery,
                    onPdf = onPdf,
                    onScanner = onScanner,
                    scannerAvailable = scannerAvailable,
                    onToggleAutoProcess = onToggleAutoProcess
                )
            }
            item {
                StatStrip(
                    items = listOf(
                        Triple(stats.first.toString(), "فرم ذخیره‌شده", MaterialTheme.colorScheme.primary),
                        Triple("${stats.second}٪", "اطمینان میانگین", MaterialTheme.colorScheme.primary),
                        Triple(stats.third.toString(), "نیازمند بررسی", MaterialTheme.colorScheme.tertiary)
                    )
                )
            }
            if (progress != null && !progress.finished && progress.error == null) {
                item { PipelineBanner(progress.stage, progress.index, progress.total) }
            }
            if (progress?.error != null) {
                item { ErrorBanner(progress.error, onDismissProgress) }
            }
            if (busy != null) {
                item { BusyBanner(busy) }
            }
            item {
                SectionRow(
                    title = "آخرین اسکن‌ها",
                    count = records.size.toString(),
                    action = "همه",
                    onAction = onScans
                )
            }
            if (records.isEmpty()) {
                item {
                    Surface(
                        shape = RoundedCornerShape(FormOcrRadius.card),
                        color = MaterialTheme.colorScheme.surface,
                        border = androidx.compose.foundation.BorderStroke(1.dp, FormOcrColors.hairline)
                    ) {
                        Column(Modifier.padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("هنوز اسکنی ندارید", style = MaterialTheme.typography.titleSmall)
                            Spacer(Modifier.height(4.dp))
                            Text(
                                "دوربین، گالری یا PDF — هر سه از همین صفحه و بدون صفحهٔ واسط.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
            items(records.take(4), key = { it.id }) { rec ->
                RecordRowV5(rec, onClick = { onOpen(rec.id) })
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    BentoTile(
                        modifier = Modifier.weight(1f),
                        tint = if (context.isDark()) FormOcrColors.mintDark else FormOcrColors.mint,
                        icon = Icons.Default.School,
                        label = "آموزش",
                        sub = "برچسب‌گذاری و دادهٔ آموزشی",
                        onClick = onTraining
                    )
                    BentoTile(
                        modifier = Modifier.weight(1f),
                        tint = if (context.isDark()) FormOcrColors.lilacDark else FormOcrColors.lilac,
                        icon = Icons.Default.Tune,
                        label = "تنظیمات فنی",
                        sub = "پردازش، گزارش، مدل",
                        onClick = onSettings
                    )
                }
            }
            item {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    Tag(
                        "همه‌چیز روی همین گوشی، آفلاین",
                        MaterialTheme.colorScheme.onPrimaryContainer,
                        MaterialTheme.colorScheme.primaryContainer
                    )
                }
            }
        }

        AppNavBar(
            items = MainNavItems,
            selected = 0,
            onSelect = { i ->
                when (i) {
                    1 -> onScans()
                    2 -> onTraining()
                    3 -> onSettings()
                }
            },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = FormOcrSpacing.screen, vertical = FormOcrSpacing.navMargin)
        )

    }
}

private fun android.content.Context.isDark(): Boolean =
    (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
        android.content.res.Configuration.UI_MODE_NIGHT_YES

private fun Color.luminanceDark(): Boolean =
    0.2126f * red + 0.7152f * green + 0.0722f * blue < 0.35f

@Composable
private fun HomeHeader() {
    Column(Modifier.fillMaxWidth().padding(bottom = 2.dp)) {
        val today = remember { SimpleDateFormat("EEEE d MMMM", Locale("fa")).format(Date()) }
        Text(
            today,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(2.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "فرم‌خوان آتیه",
                style = MaterialTheme.typography.headlineLarge,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Box(Modifier.size(8.dp).background(MaterialTheme.colorScheme.primary, RoundedCornerShape(50)))
            Spacer(Modifier.width(6.dp))
            Text("آفلاین", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun HeroCard(
    autoProcess: Boolean,
    onCamera: () -> Unit,
    onGallery: () -> Unit,
    onPdf: () -> Unit,
    onScanner: () -> Unit,
    scannerAvailable: Boolean,
    onToggleAutoProcess: () -> Unit
) {
    val shape = RoundedCornerShape(FormOcrRadius.hero)
    Box(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(
                Brush.linearGradient(
                    listOf(FormOcrColors.heroTop, FormOcrColors.heroBottom)
                )
            )
            .padding(20.dp)
    ) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "فرم امروز را اسکن کنید",
                    style = MaterialTheme.typography.headlineSmall,
                    color = Color.White,
                    modifier = Modifier.weight(1f)
                )
                Surface(
                    shape = RoundedCornerShape(50),
                    color = FormOcrColors.lime,
                    modifier = Modifier.clickable(onClickLabel = "حالت پردازش", onClick = onToggleAutoProcess)
                ) {
                    Text(
                        if (autoProcess) "خودکار" else "دستی",
                        style = MaterialTheme.typography.labelSmall,
                        color = FormOcrColors.limeInk,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                if (scannerAvailable) {
                    "تشخیص لبه، برش و بهبود تصویر با اسکنر گوگل — خواندن متن روی همین گوشی"
                } else {
                    "دوربین، گالری یا PDF — خواندن متن روی همین گوشی"
                },
                style = MaterialTheme.typography.bodySmall,
                color = Color(0xFFB6DCCF)
            )
            Spacer(Modifier.height(16.dp))
            if (scannerAvailable) {
                // The scanner is the primary capture path: it does the geometry
                // (edge detection, crop, perspective, enhancement) far better
                // than a bare camera frame, and the OCR pipeline then starts from
                // a straight, evenly lit page.  It performs no recognition.
                PrimaryPill(
                    text = "اسکن سند — اسکنر گوگل",
                    onClick = onScanner,
                    icon = Icons.Default.DocumentScanner,
                    height = 54.dp
                )
                Spacer(Modifier.height(10.dp))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                GlassActionColumn("دوربین", Icons.Default.CameraAlt, onCamera, Modifier.weight(1f))
                GlassActionColumn("گالری", Icons.Default.Image, onGallery, Modifier.weight(1f))
                GlassActionColumn("PDF", Icons.Default.PictureAsPdf, onPdf, Modifier.weight(1f))
            }
            if (!scannerAvailable) {
                Spacer(Modifier.height(8.dp))
                Text(
                    "اسکنر گوگل روی این گوشی در دسترس نیست (سرویس‌های Google Play). " +
                        "دوربین خود برنامه همان کار را انجام می‌دهد.",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color(0xFFB6DCCF)
                )
            }
        }
    }
}

/**
 * Icon above label, not beside it: three glass actions in one 360 dp row leaves
 * about 100 dp each, and «دوربین» next to a 20 dp icon does not fit that — it
 * ellipsised to «دور…» in the 1.13 screenshot.  Stacked, the label has the whole
 * tile width and stays whole.
 */
@Composable
private fun GlassActionColumn(label: String, icon: ImageVector, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier
            .height(64.dp)
            .clip(RoundedCornerShape(20.dp))
            .clickable(onClickLabel = label, onClick = onClick),
        shape = RoundedCornerShape(20.dp),
        color = Color(0x2BFFFFFF),
        border = androidx.compose.foundation.BorderStroke(1.dp, Color(0x33FFFFFF))
    ) {
        Column(
            Modifier.fillMaxSize().padding(horizontal = 8.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(icon, contentDescription = null, tint = Color(0xFFEAF6F2), modifier = Modifier.size(20.dp))
            Spacer(Modifier.height(4.dp))
            Text(
                label,
                style = MaterialTheme.typography.labelMedium,
                color = Color(0xFFEAF6F2),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun PipelineBanner(stage: String, index: Int, total: Int) {
    Surface(
        shape = RoundedCornerShape(FormOcrRadius.cardSmall),
        color = MaterialTheme.colorScheme.primaryContainer
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(stage, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (total > 0) {
                    Text(
                        "مرحلهٔ ${index.coerceAtLeast(1)} از $total",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun ErrorBanner(message: String, onDismiss: () -> Unit) {
    Surface(shape = RoundedCornerShape(FormOcrRadius.cardSmall), color = MaterialTheme.colorScheme.errorContainer) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.weight(1f),
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.width(8.dp))
            androidx.compose.material3.TextButton(onClick = onDismiss) {
                Text("باشه", style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

@Composable
private fun BusyBanner(text: String) {
    Surface(shape = RoundedCornerShape(FormOcrRadius.cardSmall), color = MaterialTheme.colorScheme.surfaceVariant) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
            Spacer(Modifier.width(10.dp))
            Text(text, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun RecordRowV5(rec: Record, onClick: () -> Unit) {
    val context = LocalContext.current
    val thumb by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, rec.id) {
        value = withContext(Dispatchers.IO) {
            val path = rec.imagePath ?: return@withContext null
            val file = File(File(context.filesDir, "pages"), path)
            if (!file.isFile) return@withContext null
            runCatching {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.absolutePath, bounds)
                var sample = 1
                while (bounds.outWidth / (sample * 2) >= 180 && bounds.outHeight / (sample * 2) >= 260) sample *= 2
                BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample })
                    ?.asImageBitmap()
            }.getOrNull()
        }
    }
    val when_ = remember(rec.capturedAt) {
        SimpleDateFormat("d MMM • HH:mm", Locale("fa")).format(Date(rec.capturedAt))
    }
    val confident = rec.gridConfidence >= 0.85f
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(FormOcrRadius.card))
            .clickable(onClickLabel = "باز کردن ${rec.pageLabel ?: "اسکن"}", onClick = onClick),
        shape = RoundedCornerShape(FormOcrRadius.card),
        color = MaterialTheme.colorScheme.surface,
        border = androidx.compose.foundation.BorderStroke(1.dp, FormOcrColors.hairline)
    ) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    rec.pageLabel ?: rec.account ?: "فرم بدون نام",
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    "$when_ • ${rec.rowCount} ردیف",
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
                    Tag(
                        "${(rec.gridConfidence * 100).toInt()}٪",
                        MaterialTheme.colorScheme.onSurfaceVariant,
                        MaterialTheme.colorScheme.surfaceVariant
                    )
                }
            }
            Spacer(Modifier.width(12.dp))
            Box(
                Modifier
                    .size(width = 52.dp, height = 68.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center
            ) {
                val bmp = thumb
                if (bmp != null) {
                    Image(bmp, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                } else {
                    Icon(Icons.Default.History, contentDescription = null, modifier = Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}
