package ir.atieh.formocr.ui

import ir.atieh.formocr.ui.theme.FormOcrColors
import ir.atieh.formocr.ui.theme.FormOcrSpacing
import ir.atieh.formocr.ui.theme.OverlayColors
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Crop
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RotateRight
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CancellationException
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.Image
import ir.atieh.formocr.pipeline.Gray
import ir.atieh.formocr.pipeline.ScanMode
import ir.atieh.formocr.pipeline.ScanPipeline
import ir.atieh.formocr.pipeline.PersianText

/** The modes offered for a scanned page, in CamScanner's order. */
private val REVIEW_MODES = listOf(
    ScanMode.ORIGINAL,
    ScanMode.SMART,
    ScanMode.MAGIC_COLOR,
    ScanMode.GRAYSCALE,
    ScanMode.BLACK_WHITE
)

/**
 * The CamScanner-style review step: what was captured, corrected, and *what
 * will be read*.
 *
 * Two things make this screen worth its existence:
 *
 *  * it shows the **actual pipeline output** — the rectified, illumination
 *    corrected page — not a preview of the raw frame with a rectangle drawn on
 *    it.  If the page outline was not found, the screen says so in words and
 *    offers the corner editor before anything reaches OCR;
 *  * it is the only place a page is accepted.  Nothing is recognised, stored or
 *    exported until «تأیید و پردازش» is pressed, so a mis-framed shot costs a
 *    tap instead of a wrong document.
 */
