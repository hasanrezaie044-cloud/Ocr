package ir.atieh.formocr.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import ir.atieh.formocr.pipeline.AppLog
import ir.atieh.formocr.pipeline.Gray
import ir.atieh.formocr.pipeline.ImageLoader
import ir.atieh.formocr.pipeline.ImageOps
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors

/**
 * Camera capture screen.
 *
 * The camera is used only as an input device: the photo is converted straight
 * to greyscale in memory and handed to the pipeline.  Nothing is written to the
 * device's public storage and nothing leaves the phone.
 *
 * The framing overlay shows the aspect ratio the form is printed at (A4), which
 * is the single biggest factor in getting a good grid fit -- users otherwise
 * shoot from an angle with the page half out of frame.
 */
@Composable
fun CameraScreen(
    onCaptured: (Gray) -> Unit,
    onError: (String) -> Unit,
    onBack: () -> Unit
) {
    val ctx = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var hasPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted -> hasPermission = granted }

    LaunchedEffect(Unit) {
        if (!hasPermission) launcher.launch(Manifest.permission.CAMERA)
    }

    if (!hasPermission) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    "برای عکس گرفتن از فرم، اجازهٔ دسترسی به دوربین لازم است.",
                    textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.bodyLarge
                )
                IconButton(onClick = onBack) {
                    Icon(Icons.Default.ArrowForward, contentDescription = "بازگشت")
                }
            }
        }
        return
    }

    val previewView = remember { PreviewView(ctx).apply { scaleType = PreviewView.ScaleType.FILL_CENTER } }
    val executor = remember { Executors.newSingleThreadExecutor() }
    val imageCapture = remember {
        ImageCapture.Builder()
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
            .build()
    }
    var busy by remember { mutableStateOf(false) }

    DisposableEffect(Unit) {
        val providerFuture = ProcessCameraProvider.getInstance(ctx)
        providerFuture.addListener({
            try {
                val provider = providerFuture.get()
                val preview = Preview.Builder().build().also {
                    it.setSurfaceProvider(previewView.surfaceProvider)
                }
                provider.unbindAll()
                provider.bindToLifecycle(
                    lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, preview, imageCapture
                )
            } catch (t: Throwable) {
                // Binding fails when the camera is in use by another app or the
                // device has none; the preview then stays black forever.
                AppLog.add("راه‌اندازی دوربین ناموفق", t)
                onError("دوربین در دسترس نیست: ${t.message ?: t.javaClass.simpleName}")
            }
        }, ContextCompat.getMainExecutor(ctx))
        onDispose {
            try {
                if (providerFuture.isDone) providerFuture.get().unbindAll()
            } catch (_: Throwable) {
            }
            executor.shutdown()
        }
    }

    val level by rememberLevelState()
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    var wasLevel by remember { mutableStateOf(false) }
    // A short vibration the moment the page becomes square.  The user is
    // pointing the phone at a sheet of paper, so their eyes are on the form, not
    // the screen: the frame turning green is useless if they are not looking.
    LaunchedEffect(level.isLevel) {
        if (level.isLevel && !wasLevel) {
            haptic.performHapticFeedback(
                androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress
            )
        }
        wasLevel = level.isLevel
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())

        // A4 framing guide.
        //
        // The frame is the primary feedback: it goes green only when the phone
        // is square enough that the grid detector will actually succeed.  The
        // measured cliff is around one degree of roll (38 rows at 0 deg, 32 at
        // 1 deg, 12 at 2), so "level" is 1.5 degrees and nothing more generous.
        // Without this the user has no way to know -- they press the shutter on
        // a photo that looks fine and get "grid not found".
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val guideW = w * 0.88f
            val guideH = guideW * 1.414f
            val left = (w - guideW) / 2f
            val top = ((h - guideH) / 2f).coerceAtLeast(h * 0.06f)

            val ready = level.isLevel
            val nearing = level.isNearlyLevel
            val frameColor = when {
                ready -> Color(0xFF34C759)                 // green: take the photo
                nearing -> Color(0xFFFFD60A)               // amber: nearly there
                else -> Color(0x99FFFFFF)                  // white: keep adjusting
            }
            drawRect(
                color = frameColor,
                topLeft = Offset(left, top),
                size = androidx.compose.ui.geometry.Size(guideW, guideH),
                style = Stroke(width = if (ready) 6f else 3f)
            )

            // A horizon line that actually reflects the roll, so the correction
            // is visible rather than a number to interpret.
            if (level.available) {
                val cx = w / 2f
                val cy = top + guideH / 2f
                val half = guideW * 0.42f
                val rad = Math.toRadians(level.roll.toDouble())
                val dx = (half * Math.cos(rad)).toFloat()
                val dy = (half * Math.sin(rad)).toFloat()
                drawLine(
                    color = frameColor,
                    start = Offset(cx - dx, cy - dy),
                    end = Offset(cx + dx, cy + dy),
                    strokeWidth = if (ready) 4f else 2f
                )
                // Tick marks show the target: when the line sits between them,
                // the frame is green.
                drawLine(
                    color = Color(0x66FFFFFF),
                    start = Offset(cx - half, cy),
                    end = Offset(cx + half, cy),
                    strokeWidth = 1f
                )
            }
        }

        Text(
            level.hintFa,
            color = if (level.isLevel) Color(0xFF34C759) else Color.White,
            textAlign = TextAlign.Center,
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.align(Alignment.TopCenter).padding(top = 56.dp, start = 24.dp, end = 24.dp)
        )
        if (level.available) {
            Text(
                "کجی: %.1f°   (حد مجاز %.1f°)".format(level.roll, LevelState.LEVEL_TOLERANCE),
                color = if (level.isLevel) Color(0xFF34C759) else Color(0xCCFFFFFF),
                textAlign = TextAlign.Center,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.align(Alignment.TopCenter).padding(top = 84.dp)
            )
        }

        Row(
            Modifier.fillMaxWidth().align(Alignment.BottomCenter).padding(bottom = 40.dp),
            horizontalArrangement = Arrangement.Center
        ) {
            Box(
                Modifier
                    .size(76.dp)
                    .background(Color.White, CircleShape)
                    .padding(8.dp),
                contentAlignment = Alignment.Center
            ) {
                IconButton(
                    // Enabled only when the phone is within tolerance.  This is
                    // the whole point of the guide: a photo taken at 2 degrees
                    // fails the grid detector, so allowing the shutter there
                    // just produces a failure the user cannot explain.
                    enabled = !busy && level.isNearlyLevel,
                    onClick = {
                        if (!level.isNearlyLevel) return@IconButton
                        busy = true
                        imageCapture.takePicture(
                            executor,
                            object : ImageCapture.OnImageCapturedCallback() {
                                override fun onCaptureSuccess(image: ImageProxy) {
                                    try {
                                        // Rotation must be read *before* close():
                                        // ImageProxy rejects access afterwards.
                                        val rotation = image.imageInfo.rotationDegrees
                                        val bitmap = image.toBitmap()
                                        image.close()
                                        // A phone held upright but mounted
                                        // landscape would otherwise arrive
                                        // sideways and the row detector would
                                        // read the table as columns.
                                        val upright = if (rotation % 360 != 0) {
                                            val m = android.graphics.Matrix().apply {
                                                postRotate(rotation.toFloat())
                                            }
                                            android.graphics.Bitmap.createBitmap(
                                                bitmap, 0, 0, bitmap.width, bitmap.height, m, true
                                            ).also { if (it !== bitmap) bitmap.recycle() }
                                        } else bitmap
                                        // Same scaling the gallery path applies:
                                        // a 12 MP capture is 36 MB of ARGB and
                                        // the pipeline only runs at
                                        // ImageLoader.TARGET_WIDTH anyway.
                                        val scaled = ImageLoader.toWorkingWidth(
                                            upright, ImageLoader.TARGET_WIDTH
                                        )
                                        val gray = with(scaled) {
                                            val argb = IntArray(width * height)
                                            getPixels(argb, 0, width, 0, 0, width, height)
                                            val g = ImageOps.fromArgb(argb, width, height)
                                            recycle()
                                            g
                                        }
                                        AppLog.add("عکس دوربین: ${gray.w}x${gray.h}")
                                        busy = false
                                        onCaptured(gray)
                                    } catch (t: Throwable) {
                                        busy = false
                                        AppLog.add("پردازش عکس دوربین ناموفق", t)
                                        onError(t.message ?: "پردازش عکس ناموفق بود")
                                    }
                                }

                                override fun onError(exception: ImageCaptureException) {
                                    // This used to be `busy = false` and nothing
                                    // else: the shutter simply stopped working
                                    // with no message anywhere, which is exactly
                                    // the symptom that was reported.  It is now
                                    // recorded and shown.
                                    busy = false
                                    AppLog.add(
                                        "گرفتن عکس ناموفق",
                                        "${exception.message} (${exception.imageCaptureError})"
                                    )
                                    onError(exception.message ?: "گرفتن عکس ناموفق بود")
                                }
                            }
                        )
                    }
                ) {
                    Box(
                        Modifier.size(52.dp).background(MaterialTheme.colorScheme.primary, CircleShape)
                    )
                }
            }
        }

        IconButton(
            onClick = onBack,
            modifier = Modifier.align(Alignment.TopStart).padding(8.dp)
        ) {
            Icon(Icons.Default.ArrowForward, contentDescription = "بازگشت", tint = Color.White)
        }
    }
}
