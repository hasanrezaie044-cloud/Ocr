package ir.atieh.formocr.ui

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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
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
    onRetake: () -> Unit
) {
    var confirming by remember { mutableStateOf(false) }
    // Corner positions in image coordinates.  TL TR BR BL, like DocumentDetector.Quad.
    var corners by remember(image) { mutableStateOf<List<Offset>?>(null) }
    var detected by remember { mutableStateOf(false) }

    LaunchedEffect(image) {
        val img = image ?: return@LaunchedEffect
        // Auto-detect is best-effort here; a failure must not kill the screen.
        val quad = withContext(Dispatchers.Default) {
            runCatching { DocumentDetector.locate(img).quad }
                .getOrElse { t ->
                    ir.atieh.formocr.pipeline.CrashLog.record("تشخیص خودکار کادر در صفحهٔ برش ناموفق", t)
                    null
                }
        }
        if (quad != null) {
            corners = listOf(
                Offset(quad.x[0], quad.y[0]),
                Offset(quad.x[1], quad.y[1]),
                Offset(quad.x[2], quad.y[2]),
                Offset(quad.x[3], quad.y[3])
            )
            detected = true
            AppLog.add("برش: کادر خودکار پیدا شد")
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
            AppLog.add("برش: کادر خودکار پیدا نشد؛ کادر کامل نشان داده شد")
        }
    }

    // Viewport geometry shared by the painter and the drag handler.  Plain
    // mutable holder, not snapshot state: writing snapshot state from the draw
    // phase schedules a recomposition, which can ping-pong forever.
    val viewSize = remember { ViewSize() }
    val img = image
    if (img == null) {
        Box(
            Modifier.fillMaxSize().background(Color(0xFF0B0E0D)),
            contentAlignment = Alignment.Center
        ) {
            Text("عکسی برای برش نیست", color = Color.White)
        }
        return
    }
    val preview = remember(img) { img.previewBitmap(1600) }

    Box(Modifier.fillMaxSize().background(Color(0xFF0B0E0D))) {
        Canvas(
            Modifier
                .fillMaxSize()
                .onSizeChanged { viewSize.w = it.width.toFloat(); viewSize.h = it.height.toFloat() }
                .pointerInput(img) {
                    detectDragGestures(
                        onDragStart = { },
                        onDrag = { change, dragAmount ->
                            change.consume()
                            // Content-space scale: where the fitted image sits
                            val vw = viewSize.w
                            val vh = viewSize.h
                            val scale = minOf(vw / img.w, vh / img.h)
                            val offX = (vw - img.w * scale) / 2f
                            val offY = (vh - img.h * scale) / 2f
                            val cur = corners ?: return@detectDragGestures
                            // Move the nearest corner to the drag position.
                            val touch = Offset(
                                (change.position.x - offX) / scale,
                                (change.position.y - offY) / scale
                            )
                            val nearest = cur.indices.minByOrNull { (cur[it] - touch).getDistance() } ?: return@detectDragGestures
                            val np = cur.toMutableList()
                            np[nearest] = Offset(
                                (np[nearest].x + dragAmount.x / scale).coerceIn(0f, img.w - 1f),
                                (np[nearest].y + dragAmount.y / scale).coerceIn(0f, img.h - 1f)
                            )
                            corners = np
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
            drawPath(path = path, color = Color(0xFF00E0B8), style = Stroke(width = 4f))
            // corner handles
            for (p in c) {
                val q = pt(p)
                drawCircle(color = Color(0xFF00E0B8), radius = 16f, center = q)
                drawCircle(color = Color.White, radius = 8f, center = q)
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
            Text(
                if (detected) "برگه شناسایی شد — گوشه‌ها را اصلاح کنید" else "کادر را روی لبهٔ برگه بکشید",
                color = Color.White,
                textAlign = TextAlign.Center,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f)
            )
            Box(Modifier.size(48.dp))
        }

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
                    CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.5.dp, color = Color(0xFF00E0B8))
                    Box(Modifier.size(12.dp))
                    Text("در حال تشخیص جدول و خواندن ارقام…", color = Color.White)
                }
            } else {
                Text(
                    "بعد از تأیید، صفحه بریده و خوانده می‌شود",
                    color = Color(0xCCFFFFFF),
                    style = MaterialTheme.typography.bodySmall
                )
                Box(Modifier.height(12.dp))
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FilledTonalButton(
                        onClick = onRetake,
                        modifier = Modifier.height(56.dp),
                        shape = RoundedCornerShape(16.dp),
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = Color(0xFF24312E),
                            contentColor = Color.White
                        )
                    ) { Text("عکس دوباره") }
                    Button(
                        onClick = {
                            val c = corners ?: return@Button
                            val quad = DocumentDetector.Quad(
                                FloatArray(4) { c[it].x },
                                FloatArray(4) { c[it].y }
                            )
                            onConfirm(quad)
                        },
                        modifier = Modifier
                            .weight(1f)
                            .height(56.dp),
                        shape = RoundedCornerShape(16.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF00B39A)),
                        enabled = corners != null
                    ) {
                        Icon(Icons.Default.Check, contentDescription = null)
                        Box(Modifier.size(10.dp))
                        Text("اسکن و خواندن", style = MaterialTheme.typography.titleMedium)
                    }
                }
            }
        }
    }
}

/** Plain mutable size holder shared between the draw scope and the gesture handler. */
private class ViewSize {
    var w: Float = 1f
    var h: Float = 1f
}
