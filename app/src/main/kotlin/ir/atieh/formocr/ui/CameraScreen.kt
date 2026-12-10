package ir.atieh.formocr.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.CameraState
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
import androidx.compose.material.icons.filled.FlashOff
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.PhotoLibrary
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
import androidx.compose.ui.layout.layout
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.foundation.layout.Spacer
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.core.content.ContextCompat
import ir.atieh.formocr.pipeline.AppLog
import ir.atieh.formocr.pipeline.Gray
import ir.atieh.formocr.pipeline.ImageLoader
import ir.atieh.formocr.pipeline.ImageOps
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors
import ir.atieh.formocr.pipeline.PersianText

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
    onImport: () -> Unit,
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
    // Torch handle; null until the camera is bound.  A flash toggle that does
    // nothing because the camera was not ready would be worse than none.
    var torchOn by remember { mutableStateOf(false) }
    var cameraRef by remember { mutableStateOf<androidx.camera.core.Camera?>(null) }
    LaunchedEffect(torchOn, cameraRef) {
        try {
            cameraRef?.cameraControl?.enableTorch(torchOn)
        } catch (t: Throwable) {
            AppLog.add("دوربین: روشن/خاموش کردن چراغ ناموفق", t)
            torchOn = false
        }
    }

    /**
     * The stage the shutter is at, shown under the button.
     *
     * `busy` alone only greys the button out.  If a capture takes a second or
     * two -- which it does on a mid-range phone while a 12 MP frame is decoded
     * and scaled -- a greyed-out circle with no text reads as "the tap did not
     * register", and the user taps again.  This says what is happening.
     */
    var captureStage by remember { mutableStateOf<String?>(null) }

    /**
     * Current CameraX state.
     *
     * `CLOSED` is not an error: on this activity the camera is closed whenever
     * the screen is not resumed, and a shutter press during that window is the
     * one case where `takePicture` throws synchronously with no hardware fault
     * at all.  Recording the state with every capture is what lets that be
     * distinguished from a real camera failure in the log.
     */
    var cameraState by remember { mutableStateOf(CameraState.Type.CLOSED) }
    // Live detection result.  Held in Compose state and written from the
    // analysis executor; it is only ever read for drawing.
    var overlay by remember { mutableStateOf(ScanOverlay.EMPTY) }
    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }
    val analyzer = remember { DocumentAnalyzer { overlay = it } }

    /**
     * Re-check the permission when the screen comes back to the foreground.
     *
     * `hasPermission` was read once at first composition and never again.  If
     * the user granted camera access in Settings while the app was in the
     * background -- or revoked it -- this screen kept the stale answer and
     * either stayed on the permission prompt with the permission already given,
     * or tried to bind a camera it no longer had.  Neither recovers without
     * leaving the screen, which is the "camera stops working until restart"
     * symptom.
     */
    DisposableEffect(Unit) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                val now = ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) ==
                    PackageManager.PERMISSION_GRANTED
                if (now != hasPermission) {
                    AppLog.add(
                        "دوربین: مجوز پس از بازگشت به برنامه عوض شد — " +
                            "${if (now) "داده شد" else "گرفته شد"}"
                    )
                    hasPermission = now
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(Unit) {
        AppLog.add("دوربین: صفحهٔ عکس‌برداری باز شد (مجوز=${if (hasPermission) "دارد" else "ندارد"})")
    }

    DisposableEffect(Unit) {
        val providerFuture = ProcessCameraProvider.getInstance(ctx)
        providerFuture.addListener({
            try {
                val provider = providerFuture.get()
                val preview = Preview.Builder().build().also {
                    it.setSurfaceProvider(previewView.surfaceProvider)
                }
                // 640x480 is deliberate.  The analyser only ever needs edge
                // geometry at a few hundred pixels wide, and asking the sensor
                // for a full-resolution analysis stream makes the preview stutter
                // on exactly the mid-range phones this has to run on.
                val analysis = ImageAnalysis.Builder()
                    .setTargetResolution(android.util.Size(640, 480))
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build().also {
                        it.setAnalyzer(analysisExecutor, analyzer)
                    }
                provider.unbindAll()
                val camera = provider.bindToLifecycle(
                    lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, preview, imageCapture, analysis
                )
                cameraRef = camera
                // Binding succeeded but the sensor may still fail to open, which
                // CameraX reports as a state transition rather than an
                // exception.  Without this the preview is simply black.
                camera.cameraInfo.cameraState.observe(lifecycleOwner) { state ->
                    cameraState = state.type
                    if (state.type == CameraState.Type.CLOSED) {
                        val cause = state.error
                        if (cause != null) {
                            AppLog.add(
                                "دوربین: بسته شد — ${cause.code} " +
                                    (cause.cause?.message ?: "")
                            )
                        }
                    } else {
                        AppLog.add("دوربین: حالت ${state.type}")
                    }
                }
                AppLog.add(
                    "دوربین: بایند شد — " +
                        "تحلیل=${analysis.resolutionInfo?.resolution} " +
                        "عکس=${imageCapture.resolutionInfo?.resolution}"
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
            analysisExecutor.shutdown()
        }
    }

    // A capture that never calls back would leave `busy` true forever and the
    // shutter dead for the rest of the session.  No callback is expected to take
    // this long, so treat exceeding it as a failure and re-arm the button.
    LaunchedEffect(busy) {
        if (busy) {
            delay(12_000)
            if (busy) {
                busy = false
                captureStage = null
                AppLog.add(
                    "عکس: پاسخ دوربین در ۱۲ ثانیه نرسید؛ دکمه دوباره فعال شد " +
                        "(حالت=${cameraState.name})"
                )
                onError("دوربین پاسخ نداد. یک‌بار دیگر تلاش کنید.")
            }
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
        AndroidView(
            factory = { previewView },
            modifier = Modifier
                .fillMaxSize()
                // The analyser needs the widget's pixel size to scale frame
                // coordinates into it; without this the outlines are drawn at
                // the wrong scale entirely.
                .then(
                    Modifier.layout { measurable, constraints ->
                        val placeable = measurable.measure(constraints)
                        analyzer.widgetWidth = placeable.width
                        analyzer.widgetHeight = placeable.height
                        layout(placeable.width, placeable.height) { placeable.place(0, 0) }
                    }
                )
        )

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

            // The fixed A4 guide is drawn *faintly* once real detection is
            // working.  It is a hint for framing, not a measurement: leaving it
            // bold next to a detected outline would suggest the app is marking
            // where the paper is, when it is marking where the paper should be.
            if (overlay.documentQuad == null) {
                drawRect(
                    color = frameColor,
                    topLeft = Offset(left, top),
                    size = androidx.compose.ui.geometry.Size(guideW, guideH),
                    style = Stroke(width = if (ready) 4f else 2f)
                )
            }

            // ---- detected document outline ---------------------------------
            //
            // Drawn from measured corners, never from the level sensor.  The
            // coordinates arrive already scaled into this Canvas by the
            // analyser's `toWidget` mapping.
            overlay.documentQuad?.let { quad ->
                val path = androidx.compose.ui.graphics.Path().apply {
                    moveTo(quad[0], quad[1])
                    lineTo(quad[2], quad[3])
                    lineTo(quad[4], quad[5])
                    lineTo(quad[6], quad[7])
                    close()
                }
                drawPath(
                    path = path,
                    color = Color(0xFF34C759),
                    style = Stroke(width = 4f)
                )
                // Corner ticks: a bare quad reads as a rectangle someone drew;
                // marked corners read as a measurement.
                for (i in 0 until 4) {
                    drawCircle(
                        color = Color(0xFF34C759),
                        radius = 7f,
                        center = Offset(quad[i * 2], quad[i * 2 + 1])
                    )
                }
            }

            // ---- detected table outline ------------------------------------
            //
            // A visibly different colour and a lighter stroke so the two can be
            // told apart at a glance; the table sits inside the page, so it must
            // not compete with it.
            overlay.tableQuad?.let { quad ->
                val path = androidx.compose.ui.graphics.Path().apply {
                    moveTo(quad[0], quad[1])
                    lineTo(quad[2], quad[3])
                    lineTo(quad[4], quad[5])
                    lineTo(quad[6], quad[7])
                    close()
                }
                drawPath(
                    path = path,
                    color = Color(0xFF30D5C8),
                    style = Stroke(width = 3f)
                )
            }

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

        // Status line.  Driven by what was actually detected, not by the level
        // sensor: "table found" is shown only when a table outline exists, and
        // the level hint is a separate, secondary line.  Conflating the two is
        // the mistake this whole screen exists to avoid.
        val status = when (overlay.stage) {
            ScanStage.SEARCHING_DOCUMENT -> "همهٔ لبه‌های برگه را داخل کادر قرار دهید"
            ScanStage.DOCUMENT_FOUND -> "برگه شناسایی شد"
            ScanStage.SEARCHING_TABLE -> "در حال تشخیص جدول"
            ScanStage.TABLE_FOUND -> "جدول شناسایی شد"
            ScanStage.READY -> "برگه آماده ثبت است"
        }
        val statusColor = when (overlay.stage) {
            ScanStage.READY -> Color(0xFF34C759)
            ScanStage.TABLE_FOUND, ScanStage.DOCUMENT_FOUND -> Color(0xFF30D5C8)
            else -> Color.White
        }
        Text(
            status,
            color = statusColor,
            textAlign = TextAlign.Center,
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.align(Alignment.TopCenter).padding(top = 52.dp, start = 24.dp, end = 24.dp)
        )
        if (overlay.stage == ScanStage.READY && overlay.tableRows > 0) {
            // The column count is only shown when the preview could actually
            // establish it.  Printing a number that came from counting every
            // vertical run -- text included -- is worse than printing none: the
            // user reads "26 ستون" on a form that has eleven and concludes the
            // app is guessing, which it would be.
            val counts = if (overlay.tableCols > 0) {
                "${PersianText.toPersianDigits(overlay.tableRows.toString())} ردیف × " +
                    "${PersianText.toPersianDigits(overlay.tableCols.toString())} ستون"
            } else {
                "${PersianText.toPersianDigits(overlay.tableRows.toString())} ردیف"
            }
            Text(
                counts,
                color = Color(0xFF30D5C8),
                textAlign = TextAlign.Center,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.align(Alignment.TopCenter).padding(top = 78.dp)
            )
        }
        // Level guidance, secondary and always available: the outline coming
        // from detection is the primary signal, and the phone can still be
        // crooked inside a perfectly detected sheet.
        Text(
            level.hintFa,
            color = if (level.isLevel) Color(0xFF34C759) else Color(0xCCFFFFFF),
            textAlign = TextAlign.Center,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.align(Alignment.TopCenter).padding(top = 100.dp, start = 24.dp, end = 24.dp)
        )

        // What the shutter is doing, or why it is unavailable.  Placed under
        // the button because that is where the user is looking when they press
        // it, and shown even when idle so a failure is never a silent no-op.
        val shutterHint = when {
            busy -> captureStage ?: "در حال گرفتن عکس…"
            cameraState == CameraState.Type.CLOSED -> "دوربین آماده نیست؛ یک لحظه صبر کنید"
            else -> null
        }
        Column(
            Modifier.fillMaxWidth().align(Alignment.BottomCenter).padding(bottom = 130.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            if (shutterHint != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (busy) {
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.size(8.dp))
                    }
                    Text(
                        shutterHint,
                        color = Color(0xFF30D5C8),
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }

        Row(
            Modifier.fillMaxWidth().align(Alignment.BottomCenter).padding(bottom = 40.dp, start = 28.dp, end = 28.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Gallery shortcut, CamScanner-style: bottom corner, always visible.
            Box(
                Modifier
                    .size(52.dp)
                    .background(Color(0x33FFFFFF), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                IconButton(onClick = onImport) {
                    Icon(Icons.Default.PhotoLibrary, contentDescription = "از گالری", tint = Color.White)
                }
            }
            Box(
                Modifier
                    .size(76.dp)
                    .background(Color.White, CircleShape)
                    .padding(8.dp),
                contentAlignment = Alignment.Center
            ) {
                IconButton(
                    // DISABLED ONLY WHILE A CAPTURE IS IN FLIGHT.
                    //
                    // This used to be `!busy && level.isNearlyLevel`, and that
                    // is why tapping the shutter did nothing at all: when the
                    // rotation-vector sensor is missing, or the phone reads as
                    // flat on a table, `available` is false and `isNearlyLevel`
                    // is false forever -- so the button was permanently dead
                    // with no explanation.  A guide must never be able to make
                    // the app unusable.  The level state is now advisory: it
                    // colours the frame and shows a warning, but the shutter
                    // always fires.
                    enabled = !busy,
                    onClick = {
                        busy = true
                        val started = AppLog.mark()
                        // Immediate visual and tactile confirmation.  The
                        // previous version gave neither: the button looked
                        // identical before and after a tap, and if the capture
                        // then produced no result there was no evidence
                        // anything had happened at all.  A disabled button plus
                        // a spinner is now the state change, so "nothing
                        // happened" is impossible to confuse with "not
                        // registered".
                        haptic.performHapticFeedback(
                            androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress
                        )
                        captureStage = "عکس گرفته شد، در حال آماده‌سازی…"
                        // The state of the things that make a capture fail, at
                        // the moment it is attempted.  Every one of these has
                        // caused a silent failure at some point: a use case that
                        // is not bound, a camera closed by another app, a
                        // resolution the sensor refused, a stream that is fine
                        // for preview but not for capture.
                        AppLog.add(
                            "عکس: درخواست ثبت — حالت دوربین=${cameraState.name} " +
                                "برگه=${overlay.stage.name} " +
                                "کادر=${analyzer.widgetWidth}x${analyzer.widgetHeight}"
                        )
                        try {
                        AppLog.add("عکس: takePicture صدا زده شد")
                        imageCapture.takePicture(
                            executor,
                            object : ImageCapture.OnImageCapturedCallback() {
                                override fun onCaptureSuccess(image: ImageProxy) {
                                    try {
                                        // Rotation must be read *before* close():
                                        // ImageProxy rejects access afterwards.
                                        val rotation = image.imageInfo.rotationDegrees
                                        val bitmap = image.toBitmap()
                                        val bitmapWH = "${bitmap.width}x${bitmap.height}"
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
                                        AppLog.add(
                                            "عکس: موفق در ${AppLog.since(started)} — " +
                                                "خام=${bitmapWH} چرخش=${rotation}° " +
                                                "پردازش=${gray.w}x${gray.h}"
                                        )
                                        busy = false
                                        captureStage = null
                                        onCaptured(gray)
                                    } catch (t: Throwable) {
                                        busy = false
                                        captureStage = null
                                        AppLog.add("عکس: پردازش تصویر ناموفق", t)
                                        onError(t.message ?: "پردازش عکس ناموفق بود")
                                    }
                                }

                                override fun onError(exception: ImageCaptureException) {
                                    captureStage = null
                                    // This used to be `busy = false` and nothing
                                    // else: the shutter simply stopped working
                                    // with no message anywhere, which is exactly
                                    // the symptom that was reported.  It is now
                                    // recorded and shown.
                                    busy = false
                                    AppLog.add(
                                        "عکس: خطای دوربین پس از ${AppLog.since(started)} — " +
                                            "${exception.message} " +
                                            "(${exception.imageCaptureError}) حالت=${cameraState.name}"
                                    )
                                    onError(exception.message ?: "گرفتن عکس ناموفق بود")
                                }
                            }
                        )
                        } catch (t: Throwable) {
                            // takePicture can throw synchronously -- camera closed
                            // by another app, use case unbound by a lifecycle
                            // transition, no surface.  Without this the exception
                            // escaped the click handler and `busy` stayed true,
                            // which disables the shutter permanently: the exact
                            // "tapping does nothing, forever" symptom.
                            busy = false
                            captureStage = null
                            AppLog.add(
                                "عکس: takePicture به‌صورت همگام شکست خورد — " +
                                    "حالت=${cameraState.name}", t
                            )
                            onError("دوربین آماده نیست: ${t.message ?: t.javaClass.simpleName}")
                        }
                    }
                ) {
                    // The disc shrinks and greys while a capture is in
                    // flight.  This is the difference between "the tap did
                    // nothing" and "the tap is being processed": without it a
                    // 1.5 s decode on a mid-range phone looks like a dead
                    // button, and the user presses again.
                    Box(
                        Modifier
                            .size(if (busy) 34.dp else 52.dp)
                            .background(
                                if (busy) MaterialTheme.colorScheme.outline
                                else MaterialTheme.colorScheme.primary,
                                CircleShape
                            )
                    )
                }
            }
            // Spacer keeps the shutter optically centered while the gallery
            // button anchors the opposite corner.
            Box(Modifier.size(52.dp))
        }

        IconButton(
            onClick = onBack,
            modifier = Modifier.align(Alignment.TopStart).padding(8.dp)
        ) {
            Icon(Icons.Default.ArrowForward, contentDescription = "بازگشت", tint = Color.White)
        }
        IconButton(
            onClick = { torchOn = !torchOn },
            modifier = Modifier.align(Alignment.TopEnd).padding(8.dp)
        ) {
            Icon(
                if (torchOn) Icons.Default.FlashOn else Icons.Default.FlashOff,
                contentDescription = "چراغ",
                tint = if (torchOn) Color(0xFF00E0B8) else Color.White
            )
        }
    }
}
