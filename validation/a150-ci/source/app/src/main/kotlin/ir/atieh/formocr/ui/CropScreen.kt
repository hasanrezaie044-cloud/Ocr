package ir.atieh.formocr.ui

import ir.atieh.formocr.ui.theme.OverlayColors
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.BorderStroke
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import ir.atieh.formocr.pipeline.AppLog
import ir.atieh.formocr.pipeline.DocumentDetector
import ir.atieh.formocr.pipeline.Gray

/**
 * The CamScanner-style confirmation step between the shutter and OCR.
 *
 * The captured frame is shown with the detected page outline; the four corners
 * can be pulled before anything is recognised.  One primary action —
 * «اسکن و خواندن» — runs the rest of the pipeline; the secondary action goes
 * back to the camera.  Nothing is processed until the user confirms here.
 */
@Composable
fun CropScreen(
    image: Gray?,
    onConfirm: (DocumentDetector.Quad?) -> Unit,
    onRetake: () -> Unit,
    initialQuad: DocumentDetector.Quad? = null
) {
    var confirming by remember(image) { mutableStateOf(false) }
    // Corner positions in image coordinates.  TL TR BR BL, like DocumentDetector.Quad.
    var corners by remember(image) { mutableStateOf<List<Offset>?>(null) }
    // The untouched auto-detection, so a bad drag is one tap away from undo.
    var autoCorners by remember(image) { mutableStateOf<List<Offset>?>(null) }
    // Per-corner edge support from the detector: which handles are guesses.
    var confidence by remember(image) { mutableStateOf(List(4) { 0.5f }) }
    // Where the finger is while dragging, in view pixels, for the magnifier.
    var dragPoint by remember(image) { mutableStateOf<Offset?>(null) }
    var detected by remember(image) { mutableStateOf(false) }
    var invalidCrop by remember(image) { mutableStateOf(false) }

    LaunchedEffect(image, initialQuad) {
        val img = image ?: return@LaunchedEffect
        // Auto-detect is best-effort here; a failure must not kill the screen.
        val located = if (initialQuad != null) null else withContext(Dispatchers.Default) {
            runCatching { DocumentDetector.locate(img) }
                .getOrElse { t ->
                    ir.atieh.formocr.pipeline.CrashLog.record("تشخیص خودکار کادر در صفحهٔ برش ناموفق", t)
                    null
                }
        }
        val quad = initialQuad ?: located?.quad
        confidence = located?.cornerConfidence
            ?.takeIf { it.size == 4 } ?: List(4) { 0.5f }
        if (quad != null) {
            corners = listOf(
                Offset(quad.x[0], quad.y[0]),
                Offset(quad.x[1], quad.y[1]),
                Offset(quad.x[2], quad.y[2]),
                Offset(quad.x[3], quad.y[3])
            )
            detected = true
            val weak = confidence.count { it < WEAK_CORNER }
            AppLog.add(
                if (weak == 0) "برش: کادر خودکار پیدا شد"
                else "برش: کادر پیدا شد؛ $weak گوشه نامطمئن است"
            )
        } else {
            // No page outline: offer the full frame with a small margin; the
            // user can still pull the corners manually.
            val mx = img.w * 0.03f
            val my = img.h * 0.03f
            corners = listOf(
                Offset(mx, my),
                Offset(img.w - mx, my),
                Offset(img.w - mx, img.h - my),
                Offset(mx, img.h - my)
            )
            detected = false
            confidence = List(4) { 0f }
            AppLog.add("برش: کادر خودکار پیدا نشد؛ کادر کامل نشان داده شد")
        }
        autoCorners = corners
    }

    // Viewport geometry shared by the painter and the drag handler.  Plain
    // mutable holder, not snapshot state: writing snapshot state from the draw
    // phase schedules a recomposition, which can ping-pong forever.
    val viewSize = remember { ViewSize() }
    val img = image
    if (img == null) {
        Box(
            Modifier.fillMaxSize().background(OverlayColors.base),
            contentAlignment = Alignment.Center
        ) {
            Text("عکسی برای برش نیست", color = Color.White)
        }
        return
    }
    val preview = remember(img) { img.previewBitmap(1600) }

    Box(Modifier.fillMaxSize().background(OverlayColors.base)) {
        Canvas(
            Modifier
                .fillMaxSize()
                .onSizeChanged { viewSize.w = it.width.toFloat(); viewSize.h = it.height.toFloat() }
                .pointerInput(img) {
                    var draggedCorner: Int? = null
                    detectDragGestures(
                        onDragStart = { start ->
                            val scale = minOf(viewSize.w / img.w, viewSize.h / img.h)
                            val offX = (viewSize.w - img.w * scale) / 2f
                            val offY = (viewSize.h - img.h * scale) / 2f
                            val touch = Offset((start.x - offX) / scale, (start.y - offY) / scale)
                            val nearest = corners?.indices?.minByOrNull { (corners!![it] - touch).getDistance() }
                            // A touch has to be *near* a handle: dragging the
                            // page by its middle must not teleport a corner.
                            draggedCorner = nearest?.takeIf { (corners!![it] - touch).getDistance() <= 90f / scale }
                            dragPoint = if (draggedCorner != null) start else null
                        },
                        onDragEnd = { draggedCorner = null; dragPoint = null },
                        onDragCancel = { draggedCorner = null; dragPoint = null },
                        onDrag = { change, dragAmount ->
                            change.consume()
                            // Content-space scale: where the fitted image sits
                            val vw = viewSize.w
                            val vh = viewSize.h
                            val scale = minOf(vw / img.w, vh / img.h)
                            val cur = corners ?: return@detectDragGestures
                            // Move the nearest corner to the drag position.
                            val nearest = draggedCorner ?: return@detectDragGestures
                            val np = cur.toMutableList()
                            np[nearest] = Offset(
                                (np[nearest].x + dragAmount.x / scale).coerceIn(0f, img.w - 1f),
                                (np[nearest].y + dragAmount.y / scale).coerceIn(0f, img.h - 1f)
                            )
                            corners = np
                            dragPoint = change.position
                            invalidCrop = false
                        }
                    )
                }
        ) {
            val bmp = preview
            val scale = minOf(size.width / img.w, size.height / img.h)
            val dw = img.w * scale
            val dh = img.h * scale
            val ox = (size.width - dw) / 2f
            val oy = (size.height - dh) / 2f
            drawImage(
                image = bmp,
                srcOffset = IntOffset.Zero,
                srcSize = IntSize(bmp.width, bmp.height),
                dstOffset = IntOffset(ox.toInt(), oy.toInt()),
                dstSize = IntSize(dw.toInt(), dh.toInt())
            )
            val c = corners ?: return@Canvas
            fun pt(p: Offset) = Offset(ox + p.x * scale, oy + p.y * scale)
            val path = Path().apply {
                moveTo(pt(c[0]).x, pt(c[0]).y)
                lineTo(pt(c[1]).x, pt(c[1]).y)
                lineTo(pt(c[2]).x, pt(c[2]).y)
                lineTo(pt(c[3]).x, pt(c[3]).y)
                close()
            }
            // Dim everything outside the page; the page itself stays bright.
            // One even-odd path: full-frame rect plus the page quad, so the
            // outside region is filled and the page shows through.
            val outside = Path().apply {
                fillType = PathFillType.EvenOdd
                addRect(Rect(0f, 0f, size.width, size.height))
                moveTo(pt(c[0]).x, pt(c[0]).y)
                lineTo(pt(c[1]).x, pt(c[1]).y)
                lineTo(pt(c[2]).x, pt(c[2]).y)
                lineTo(pt(c[3]).x, pt(c[3]).y)
                close()
            }
            drawPath(outside, color = Color(0x99000000))
            // teal outline
            drawPath(path = path, color = OverlayColors.detecting, style = Stroke(width = 4f))
            // Corner handles: a white ring with a teal core when the corner is
            // measured, amber when the detector only *guessed* it.  The user is
            // pointed at the guessed ones instead of being told to check all
            // four -- on a phone the difference is two taps versus ten.
            for ((i, p) in c.withIndex()) {
                val q = pt(p)
                val weak = confidence.getOrElse(i) { 1f } < WEAK_CORNER
                drawCircle(color = Color.White, radius = 18f, center = q)
                drawCircle(
                    color = if (weak) OverlayColors.caution else OverlayColors.detecting,
                    radius = 11f,
                    center = q
                )
            }

            // Magnifier: a finger is 9 mm wide and the corner it is moving is a
            // few pixels across, so the corner is always under the finger.  The
            // loupe shows the dragged corner at 2.4x, lifted above the touch.
            val dp = dragPoint
            if (dp != null) {
                val rView = 58.dp.toPx()
                val lift = 118.dp.toPx()
                val zoom = 2.4f
                val centreView = Offset(dp.x, dp.y - lift)
                // The dragged corner follows the finger, so the finger's
                // position in image coordinates is the point to magnify.
                val imgX = (dp.x - ox) / scale
                val imgY = (dp.y - oy) / scale
                val srcHalf = (rView / (zoom * scale)).coerceAtLeast(4f)
                val bmpScale = bmp.width.toFloat() / img.w.toFloat()
                val sx = (imgX - srcHalf) * bmpScale
                val sy = (imgY - srcHalf) * bmpScale
                val sw = (2 * srcHalf * bmpScale)
                val circle = Path().apply {
                    addOval(
                        Rect(
                            centreView.x - rView,
                            centreView.y - rView,
                            centreView.x + rView,
                            centreView.y + rView
                        )
                    )
                }
                clipPath(circle) {
                    drawImage(
                        image = bmp,
                        srcOffset = IntOffset(sx.toInt().coerceAtLeast(0), sy.toInt().coerceAtLeast(0)),
                        srcSize = IntSize(
                            sw.toInt().coerceIn(1, bmp.width),
                            sw.toInt().coerceIn(1, bmp.height)
                        ),
                        dstOffset = IntOffset(
                            (centreView.x - rView).toInt(),
                            (centreView.y - rView).toInt()
                        ),
                        dstSize = IntSize((2 * rView).toInt(), (2 * rView).toInt())
                    )
                }
                drawCircle(color = OverlayColors.detecting, radius = rView, center = centreView, style = Stroke(width = 3f))
                // Cross-hair on the loupe centre so the edge can be aligned.
                drawLine(
                    color = OverlayColors.detecting,
                    start = Offset(centreView.x - rView * 0.5f, centreView.y),
                    end = Offset(centreView.x + rView * 0.5f, centreView.y),
                    strokeWidth = 1.5f
                )
                drawLine(
                    color = OverlayColors.detecting,
                    start = Offset(centreView.x, centreView.y - rView * 0.5f),
                    end = Offset(centreView.x, centreView.y + rView * 0.5f),
                    strokeWidth = 1.5f
                )
            }
        }

        // ---------------- top bar ----------------
        Row(
            Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onRetake, enabled = !confirming) {
                Icon(Icons.Default.ArrowForward, contentDescription = "بازگشت", tint = Color.White)
            }
            if (autoCorners != null && corners != autoCorners) {
                IconButton(onClick = { corners = autoCorners; invalidCrop = false }, enabled = !confirming) {
                    Icon(
                        Icons.Default.Refresh,
                        contentDescription = "بازگرداندن کادر خودکار",
                        tint = OverlayColors.detecting
                    )
                }
            } else {
                Box(Modifier.size(48.dp))
            }
            // design/crop.png: fixed centred title; status lives in the hint line.
            Text(
                "برش سند",
                color = Color.White,
                textAlign = TextAlign.Center,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f)
            )
            Box(Modifier.size(48.dp))
        }

        // The corner the detector trusts least, named in the hint line.
        val weakest = confidence.indices
            .filter { confidence[it] < WEAK_CORNER }
            .minByOrNull { confidence[it] }

        // ---------------- bottom bar ----------------
        Column(
            Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            if (confirming) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.5.dp, color = OverlayColors.detecting)
                    Box(Modifier.size(12.dp))
                    Text("در حال تشخیص جدول و خواندن ارقام…", color = Color.White)
                }
            } else {
            // design/crop.png hint line: the approved wording when the page is
            // outlined; detection failure and a crossed quad keep their own
            // warnings because those states need an instruction, not a slogan.
            Text(
                when {
                    invalidCrop -> "گوشه‌ها را طوری تنظیم کنید که کادر به هم نپیچد"
                    !detected -> "کادر را روی لبهٔ برگه بکشید"
                    weakest != null -> "گوشهٔ ${CORNER_NAMES[weakest]} مطمئن نیست؛ همان را کمی بکشید"
                    else -> "کادر درست به نظر می‌رسد؛ اگر جایی ناهم‌آهنگ است گوشه‌اش را بکشید"
                },
                color = if (invalidCrop) OverlayColors.caution else Color(0xCCFFFFFF),
                style = MaterialTheme.typography.bodySmall,
                textAlign = TextAlign.Center
            )
                Box(Modifier.height(12.dp))
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // design/crop.png: outlined «عکس مجدد» with camera icon on the
                    // right (RTL first child), filled teal «تایید پریش» on the left.
                    OutlinedButton(
                        onClick = onRetake,
                        enabled = !confirming,
                        modifier = Modifier.height(56.dp),
                        shape = RoundedCornerShape(28.dp),
                        border = BorderStroke(2.dp, OverlayColors.detecting),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White)
                    ) {
                        Icon(Icons.Default.PhotoCamera, contentDescription = null, tint = OverlayColors.detecting)
                        Box(Modifier.size(8.dp))
                        Text("عکس مجدد", color = Color.White)
                    }
                    Button(
                        onClick = {
                            val c = corners ?: return@Button
                            val quad = DocumentDetector.Quad(
                                FloatArray(4) { c[it].x },
                                FloatArray(4) { c[it].y }
                            )
                            if (!isQuadUsable(quad)) {
                                invalidCrop = true
                                return@Button
                            }
                            confirming = true
                            onConfirm(quad)
                        },
                        modifier = Modifier
                            .weight(1f)
                            .height(56.dp),
                        shape = RoundedCornerShape(28.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = OverlayColors.detecting),
                        enabled = corners != null && !confirming
                    ) {
                        Text("تایید پریش", style = MaterialTheme.typography.titleMedium, color = OverlayColors.base)
                        Box(Modifier.size(8.dp))
                        Icon(Icons.Default.Check, contentDescription = null, tint = OverlayColors.base)
                    }
                }
            }
        }
    }
}

/** Corner support below which a handle is drawn amber and the hint names it. */
private const val WEAK_CORNER = 0.55f

/** Names in quad order TL TR BR BL, as the user sees them on the page. */
private val CORNER_NAMES = listOf("بالا-چپ", "بالا-راست", "پایین-راست", "پایین-چپ")

/** Plain mutable size holder shared between the draw scope and the gesture handler. */
private class ViewSize {
    var w: Float = 1f
    var h: Float = 1f
}
