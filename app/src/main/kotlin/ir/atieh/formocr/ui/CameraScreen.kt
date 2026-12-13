package ir.atieh.formocr.ui

import ir.atieh.formocr.ui.theme.OverlayColors
import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.CameraState
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.border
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
import androidx.compose.material.icons.filled.CropFree
import androidx.compose.material.icons.filled.Cameraswitch
import androidx.compose.material.icons.filled.FlashOff
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.TimerOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import ir.atieh.formocr.pipeline.DocumentDetector
import ir.atieh.formocr.pipeline.ScanQuality
import androidx.compose.foundation.layout.Spacer
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.core.content.ContextCompat
import ir.atieh.formocr.pipeline.AppLog
import ir.atieh.formocr.pipeline.AutoCapture
import ir.atieh.formocr.pipeline.CaptureBudget
import ir.atieh.formocr.pipeline.Gray
import ir.atieh.formocr.pipeline.ImageLoader
import ir.atieh.formocr.pipeline.ImageOps
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors
import ir.atieh.formocr.pipeline.ManualCorners
import ir.atieh.formocr.pipeline.QuadAffine
import kotlin.math.hypot
import kotlin.math.roundToInt
import ir.atieh.formocr.pipeline.PaperSize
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
    onCaptured: (Gray, DocumentDetector.Quad?) -> Unit,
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
    /**
     * Decoding queue, deliberately *not* the CameraX executor.
     *
     * A capture callback that does the decode itself blocks CameraX's own
     * thread, and a blocked capture thread is one of the documented ways a
     * camera stops delivering frames — which from the outside is "the shutter
     * does nothing until I restart the app".
     */
    val captureExecutor = remember { Executors.newSingleThreadExecutor() }
    /**
     * Every Compose state write that originates on a background thread is
     * posted here.  Writing `mutableStateOf` from the capture or decode thread
     * works most of the time, which is worse than not working: the failure is a
     * stale screen nobody can reproduce.
     */
    val main = remember { android.os.Handler(android.os.Looper.getMainLooper()) }
    val imageCapture = remember {
        ImageCapture.Builder()
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
            .build()
    }
    var busy by remember { mutableStateOf(false) }
    // Torch handle; null until the camera is bound.  A flash toggle that does
    // nothing because the camera was not ready would be worse than none.
    var torchOn by remember { mutableStateOf(false) }
    /**
     * Flash is three states, not a torch switch: off for a well-lit desk, auto
     * for the capture only, torch when the light has to stay on while the page
     * is framed.  Declared here, before the camera is bound, because the bind
     * effect reads [lensBack] to pick the sensor.
     */
    var flashMode by remember { mutableStateOf(0) }
    /** Rear lens unless the user switched. */
    var lensBack by remember { mutableStateOf(true) }
    var cameraRef by remember { mutableStateOf<androidx.camera.core.Camera?>(null) }
    /** Tap-to-focus ring: where it was placed (widget px) and whether it shows. */
    var focusPoint by remember { mutableStateOf<Offset?>(null) }
    /** Current zoom ratio; CameraX clamps it to what the lens supports. */
    var zoomRatio by remember { mutableStateOf(1f) }
    /**
     * Exposure compensation already applied.
     *
     * Auto-exposure aims the *scene* at mid-grey; a white form on a dark desk is
     * then underexposed by a stop or more, and the measured darkness in the
     * device log (mean 138, 34.5 % of pixels below 100) is exactly that.  One
     * step of positive compensation is applied when the analyser reports a dark
     * frame, and never more than the hardware allows.
     */
    var evApplied by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(flashMode) {
        try {
            imageCapture.flashMode =
                if (flashMode == 1) ImageCapture.FLASH_MODE_AUTO else ImageCapture.FLASH_MODE_OFF
        } catch (t: Throwable) {
            AppLog.add("دوربین: تنظیم حالت فلاش ناموفق", t)
        }
        torchOn = flashMode == 2
    }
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

    // Applied once, as soon as the analyser reports a dark frame.
    /**
     * Exposure compensation for a dark scene.
     *
     * Auto-exposure measures the whole frame.  A white form that fills most of
     * it in dim light is metered down, and the capture arrives at mean 138 with
     * a third of its pixels under 100 — measured, in the report that opened this
     * work.  One positive step (half of what the device allows, at most +2)
     * lifts the paper without blowing out the print.  Applied once per screen:
     * re-applying it on every dark frame would hunt.
     */
    LaunchedEffect(overlay.quality?.isTooDark, cameraRef) {
        val q = overlay.quality ?: return@LaunchedEffect
        val camera = cameraRef ?: return@LaunchedEffect
        if (evApplied != null || !q.isTooDark) return@LaunchedEffect
        try {
            val state = camera.cameraInfo.exposureState
            if (!state.isExposureCompensationSupported) return@LaunchedEffect
            val range = state.exposureCompensationRange
            val step = (state.exposureCompensationStep.toFloat())
            if (step <= 0f) return@LaunchedEffect
            // Aim for +0.75 EV, clamped to the supported index range.
            val wanted = (0.75f / step).toInt().coerceIn(range.lower, range.upper)
            if (wanted <= 0) return@LaunchedEffect
            camera.cameraControl.setExposureCompensationIndex(wanted)
            evApplied = wanted
            AppLog.add("دوربین: نور کم اندازه‌گیری شد؛ جبران نوردهی روی $wanted تنظیم شد")
        } catch (t: Throwable) {
            AppLog.add("دوربین: تنظیم جبران نوردهی ناموفق", t)
        }
    }

    /**
     * The focus ring fades by itself: it marks a measurement that was just
     * taken, and leaving it on screen would suggest a lock that may have
     * expired (CameraX cancels the action after three seconds).
     */
    LaunchedEffect(focusPoint) {
        if (focusPoint != null) {
            delay(900)
            focusPoint = null
        }
    }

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

    // Bumped by «راه‌اندازی دوبارهٔ دوربین».  A camera that was taken by another
    // app, or whose sensor failed to open, used to be dead until the process
    // restarted; re-running this effect rebinds without leaving the screen.
    var rebindTick by remember { mutableStateOf(0) }
    var bindFailed by remember { mutableStateOf(false) }

    DisposableEffect(rebindTick, lensBack) {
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
                // Front/back selection.  `hasCamera` is asked every bind rather
                // than remembered: a device can have a front camera that fails
                // to open, and a switch that kills the preview is worse than a
                // switch that is not offered.
                val hasFront = try {
                    provider.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA)
                } catch (t: Throwable) {
                    false
                }
                if (!hasFront && !lensBack) {
                    AppLog.add("دوربین: دوربین جلو در دسترس نیست؛ روی دوربین عقب می‌ماند")
                }
                val useBack = lensBack || !hasFront
                val selector = if (useBack) {
                    CameraSelector.DEFAULT_BACK_CAMERA
                } else {
                    CameraSelector.DEFAULT_FRONT_CAMERA
                }
                val camera = provider.bindToLifecycle(
                    lifecycleOwner, selector, preview, imageCapture, analysis
                )
                cameraRef = camera
                bindFailed = false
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
                bindFailed = true
                AppLog.add("راه‌اندازی دوربین ناموفق", t)
                onError("دوربین در دسترس نیست: ${t.message ?: t.javaClass.simpleName}")
            }
        }, ContextCompat.getMainExecutor(ctx))
        onDispose {
            try {
                if (providerFuture.isDone) providerFuture.get().unbindAll()
            } catch (_: Throwable) {
            }
        }
    }

    // The queues outlive a rebind and die with the screen.
    DisposableEffect(Unit) {
        onDispose {
            executor.shutdown()
            analysisExecutor.shutdown()
            captureExecutor.shutdown()
        }
    }

    /**
     * True once a capture has taken longer than a capture should.
     *
     * It does not clear [busy]: a slow decode is usually still going to finish,
     * and cancelling a good capture to show a message would be its own bug.  It
     * shows the way out instead — a «لغو» the user can press — so a slow phone
     * never becomes a force-close.
     */
    var slowCapture by remember { mutableStateOf(false) }

    // A capture that never calls back would leave `busy` true forever and the
    // shutter dead for the rest of the session.  Two stages: at six seconds the
    // user is offered a way out, at twenty the state is cleared unconditionally.
    // Either way the button works again without restarting the app.
    LaunchedEffect(busy) {
        if (!busy) {
            slowCapture = false
            return@LaunchedEffect
        }
        delay(6_000)
        if (busy) {
            slowCapture = true
            AppLog.add(
                "عکس: ۶ ثانیه گذشت و مرحله «${captureStage ?: "?"}» تمام نشده " +
                    "(حالت=${cameraState.name}) — دکمهٔ لغو نشان داده شد"
            )
        }
        delay(14_000)
        if (busy) {
            busy = false
            captureStage = null
            slowCapture = false
            AppLog.add(
                "عکس: پس از ۲۰ ثانیه هیچ پاسخی نرسید؛ دکمه دوباره فعال شد " +
                    "(حالت=${cameraState.name})"
            )
            onError("دوربین پاسخ نداد. یک‌بار دیگر تلاش کنید.")
        }
    }

    // ---- 1.16.7: the corners are the user's when the detector cannot see them
    //
    // Measured on the user's own frame: the sheet's top edge carries a
    // normalised gradient of 0.8 and its bottom edge 0.1, because white paper on
    // white tile has no boundary there.  Two single-frame detectors (Hough line
    // pairs, and a perspective-tolerant four-line assembly) both returned zero
    // candidates.  So the app stops pretending and lets the user place the four
    // corners; from then on the crop is *measured*, by a finger.
    var manualQuad by remember { mutableStateOf<FloatArray?>(null) }
    var adjusting by remember { mutableStateOf(false) }
    var dragCorner by remember { mutableStateOf(-1) }
    // The gesture handler must not be keyed on `manualQuad`: doing that
    // restarts the recogniser on every drag update, which cancels the drag
    // that caused it.  It reads the latest corners through this instead.
    val manualLatest = rememberUpdatedState(manualQuad)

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


    /**
     * One capture, shared by the shutter button and the auto-capture engine.
     *
     * It is a value rather than a button-local lambda because automatic capture
     * has to take *exactly* the same path as a finger: the same high-resolution
     * `ImageCapture`, the same decode budget, the same `busy` handling and the
     * same retry logging.  A second capture path for auto capture would mean two
     * places to fix every capture bug, and the one nobody uses by hand would rot.
     */
    val shoot: () -> Unit = {
                    // The corners the user placed belong to *this* capture.  The
                    // value is taken now and the state cleared now (on the main
                    // thread, before the decode lambda runs on another one), so
                    // the next press starts from what the detector sees rather
                    // than from an old rectangle.
                    val manualNow = manualQuad
                    if (manualNow != null) {
                        manualQuad = null
                        adjusting = false
                        dragCorner = -1
                    }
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
                                // THIS METHOD RETURNS IN MILLISECONDS.
                                //
                                // CameraX delivers the frame on the capture
                                // executor, and while that thread is busy it
                                // cannot deliver the next one.  The 1.5.3
                                // version decoded the 12 MP JPEG, rotated it
                                // and ran the whole preparation *here*, so
                                // the camera was blocked for the entire
                                // capture and the shutter looked dead on a
                                // second press.  Copying the bytes out and
                                // handing them to a decode thread keeps the
                                // camera free; the decode has its own queue
                                // and its own watchdog.
                                val rotation = runCatching { image.imageInfo.rotationDegrees }
                                    .getOrDefault(0)
                                val rawWH = "${image.width}x${image.height}"
                                val bytes = try {
                                    image.planes.firstOrNull()?.buffer?.let { buf ->
                                        val out = ByteArray(buf.remaining())
                                        buf.get(out)
                                        out
                                    } ?: ByteArray(0)
                                } catch (t: Throwable) {
                                    AppLog.add("عکس: خواندن بایت‌های تصویر ناموفق", t)
                                    ByteArray(0)
                                } finally {
                                    // Holding a CameraX buffer while decoding
                                    // is what makes the *camera* stall, not
                                    // just the app.
                                    runCatching { image.close() }
                                }
                                if (bytes.isEmpty()) {
                                    main.post {
                                        busy = false
                                        captureStage = null
                                        onError("تصویر خام دوربین خالی بود؛ دوباره تلاش کنید.")
                                    }
                                    return
                                }
                                main.post { captureStage = "رمزگشایی عکس…" }
                                try {
                                    captureExecutor.execute {
                                        try {
                                            // Decoded straight at the working
                                            // width and rotated during the
                                            // greyscale conversion: no
                                            // full-size ARGB bitmap and no
                                            // second bitmap to rotate it.
                                            val gray = jpegToGray(bytes, rotation)
                                            val hint = hintQuad(
                                                overlay, gray.w, gray.h, manualNow,
                                                analyzer.widgetWidth, analyzer.widgetHeight
                                            )
                                            AppLog.add(
                                                "عکس: موفق در ${AppLog.since(started)} — " +
                                                    "خام=$rawWH چرخش=${rotation}° " +
                                                    "پردازش=${gray.w}x${gray.h}"
                                            )
                                            main.post {
                                                busy = false
                                                captureStage = null
                                                onCaptured(gray, hint)
                                            }
                                        } catch (t: Throwable) {
                                            AppLog.add("عکس: پردازش تصویر ناموفق", t)
                                            main.post {
                                                busy = false
                                                captureStage = null
                                                onError(t.message ?: "پردازش عکس ناموفق بود")
                                            }
                                        }
                                    }
                                } catch (t: Throwable) {
                                    // The decode queue is shut down only when
                                    // the screen goes away; a rejected task
                                    // must still re-arm the shutter.
                                    busy = false
                                    captureStage = null
                                    AppLog.add("عکس: صف رمزگشایی کار را نپذیرفت", t)
                                    onError("دوربین آماده نیست؛ دوباره تلاش کنید.")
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

    // ==== 1.16.3: auto capture, flash, lens ==============================
    // On by default: this is the CamScanner behaviour the screen is for.  The
    // toggle still exists, because a user photographing a page they must not
    // move (a bound register, a wall-mounted sheet) may prefer the button.
    var autoCaptureOn by remember { mutableStateOf(true) }
    val autoEngine = remember { AutoCapture() }
    var autoStatus by remember { mutableStateOf(AutoCapture.idle()) }
    /** 0 = off, 1 = auto (flash on the capture only), 2 = torch on. */

    /**
     * The auto-capture loop.
     *
     * 80 ms is faster than the analyser's own cadence on purpose: the loop should
     * follow the frames, not become the frame rate.  The engine treats a gap of
     * more than 500 ms as "the camera stopped", so a slow analyser resets the
     * streak instead of firing on a stale one.
     */
    LaunchedEffect(autoCaptureOn) {
        if (!autoCaptureOn) {
            autoEngine.reset()
            autoStatus = AutoCapture.idle()
            return@LaunchedEffect
        }
        AppLog.add("عکس خودکار: روشن شد")
        while (true) {
            delay(80)
            val frame = overlay
            val quality = frame.quality
            // The engine is given the *measured* corners only when the paper
            // gate accepted them and the outline was measured rather than
            // inferred from the printed table: an estimated outline is not
            // evidence of a page edge, and auto-capturing on it is exactly the
            // failure the 2026-12-13 report describes.
            //
            // The area share is passed too, so the "page fills > 40 % of the
            // frame" rule is measured here rather than guessed by the engine.
            val armed = frame.documentValid == true &&
                !frame.documentEstimated &&
                frame.documentKind == DocumentDetector.Kind.EDGE
            val status = autoEngine.update(
                now = android.os.SystemClock.elapsedRealtime(),
                quad = if (armed) frame.frameQuad else null,
                sharpness = quality?.laplacianVariance ?: 0.0,
                mean = quality?.mean ?: 0.0,
                darkFraction = quality?.darkFraction ?: 1.0,
                areaShare = frame.documentArea
            )
            if (status.shouldCapture && !busy) {
                AppLog.add(
                    "عکس خودکار: پایدار شد (${status.detail}) — همان مسیر دکمهٔ عکس"
                )
                shoot()
            }
            autoStatus = status
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(
            factory = { previewView },
            modifier = Modifier
                .fillMaxSize()
                // Tap-to-focus (AF + AE at the tapped point).  This is the
                // control a user reaches for when the form is sharp in the
                // middle and soft at the edge of the sheet, and it did not
                // exist: the camera only ever focused at its own centre point,
                // on the desk.
                .pointerInput(Unit) {
                    detectTapGestures { at ->
                        val camera = cameraRef ?: return@detectTapGestures
                        try {
                            val point = previewView.meteringPointFactory.createPoint(at.x, at.y)
                            val action = FocusMeteringAction.Builder(
                                point,
                                FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE
                            ).setAutoCancelDuration(3, java.util.concurrent.TimeUnit.SECONDS).build()
                            camera.cameraControl.startFocusAndMetering(action)
                            focusPoint = at
                            AppLog.add(
                                "دوربین: فوکوس دستی در (${at.x.toInt()},${at.y.toInt()})"
                            )
                        } catch (t: Throwable) {
                            AppLog.add("دوربین: فوکوس دستی ناموفق", t)
                        }
                    }
                }
                // Pinch to zoom.  A form on a desk is often 30 % of the frame
                // when the user cannot lean over it; without zoom the only way
                // to fill the frame is to hold the phone where the page cannot
                // be lit evenly.
                .pointerInput(Unit) {
                    detectTransformGestures { _, _, zoom, _ ->
                        val camera = cameraRef ?: return@detectTransformGestures
                        val state = camera.cameraInfo.zoomState.value ?: return@detectTransformGestures
                        val next = (zoomRatio * zoom).coerceIn(state.minZoomRatio, state.maxZoomRatio)
                        if (kotlin.math.abs(next - zoomRatio) < 0.01f) return@detectTransformGestures
                        zoomRatio = next
                        try {
                            camera.cameraControl.setZoomRatio(next)
                        } catch (t: Throwable) {
                            AppLog.add("دوربین: تغییر بزرگ‌نمایی ناموفق", t)
                        }
                    }
                }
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
        Canvas(
            Modifier
                .fillMaxSize()
                // Drags are only listened to in adjust mode: the preview below
                // still owns taps for tap-to-focus, and a scanner that eats
                // them would have traded one bug for another.
                .then(
                    if (!adjusting) {
                        Modifier
                    } else {
                        Modifier.pointerInput(adjusting) {
                            detectDragGestures(
                                onDragStart = { at ->
                                    val q = manualLatest.value ?: return@detectDragGestures
                                    var best = -1
                                    var bestD = CORNER_GRAB_PX
                                    for (i in 0 until 4) {
                                        val d = hypot(at.x - q[i * 2], at.y - q[i * 2 + 1])
                                        if (d <= bestD) { bestD = d; best = i }
                                    }
                                    dragCorner = best
                                },
                                onDragEnd = { dragCorner = -1 },
                                onDragCancel = { dragCorner = -1 },
                                onDrag = { change, _ ->
                                    val q = manualLatest.value ?: return@detectDragGestures
                                    if (dragCorner < 0) return@detectDragGestures
                                    val moved = ManualCorners.move(
                                        q, dragCorner,
                                        change.position.x, change.position.y,
                                        size.width, size.height
                                    )
                                    // A refused drag keeps the previous corners:
                                    // the handle stops instead of jumping.
                                    if (moved != null) {
                                        manualQuad = moved
                                        change.consume()
                                    }
                                }
                            )
                        }
                    }
                )
        ) {
            val w = size.width
            val h = size.height
            val guideW = w * 0.88f
            val guideH = guideW * 1.414f
            val left = (w - guideW) / 2f
            val top = ((h - guideH) / 2f).coerceAtLeast(h * 0.06f)

            val ready = level.isLevel
            val nearing = level.isNearlyLevel
            // Only the *level line* uses these now.  The frame around the page
            // is not the level sensor's to colour: a green rectangle that comes
            // from the gyroscope is the single worst thing this screen did, and
            // it is what the 2026-12-13 screenshots show -- a static green box
            // around empty floor, with the app announcing it was ready.
            val frameColor = when {
                ready -> OverlayColors.ready
                nearing -> OverlayColors.caution
                else -> Color(0x99FFFFFF)
            }

            // ---- no detection yet: an amber dashed *guide*, never green ----
            //
            // The rectangle is a framing hint (A4 proportions, inset from the
            // screen edge) and it is drawn dashed and amber so it cannot be
            // mistaken for a measurement.  It also carries a caption, because a
            // shape alone does not say "I am looking".  Under no circumstance is
            // it drawn green, and it is never drawn while a measured outline
            // exists.
            val searching = manualQuad == null && overlay.documentQuad == null
            if (searching) {
                drawRect(
                    color = OverlayColors.caution.copy(alpha = 0.75f),
                    topLeft = Offset(left, top),
                    size = androidx.compose.ui.geometry.Size(guideW, guideH),
                    style = Stroke(
                        width = 2.5f,
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(18f, 12f))
                    )
                )
            }

            // ---- detected document outline ---------------------------------
            //
            // Drawn from measured corners, never from the level sensor.  The
            // coordinates arrive already scaled into this Canvas by the
            // analyser's `toWidget` mapping.
            (manualQuad ?: overlay.documentQuad)?.let { quad ->
                // Dim everything that is *not* the sheet.
                //
                // On this form the page is white and so is half the room: the
                // outline alone leaves the user guessing which white thing the
                // app locked on.  Masking the outside makes the answer visible
                // as a shape rather than as a line, and it is drawn with the
                // same four points the detector produced -- nothing is
                // approximated.
                val outside = androidx.compose.ui.graphics.Path().apply {
                    fillType = PathFillType.EvenOdd
                    addRect(Rect(0f, 0f, size.width, size.height))
                    moveTo(quad[0], quad[1])
                    lineTo(quad[2], quad[3])
                    lineTo(quad[4], quad[5])
                    lineTo(quad[6], quad[7])
                    close()
                }
                drawPath(path = outside, color = Color(0x59000000))
                val path = androidx.compose.ui.graphics.Path().apply {
                    moveTo(quad[0], quad[1])
                    lineTo(quad[2], quad[3])
                    lineTo(quad[4], quad[5])
                    lineTo(quad[6], quad[7])
                    close()
                }
                // Three claims, three looks, and the user must be able to tell
                // them apart without reading anything:
                //
                //  * **green, solid** -- measured paper, gate passed: aim at it
                //    and the shutter (auto or by hand) will read it;
                //  * **amber, dashed** -- a quad was measured, but either it was
                //    inferred from the printed table (not the page edge) or the
                //    paper gate says it is not paper.  It still moves with the
                //    camera, because a box the user can see and correct is worth
                //    more than no box at all;
                //  * **green, solid, corners placed by the user** -- measured, by
                //    them.
                // Manual corners are the user's own measurement: always solid.
                val claim = if (manualQuad != null) {
                    LiveClaim.MEASURED
                } else {
                    LiveClaimRules.of(
                        hasQuad = true,
                        kind = overlay.documentKind,
                        estimated = overlay.documentEstimated,
                        gateOk = overlay.documentValid
                    )
                }
                val untrusted = claim != LiveClaim.MEASURED
                drawPath(
                    path = path,
                    color = if (untrusted) OverlayColors.caution else OverlayColors.ready,
                    style = Stroke(
                        width = 4f,
                        pathEffect = if (untrusted) {
                            PathEffect.dashPathEffect(floatArrayOf(16f, 11f))
                        } else {
                            null
                        }
                    )
                )
                // Corner ticks: a bare quad reads as a rectangle someone drew;
                // marked corners read as a measurement.
                for (i in 0 until 4) {
                    val at = Offset(quad[i * 2], quad[i * 2 + 1])
                    if (adjusting) {
                        drawCircle(color = Color(0xCC000000), radius = 17f, center = at)
                    }
                    drawCircle(
                        color = if (untrusted) OverlayColors.caution else OverlayColors.ready,
                        radius = if (adjusting) 12f else 7f,
                        center = at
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
                    color = OverlayColors.detecting,
                    style = Stroke(width = 3f)
                )
            }

            // ---- tap-to-focus ring ----------------------------------------
            focusPoint?.let { p ->
                drawCircle(
                    color = OverlayColors.ready,
                    radius = 30f,
                    center = p,
                    style = Stroke(width = 3f)
                )
                drawCircle(color = OverlayColors.ready.copy(alpha = 0.53f), radius = 4f, center = p)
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
            ScanStage.READY -> OverlayColors.ready
            ScanStage.TABLE_FOUND, ScanStage.DOCUMENT_FOUND -> OverlayColors.detecting
            else -> Color.White
        }
        Text(
            status,
            color = statusColor,
            textAlign = TextAlign.Center,
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.align(Alignment.TopCenter).padding(top = 52.dp, start = 24.dp, end = 24.dp)
        )
        if (overlay.documentEstimated) {
            Text(
                "کادر خط‌چین: لبهٔ برگه دیده نشد؛ از روی جدول تخمین زده شد",
                color = OverlayColors.caution,
                textAlign = TextAlign.Center,
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.align(Alignment.TopCenter)
                    .padding(top = 126.dp, start = 20.dp, end = 20.dp)
            )
        }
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
                color = OverlayColors.detecting,
                textAlign = TextAlign.Center,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.align(Alignment.TopCenter).padding(top = 78.dp)
            )
        }
        // Paper size, as a *family* with the number of sizes that fit.
        //
        // A0..A6 share one aspect ratio, so the honest live answer is "خانوادهٔ A"
        // and how many sizes match; naming A4 from one frame would be a guess
        // dressed as a measurement, which is exactly what PaperSize refuses to do.
        val quadAspect = overlay.frameQuad?.let { PaperSize.quadRatio(it) } ?: 0.0
        if (quadAspect > 1.0) {
            val paper = PaperSize.estimate(quadAspect)
            val first = paper.candidates.firstOrNull()?.spec
            val label = when {
                first == null -> "نامشخص"
                paper.needsChoice -> "خانوادهٔ ${first.family.name.let { if (it == "A_SERIES") "A" else first.label }}"
                else -> first.label
            }
            Text(
                "اندازهٔ احتمالی: $label" +
                    if (paper.needsChoice) " (${PersianText.toPersianDigits(paper.candidates.size.toString())} اندازه)" else "",
                color = Color(0xCCFFFFFF),
                textAlign = TextAlign.Center,
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.align(Alignment.TopCenter).padding(top = 172.dp)
            )
        }
        // Level guidance, secondary and always available: the outline coming
        // from detection is the primary signal, and the phone can still be
        // crooked inside a perfectly detected sheet.
        Text(
            level.hintFa(overlay.documentQuad != null),
            color = if (level.isLevel) OverlayColors.ready else Color(0xCCFFFFFF),
            textAlign = TextAlign.Center,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.align(Alignment.TopCenter).padding(top = 100.dp, start = 24.dp, end = 24.dp)
        )

        // ---- measured capture quality, in words --------------------------
        //
        // The level sensor was the only quality signal this screen had.  A
        // frame can be level and still be unusable, and each defect needs a
        // different action from the user, so each is named separately rather
        // than folded into one score.
        val q = overlay.quality
        // Detection state, said in words as well as drawn.  A shape alone does
        // not tell the user whether the app is *looking* or has found something
        // it will refuse; the two need different actions.
        val claimNow = if (manualQuad != null) {
            LiveClaim.MEASURED
        } else {
            LiveClaimRules.of(
                hasQuad = overlay.documentQuad != null,
                kind = overlay.documentKind,
                estimated = overlay.documentEstimated,
                gateOk = overlay.documentValid
            )
        }
        val searchHint = when {
            claimNow == LiveClaim.SEARCHING ->
                "در جست‌وجوی برگه… (قاب را روی برگه بگیرید)"
            claimNow == LiveClaim.GUESSED && !adjusting ->
                "کادر روی برگه نیست — «تنظیم دستی» را بزنید"
            else -> null
        }
        if (searchHint != null) {
            Text(
                searchHint,
                color = OverlayColors.caution,
                textAlign = TextAlign.Center,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 76.dp, start = 24.dp, end = 24.dp)
            )
        }
        val qualityHint = when {
            overlay.motion > ScanQuality.MOTION_MEAN -> "گوشی حرکت می‌کند؛ ثابت نگه دارید"
            q == null -> null
            q.isBlurry -> q.hintFa
            q.isTooDark -> q.hintFa
            q.hasGlare -> q.hintFa
            q.isUneven -> q.hintFa
            q.paperShare > 0.93 -> "برگه کل کادر را پر کرده؛ کمی عقب‌تر بگیرید"
            else -> null
        }
        if (qualityHint != null) {
            Text(
                qualityHint,
                color = OverlayColors.caution,
                textAlign = TextAlign.Center,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 124.dp, start = 24.dp, end = 24.dp)
            )
        }
        if (zoomRatio > 1.05f) {
            Text(
                "بزرگ‌نمایی ${"%.1f".format(zoomRatio)}×",
                color = Color(0xCCFFFFFF),
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.align(Alignment.TopCenter).padding(top = 148.dp)
            )
        }

        // What the shutter is doing, or why it is unavailable.  Placed under
        // the button because that is where the user is looking when they press
        // it, and shown even when idle so a failure is never a silent no-op.
        val shutterHint = when {
            busy -> captureStage ?: "در حال گرفتن عکس…"
            // While the stability timer runs the user is told to hold, in
            // seconds, rather than being left to guess why the shutter has not
            // fired yet.  This is the sentence the screenshots are missing.
            autoCaptureOn && autoStatus.blocker == AutoCapture.Blocker.COUNTDOWN ->
                "ثابت نگه دارید… ${"%.1f".format(autoStatus.countdownRemainingMs / 1000.0)} ثانیه"
            cameraState == CameraState.Type.CLOSED -> "دوربین آماده نیست؛ یک لحظه صبر کنید"
            // The auto-capture readiness is stated in words, with the reason it
            // is not firing.  "Auto capture is on" and nothing else leaves the
            // user waiting for a shutter that will never press itself.
            autoCaptureOn -> when (autoStatus.blocker) {
                null -> "عکس خودکار: آماده"
                AutoCapture.Blocker.COUNTDOWN ->
                    "عکس خودکار: ${"%.1f".format(autoStatus.countdownRemainingMs / 1000.0)} ثانیه…"
                AutoCapture.Blocker.MOVING ->
                    "عکس خودکار: ثابت نگه دارید (${PersianText.toPersianDigits(autoStatus.stableFrames.toString())}/۵)"
                AutoCapture.Blocker.BLURRY -> "عکس خودکار: تصویر تار است"
                AutoCapture.Blocker.TOO_DARK -> "عکس خودکار: نور کم است"
                AutoCapture.Blocker.TOO_BRIGHT -> "عکس خودکار: نور زیاد است"
                AutoCapture.Blocker.COOLDOWN -> "عکس خودکار: عکس گرفته شد"
                AutoCapture.Blocker.NO_DOCUMENT -> "عکس خودکار: برگه را در کادر بیاورید"
                AutoCapture.Blocker.SMALL -> "عکس خودکار: دورتر بروید تا برگه کامل دیده شود"
            }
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
                        color = OverlayColors.detecting,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
            // The way out of a slow capture.  A button that stays disabled for
            // twenty seconds on a phone that is merely slow is the reason
            // people kill the app; this cancels the wait, not the photo.
            if (slowCapture) {
                Spacer(Modifier.size(6.dp))
                TextButton(
                    onClick = {
                        AppLog.add("عکس: کاربر انتظار را لغو کرد (مرحله «${captureStage ?: "?"}»)")
                        busy = false
                        captureStage = null
                        slowCapture = false
                    }
                ) {
                    Text("لغو انتظار", color = OverlayColors.caution)
                }
            }
            // A camera that failed to bind stays failed until the process is
            // restarted, unless it is rebound.  This is that rebind.
            if (bindFailed && !busy) {
                Spacer(Modifier.size(6.dp))
                TextButton(
                    onClick = {
                        AppLog.add("دوربین: راه‌اندازی دوباره به درخواست کاربر")
                        bindFailed = false
                        rebindTick++
                    }
                ) {
                    Text("راه‌اندازی دوبارهٔ دوربین", color = OverlayColors.detecting)
                }
            }
        }

        // The manual-corner escape hatch, from two places: the «تنظیم دستی» label
        // in the top bar and the disc beside the shutter.  One lambda, so the two
        // cannot disagree -- and so the *seed* is always the same: the live
        // outline when the detector has one, a guide rectangle when it has
        // nothing, which is exactly the case this button exists for.
        val toggleAdjust: () -> Unit = {
            if (adjusting) {
                adjusting = false
                dragCorner = -1
                AppLog.add(
                    "گوشه‌ها: تنظیم تمام شد — " +
                        (manualQuad?.let { ManualCorners.describe(it) } ?: "بدون کادر")
                )
            } else {
                val seed = overlay.documentQuad?.copyOf()
                    ?: ManualCorners.guideRect(
                        analyzer.widgetWidth.toFloat().coerceAtLeast(1f),
                        analyzer.widgetHeight.toFloat().coerceAtLeast(1f)
                    )
                manualQuad = seed
                adjusting = true
                dragCorner = -1
                AppLog.add("گوشه‌ها: تنظیم دستی شروع شد — " + ManualCorners.describe(seed))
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
            // Readiness is the analyser's measured quality (focus, light,
            // glare, shadow, structure), not the level sensor alone: the ring
            // turns green when the frame the OCR pipeline would receive is a
            // good one.
            val readiness = overlay.quality?.readiness ?: 0f
            val readyColor = when {
                readiness >= 0.55f && overlay.motion <= ScanQuality.MOTION_MEAN -> OverlayColors.ready
                readiness >= 0.25f -> OverlayColors.caution
                else -> Color(0x33FFFFFF)
            }
            // The ring around the shutter carries the auto-capture timer: it
            // fills as the page stays still and closes when the shutter fires.
            // A countdown the user cannot see is a countdown they will interrupt
            // by pressing the button (or by moving, which is worse).
            val autoTotalMs = 1500f
            val ringProgress = when {
                autoCaptureOn && autoStatus.blocker == AutoCapture.Blocker.COUNTDOWN ->
                    1f - (autoStatus.countdownRemainingMs / autoTotalMs).coerceIn(0f, 1f)
                autoCaptureOn && autoStatus.ready -> 1f
                else -> (readiness * 0.5f).coerceIn(0f, 0.5f)
            }
            Box(Modifier.size(84.dp), contentAlignment = Alignment.Center) {
                Canvas(Modifier.fillMaxSize()) {
                    val stroke = 4.dp.toPx()
                    val inset = stroke / 2f
                    drawCircle(
                        color = Color(0x40FFFFFF),
                        radius = (size.minDimension - stroke) / 2f,
                        style = Stroke(width = stroke)
                    )
                    drawArc(
                        color = readyColor,
                        startAngle = -90f,
                        sweepAngle = 360f * ringProgress,
                        useCenter = false,
                        topLeft = Offset(inset, inset),
                        size = androidx.compose.ui.geometry.Size(
                            size.width - stroke, size.height - stroke
                        ),
                        style = Stroke(width = stroke, cap = StrokeCap.Round)
                    )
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
                    onClick = shoot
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
            }
            // The opposite corner from the gallery shortcut, and the same
            // affordance CamScanner puts there: when the detector has nothing to
            // show, the user's next move is to place the corners themselves.  It
            // is amber while there is no outline, so it reads as "this is what
            // to do" rather than as another icon in a row.
            Box(
                Modifier
                    .size(52.dp)
                    .background(
                        if (overlay.documentQuad == null) Color(0x33FFB300) else Color(0x33FFFFFF),
                        CircleShape
                    ),
                contentAlignment = Alignment.Center
            ) {
                IconButton(onClick = toggleAdjust) {
                    Icon(
                        Icons.Default.CropFree,
                        contentDescription = "تنظیم دستی گوشه‌ها",
                        tint = if (adjusting) OverlayColors.ready
                        else if (overlay.documentQuad == null) OverlayColors.caution
                        else Color.White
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
        // Flash is three states, because a document scanner needs all three:
        // off (a well-lit desk), auto (the phone decides for the capture only),
        // and torch (the light must stay on while the user frames the page).
        // A single on/off torch, which is what this screen had, cannot express
        // "flash when you take the picture" at all.
        Row(Modifier.align(Alignment.TopEnd).padding(6.dp)) {
            // The escape hatch, always available: when no edge can be measured
            // the user places the corners, and the crop then uses them.
            TextButton(onClick = toggleAdjust) {
                Text(
                    if (adjusting) "پایان" else "تنظیم دستی",
                    color = if (adjusting) OverlayColors.ready else Color.White
                )
            }
            IconButton(
                onClick = { flashMode = (flashMode + 1) % 3 },
                modifier = Modifier.size(48.dp)
            ) {
                Icon(
                    if (flashMode == 0) Icons.Default.FlashOff else Icons.Default.FlashOn,
                    contentDescription = when (flashMode) {
                        0 -> "فلاش: خاموش"
                        1 -> "فلاش: خودکار"
                        else -> "فلاش: روشن (چراغ)"
                    },
                    tint = if (flashMode == 0) Color.White else OverlayColors.detecting
                )
            }
            IconButton(
                onClick = {
                    lensBack = !lensBack
                    rebindTick++
                    AppLog.add("دوربین: تغییر لنز به ${if (lensBack) "عقب" else "جلو"}")
                },
                modifier = Modifier.size(48.dp)
            ) {
                Icon(
                    Icons.Default.Cameraswitch,
                    contentDescription = "دوربین جلو/عقب",
                    tint = Color.White
                )
            }
            IconButton(
                onClick = { autoCaptureOn = !autoCaptureOn },
                modifier = Modifier.size(48.dp)
            ) {
                Icon(
                    if (autoCaptureOn) Icons.Default.Timer else Icons.Default.TimerOff,
                    contentDescription = if (autoCaptureOn) "عکس خودکار: روشن" else "عکس خودکار: خاموش",
                    tint = if (autoCaptureOn) OverlayColors.ready else Color.White
                )
            }
        }
    }
}

/**
 * Decode a captured JPEG at the width the heap can afford, and return it as a
 * rotated greyscale page.
 *
 * Three allocations used to exist for every press and only one of them is
 * needed: the full-size decode (`BitmapFactory` of a 4080x3060 JPEG is 49 MB),
 * the rotated copy (`Bitmap.createBitmap` with a matrix is another 49 MB), and
 * the greyscale page.  The first is avoided by decoding *to* the working size
 * (API 28+ `ImageDecoder.setTargetSize`, else `inSampleSize` + one scale), the
 * second by rotating during the row-by-row conversion
 * ([ImageOps.rotationDestFor]).  What is left is one bitmap at the working size
 * and the page itself.
 */
private fun jpegToGray(bytes: ByteArray, rotation: Int): Gray {
    if (bytes.isEmpty()) throw IllegalStateException("تصویر دوربین خالی بود")
    val maxHeap = Runtime.getRuntime().maxMemory()
    // Header only: `inJustDecodeBounds` fills the size without allocating the
    // pixels, which is exactly what the budget needs to know beforehand.
    val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
    android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    val srcW = bounds.outWidth
    val srcH = bounds.outHeight
    if (srcW <= 0 || srcH <= 0) throw IllegalStateException("ابعاد تصویر دوربین خوانده نشد")
    var width = CaptureBudget.workingWidth(maxHeap, srcW, srcH)
    AppLog.add(CaptureBudget.describe(maxHeap, srcW, srcH, width))
    // The budget is an estimate.  If the real allocation still fails, halve the
    // width and try once more instead of taking the app down with it: a slightly
    // coarser page is a page, an OutOfMemoryError in the capture path is the
    // "it froze and I had to clear the cache" report.
    while (true) {
        try {
            val bitmap = decodeAtWidth(bytes, width, srcW, srcH)
            try {
                return bitmapToGrayRotated(bitmap, rotation)
            } finally {
                if (!bitmap.isRecycled) bitmap.recycle()
            }
        } catch (o: OutOfMemoryError) {
            if (width <= CaptureBudget.MIN_WIDTH) throw o
            val next = (width / 2).coerceAtLeast(CaptureBudget.MIN_WIDTH)
            AppLog.add("عکس: حافظه برای عرض ${width}px کافی نبود؛ تلاش دوباره با ${next}px")
            width = next
        }
    }
}

/** Decode [bytes] so its width is about [width], without ever holding the full frame. */
private fun decodeAtWidth(bytes: ByteArray, width: Int, srcW: Int, srcH: Int): android.graphics.Bitmap {
    val targetH = (srcH.toDouble() * width / srcW).roundToInt().coerceAtLeast(1)
    if (android.os.Build.VERSION.SDK_INT >= 28) {
        val source = android.graphics.ImageDecoder.createSource(java.nio.ByteBuffer.wrap(bytes))
        return android.graphics.ImageDecoder.decodeBitmap(source) { decoder, _, _ ->
            decoder.setTargetSize(width, targetH)
            decoder.allocator = android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE
        }
    }
    // API 26-27: power-of-two subsampling (the decoder's only cheap control),
    // then one bilinear scale to the exact working width.
    var sample = 1
    while (srcW / (sample * 2) >= width) sample *= 2
    val opts = android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }
    val sampled = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        ?: throw IllegalStateException("رمزگشایی تصویر دوربین ناموفق بود")
    if (sampled.width <= width) return sampled
    val scaled = android.graphics.Bitmap.createScaledBitmap(sampled, width, targetH, true)
    if (scaled !== sampled) sampled.recycle()
    return scaled
}

/**
 * Greyscale conversion that applies the capture rotation on the way through.
 *
 * One source row of packed ARGB is alive at a time, and the destination is the
 * greyscale page, so the peak is the bitmap plus the page.
 */
private fun bitmapToGrayRotated(src: android.graphics.Bitmap, rotation: Int): Gray {
    val size = ImageOps.rotatedSize(src.width, src.height, rotation)
    val out = Gray.of(size[0], size[1])
    val row = IntArray(src.width)
    for (y in 0 until src.height) {
        src.getPixels(row, 0, src.width, 0, y, src.width, 1)
        for (x in 0 until src.width) {
            val p = row[x]
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF
            val v = ((r * 299 + g * 587 + b * 114) / 1000).toByte()
            val d = ImageOps.rotationDestFor(x, y, src.width, src.height, rotation)
            out.data[d[1] * size[0] + d[0]] = v
        }
    }
    return out
}

/**
 * The preview's locked quad in capture coordinates, or null.
 *
 * The analyser works on a rotated, downscaled copy of the same scene, so the
 * mapping is a pure scale: both are upright and both have the sensor's aspect
 * ratio.  A hint whose frame is a different aspect (a future 16:9 analysis
 * stream) is dropped rather than stretched — a wrong hint is worse than none,
 * because the scanner validates it against the pixels and a bad one only costs
 * a rejected candidate.
 */
private const val CORNER_GRAB_PX = 64f

private fun hintQuad(
    overlay: ScanOverlay,
    captureW: Int,
    captureH: Int,
    manualWidget: FloatArray? = null,
    widgetW: Int = 0,
    widgetH: Int = 0
): DocumentDetector.Quad? {
    // A corner the user dragged is known in *widget* coordinates (the preview
    // box), while the pipeline works in the analyser's frame.  The map between
    // the two is fitted from the detected quad, which is known in both; when
    // there is no detected quad to fit against, the frame and the widget share
    // an aspect ratio and a pure scale is right.
    val manualFrame = when {
        manualWidget == null -> null
        overlay.frameQuad != null && overlay.documentQuad != null ->
            QuadAffine.manualToFrame(overlay.frameQuad!!, overlay.documentQuad!!, manualWidget)
        widgetW > 0 && widgetH > 0 && overlay.frameW > 0 && overlay.frameH > 0 ->
            QuadAffine.scaleTo(
                manualWidget,
                overlay.frameW.toFloat() / widgetW,
                overlay.frameH.toFloat() / widgetH
            )
        else -> null
    }
    if (manualFrame != null) {
        AppLog.add("برش: گوشه‌های دستی — " + ManualCorners.describe(manualFrame))
    }
    val q = manualFrame ?: overlay.frameQuad ?: return null
    if (overlay.frameW <= 0 || overlay.frameH <= 0) return null
    // The stage gate is about a search that has not finished; corners placed by
    // the user are an answer, not a guess, so they are used regardless.
    if (manualFrame == null && overlay.stage == ScanStage.SEARCHING_DOCUMENT) return null
    // The analysis frame and the still rarely have the same aspect ratio on a
    // real phone (the device log shows 1088x1088 against 4080x3060), and the old
    // code discarded the hint whenever they differed — so a locked preview never
    // helped the capture at all.  CaptureGeometry maps it instead, and
    // PageLocator still validates the result before using it.
    val mapped = ir.atieh.formocr.pipeline.CaptureGeometry.mapFrameQuad(
        floatArrayOf(q[0], q[2], q[4], q[6]),
        floatArrayOf(q[1], q[3], q[5], q[7]),
        overlay.frameW,
        overlay.frameH,
        captureW,
        captureH
    ) ?: return null
    val quad = mapped.first
    if (!ir.atieh.formocr.pipeline.ImageOps.isConvexQuad(quad.x, quad.y)) return null
    AppLog.add("عکس: ${mapped.second.noteFa} — " + ir.atieh.formocr.pipeline.CaptureGeometry
        .describe(overlay.frameW, overlay.frameH, captureW, captureH))
    return quad
}