@Composable
fun ScanReviewScreen(
    scan: ScanPipeline.Result?,
    display: Gray?,
    mode: ScanMode,
    rotation: Int,
    scanning: String?,
    sessionCount: Int,
    onMode: (ScanMode) -> Unit,
    onRotate: () -> Unit,
    onCrop: () -> Unit,
    onRetake: () -> Unit,
    onConfirm: () -> Unit,
    onAddPage: () -> Unit,
    onSessionPdf: () -> Unit,
    onBack: () -> Unit,
    confirming: Boolean,
    error: String? = null,
    /**
     * Releases a scan that outlived its welcome.  Optional so the screen can be
     * previewed without a view model; when present the "still working" state
     * always has a way out and never needs the app to be closed.
     */
    onEngineFrame: (ir.atieh.formocr.pipeline.EngineInputFrame) -> Unit = {},
    onCancelScan: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val saveScope = rememberCoroutineScope()
    var savingScan by remember { mutableStateOf(false) }
    var saveMessage by remember { mutableStateOf("") }
    fun saveScanImage() {
        val snapshot = display ?: return
        if (savingScan) return
        savingScan = true
        saveScope.launch {
            try {
                withContext(Dispatchers.IO) { savePreviewToGallery(context, snapshot) }
                saveMessage = "تصویر اسکن در گالری ذخیره شد؛ بدون اجرای OCR"
            } catch (cancel: CancellationException) { throw cancel
            } catch (_: Exception) { saveMessage = "ذخیرهٔ اسکن ناموفق بود؛ فضای خالی و مجوز را بررسی کنید"
            } finally { savingScan = false }
        }
    }
    val savePermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) saveScanImage() else saveMessage = "برای ذخیرهٔ اسکن اجازهٔ حافظه لازم است"
    }
    var showEngineFrame by remember(scan,rotation) { mutableStateOf(false) }
    if (showEngineFrame && scan != null && !confirming && scanning == null) {
        EngineInputFrameDialog(scan.rectified,rotation,{showEngineFrame=false}) { plan ->
            showEngineFrame=false
            onEngineFrame(plan)
        }
    }
    Box(Modifier.fillMaxSize().background(OverlayColors.base)) {
        when {
            scanning != null -> {
                Column(
                    Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    CircularProgressIndicator(color = OverlayColors.detecting)
                    Spacer(Modifier.height(16.dp))
                    Text(scanning, color = Color.White, textAlign = TextAlign.Center)
                    if (onCancelScan != null) {
                        Spacer(Modifier.height(20.dp))
                        TextButton(onClick = onCancelScan) {
                            Text("لغو و بازگشت", color = OverlayColors.detecting)
                        }
                    }
                }
            }
            scan == null -> {
                Column(
                    Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Text("صفحه‌ای برای بازبینی نیست", color = Color.White)
                    Spacer(Modifier.height(12.dp))
                    OutlinedButton(onClick = onBack) { Text("بازگشت") }
                }
            }
            else -> {
                val bitmap = remember(display) { display?.previewBitmap(1800) }
                Column(Modifier.fillMaxSize()) {
                    // ---------------- top bar ----------------
                    Row(
                        Modifier.fillMaxWidth().statusBarsPadding().padding(4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = onBack, enabled = !confirming) {
                            Icon(Icons.Default.ArrowForward, contentDescription = "بازگشت", tint = Color.White)
                        }
                        Text(
                            "بازبینی اسکن",
                            color = Color.White,
                            textAlign = TextAlign.Center,
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.weight(1f)
                        )
                        if (sessionCount > 0) {
                            IconButton(onClick = onSessionPdf, enabled = !confirming) {
                                Icon(
                                    Icons.Default.PictureAsPdf,
                                    contentDescription = "PDF صفحه‌ها",
                                    tint = OverlayColors.detecting
                                )
                            }
                        } else {
                            Spacer(Modifier.size(48.dp))
                        }
                    }

                    // ---------------- the page -----------------
                    Box(
                        Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp)
                    ) {
                        if (bitmap != null) {
                            Image(
                                bitmap = bitmap,
                                contentDescription = "صفحهٔ اصلاح‌شده",
                                contentScale = ContentScale.Fit,
                                modifier = Modifier.fillMaxSize().padding(4.dp)
                            )
                        } else {
                            CircularProgressIndicator(
                                color = OverlayColors.detecting,
                                modifier = Modifier.align(Alignment.Center)
                            )
                        }
                        // Page outline, drawn from the actual quad so a corner
                        // the pipeline got wrong is visible before it is read.
                        DetailChip(
                            text = "کادر موتور • " + scan.quadSource.labelFa +
                                " • ${PersianText.toPersianDigits(scan.rectified.w.toString())}×" +
                                PersianText.toPersianDigits(scan.rectified.h.toString()),
                            modifier = Modifier.align(Alignment.TopEnd).padding(4.dp).clickable(enabled = !confirming) { showEngineFrame=true }
                        )
                        if (rotation != 0) {
                            DetailChip(
                                text = "چرخش ${PersianText.toPersianDigits(rotation.toString())}°",
                                modifier = Modifier.align(Alignment.BottomEnd).padding(4.dp)
                            )
                        }
                    }

                    TextButton(onClick={showEngineFrame=true},enabled=!confirming,
                        modifier=Modifier.fillMaxWidth()) {
                        Text("تنظیم کادر و اندازهٔ ورودی موتور • خودکار / دستی",color=OverlayColors.detecting)
                    }
                    // ---------------- failure banner -------------
                    if (error != null) {
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 4.dp)
                                .background(OverlayColors.danger.copy(alpha = 0.20f), RoundedCornerShape(18.dp))
                                .padding(10.dp)
                        ) {
                            Text(error, color = OverlayColors.danger, style = MaterialTheme.typography.bodySmall)
                            Text(
                                "می‌توانید گوشه‌ها را تنظیم کنید و دوباره پردازش را بزنید، یا صفحه را دوباره بگیرید.",
                                color = OverlayColors.danger,
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                    }

                    // ---------------- warnings -----------------
                    val warnings = buildList {
                        if (scan.quad == null) {
                            add("کادر برگه پیدا نشد؛ پیش از خواندن، گوشه‌های کاغذ را تنظیم کنید.")
                        }
                        if (scan.clipped) {
                            add("لبهٔ برگه از کادر بیرون زده و بخشی از آن ثبت نشده است.")
                        }
                        scan.notes.filter {
                            it.startsWith("تصویر تار") || it.startsWith("نور کم") ||
                                it.startsWith("بازتاب") || it.startsWith("سایه") ||
                                // A page this small cannot carry the handwriting:
                                // saying so before the OCR runs is the difference
                                // between "the app read nothing" and "this picture
                                // was too small to read".
                                it.startsWith("تصویر کوچک") ||
                                it.startsWith("لبهٔ برگه") ||
                                it.startsWith("کادر برگه پیدا نشد")
                        }.forEach { add(it) }
                    }
                    if (warnings.isNotEmpty()) {
                        // Capped and scrollable: five warnings used to push the
                        // review buttons below the screen edge on a 640dp-tall
                        // phone, which read as "the button disappeared".
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .heightIn(max = 118.dp)
                                .verticalScroll(rememberScrollState())
                                .padding(horizontal = 16.dp, vertical = 4.dp)
                                .background(OverlayColors.caution.copy(alpha = 0.20f), RoundedCornerShape(18.dp))
                                .padding(10.dp)
                        ) {
                            for (w in warnings) {
                                Text(
                                    "• $w",
                                    color = OverlayColors.caution,
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                        }
                    }

                    TextButton(enabled = !confirming && !savingScan && display != null && !scan.captureRequiresReview, onClick = {
                        if (Build.VERSION.SDK_INT < 29 && androidx.core.content.ContextCompat.checkSelfPermission(context,
                            android.Manifest.permission.WRITE_EXTERNAL_STORAGE) != android.content.pm.PackageManager.PERMISSION_GRANTED)
                            savePermission.launch(android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
                        else saveScanImage()
                    }) { Text(if (savingScan) "در حال ذخیرهٔ اسکن…" else "ذخیرهٔ اسکن بدون OCR", color = OverlayColors.detecting) }
                    if (saveMessage.isNotEmpty()) Text(saveMessage, color = Color.White, style = MaterialTheme.typography.labelSmall)
                    // ---------------- mode chips ---------------
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        for (m in REVIEW_MODES) {
                            val selected = m == mode
                            Box(
                                Modifier
                                    .clip(RoundedCornerShape(18.dp))
                                    .background(
                                        if (selected) OverlayColors.detecting else Color(0x22FFFFFF)
                                    )
                                    .clickable(enabled = !confirming) { onMode(m) }
                                    .padding(horizontal = 14.dp, vertical = 8.dp)
                            ) {
                                Text(
                                    m.labelFa,
                                    color = if (selected) OverlayColors.base else Color.White,
                                    style = MaterialTheme.typography.labelLarge
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(8.dp))

                    // ---------------- tools + primary action ---
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            .padding(horizontal = 16.dp, vertical = 8.dp)
                    ) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            ToolButton("گوشه‌ها", Icons.Default.Crop, onClick = onCrop, enabled = !confirming)
                            ToolButton("چرخش", Icons.Default.RotateRight, onClick = onRotate, enabled = !confirming)
                            ToolButton("عکس مجدد", Icons.Default.PhotoCamera, onClick = onRetake, enabled = !confirming)
                            ToolButton(
                                "صفحهٔ بعد",
                                Icons.Default.Refresh,
                                onClick = onAddPage,
                                enabled = !confirming
                            )
                        }
                        Spacer(Modifier.height(10.dp))
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (sessionCount > 0) {
                                Text(
                                    "صفحه‌های پذیرفته‌شده: ${PersianText.toPersianDigits(sessionCount.toString())}",
                                    color = Color(0xCCFFFFFF),
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                            Spacer(Modifier.weight(1f))
                            Button(
                                onClick = if (scan?.captureRequiresReview == true) onCrop else onConfirm,
                                enabled = !confirming,
                                modifier = Modifier.height(FormOcrSpacing.rowMinHeight),
                                shape = RoundedCornerShape(50),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = FormOcrColors.lime,
                                    contentColor = FormOcrColors.limeInk,
                                    disabledContainerColor = FormOcrColors.lime.copy(alpha = 0.45f),
                                    disabledContentColor = FormOcrColors.limeInk.copy(alpha = 0.7f)
                                )
                            ) {
                                if (confirming) {
                                    CircularProgressIndicator(
                                        Modifier.size(18.dp),
                                        strokeWidth = 2.dp,
                                        color = FormOcrColors.limeInk
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text("در حال خواندن…", color = FormOcrColors.limeInk)
                                } else {
                                    Text(
                                        "تأیید و پردازش",
                                        style = MaterialTheme.typography.titleMedium,
                                        color = FormOcrColors.limeInk
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Icon(Icons.Default.Check, contentDescription = null, tint = FormOcrColors.limeInk)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ToolButton(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit,
    enabled: Boolean
) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(50),
        border = BorderStroke(1.dp, OverlayColors.detecting.copy(alpha = 0.34f)),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
        modifier = Modifier.height(48.dp)
    ) {
        Icon(icon, contentDescription = null, tint = OverlayColors.detecting, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text(label, style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
private fun DetailChip(text: String, modifier: Modifier = Modifier) {
    Box(
        modifier
            .background(Color(0xAA000000), RoundedCornerShape(10.dp))
            .padding(horizontal = 8.dp, vertical = 4.dp)
    ) {
        Text(text, color = Color(0xCCFFFFFF), style = MaterialTheme.typography.labelSmall)
    }
}
