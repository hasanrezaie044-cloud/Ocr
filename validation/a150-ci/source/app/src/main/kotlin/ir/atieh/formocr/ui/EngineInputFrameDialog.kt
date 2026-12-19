package ir.atieh.formocr.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import ir.atieh.formocr.pipeline.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import kotlin.math.*

@Composable
fun EngineInputFrameDialog(source: Gray, rotation: Int, onDismiss: () -> Unit,
    onApply: (EngineInputFrame) -> Unit) {
    var page by remember(source,rotation) { mutableStateOf<Gray?>(null) }
    var automatic by remember { mutableStateOf(true) }
    var autoFrame by remember(source,rotation) { mutableStateOf<EngineInputFrame?>(null) }
    var busy by remember(source,rotation) { mutableStateOf(true) }
    var message by remember { mutableStateOf("در حال تشخیص جدول…") }
    var width by remember { mutableStateOf("۲۰۰۰") }
    var height by remember { mutableStateOf("۲۸۰۰") }
    var zoom by remember { mutableStateOf(1f) }
    var cx by remember { mutableStateOf(.5f) }
    var cy by remember { mutableStateOf(.5f) }
    LaunchedEffect(source,rotation) {
        val rotated = withContext(Dispatchers.Default) {
            if (rotation == 0) source else ImageOps.rotateRightAngle(source,rotation)
        }
        page = rotated
        autoFrame = withContext(Dispatchers.Default) {
            try { EngineInputFrame.automatic(rotated) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { AppLog.add("کادر خودکار ناموفق",e); null }
        }
        busy = false
        message = if (autoFrame != null) "جدول شناسایی شد؛ کادر را قبل از تأیید بررسی کنید."
            else "تشخیص مطمئن نبود؛ حالت دستی را انتخاب کنید."
    }
    val current = page
    val frame = if (automatic) autoFrame else current?.let {
        EngineInputFrame.manual(it.w,it.h,PersianText.toAsciiDigits(width).toIntOrNull() ?: 0,
            PersianText.toAsciiDigits(height).toIntOrNull() ?: 0,zoom,cx,cy)
    }
    val activeFrame by rememberUpdatedState(frame)
    val bitmap = remember(current) { current?.previewBitmap(1600) }
    Dialog(onDismissRequest=onDismiss,properties=DialogProperties(usePlatformDefaultWidth=false, decorFitsSystemWindows=false)) {
        val density=LocalDensity.current
        val systemBottomPx=WindowInsets.safeDrawing.getBottom(density)
        val systemBottomDp=with(density) { systemBottomPx.toDp().value }
        val extraBottom=EngineFrameFooterPolicy.extraBottomDp(systemBottomDp).dp
        BoxWithConstraints(Modifier.fillMaxSize().background(Color(0xff101b19))
            .windowInsetsPadding(WindowInsets.safeDrawing).imePadding()
            .padding(start=12.dp,end=12.dp,top=8.dp,bottom=8.dp+extraBottom)
            .testTag("engine-frame-safe-content")) {
        // On small screens / with the keyboard visible, scroll the controls,
        // not the action bar. The canvas receives only the remaining height.
        val controlsMaxHeight=(maxHeight*.30f).coerceIn(64.dp,210.dp)
        Column(Modifier.fillMaxSize()) {
            Text("کادر ورودی موتور",color=Color.White,style=MaterialTheme.typography.titleLarge)
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                FilterChip(selected=automatic,onClick={automatic=true},label={Text("خودکار")})
                FilterChip(selected=!automatic,onClick={automatic=false},label={Text("دستی")})
            }
            Column(Modifier.heightIn(max=controlsMaxHeight).verticalScroll(rememberScrollState())) {
                Text(if (automatic) message else "عکس را داخل قاب جابه‌جا کنید؛ با دو انگشت بزرگ‌نمایی کنید.",color=Color.White)
                if (!automatic) {
                    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(width,{width=PersianText.toPersianDigits(it.filter { c -> PersianText.isDigit(c) }.take(4))},
                            label={Text("عرض پیکسل")},singleLine=true,modifier=Modifier.weight(1f),
                            keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Number),
                            colors=OutlinedTextFieldDefaults.colors(focusedTextColor=Color.White,unfocusedTextColor=Color.White,focusedLabelColor=Color.White,unfocusedLabelColor=Color.LightGray))
                        OutlinedTextField(height,{height=PersianText.toPersianDigits(it.filter { c -> PersianText.isDigit(c) }.take(4))},
                            label={Text("ارتفاع پیکسل")},singleLine=true,modifier=Modifier.weight(1f),
                            keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Number),
                            colors=OutlinedTextFieldDefaults.colors(focusedTextColor=Color.White,unfocusedTextColor=Color.White,focusedLabelColor=Color.White,unfocusedLabelColor=Color.LightGray))
                    }
                    Row(horizontalArrangement=Arrangement.spacedBy(4.dp)) {
                        TextButton(onClick={width="۱۶۰۰";height="۲۲۴۰";zoom=1f;cx=.5f;cy=.5f}) { Text("سبک") }
                        TextButton(onClick={width="۲۰۰۰";height="۲۸۰۰";zoom=1f;cx=.5f;cy=.5f}) { Text("متعادل") }
                        TextButton(onClick={width="۲۲۰۰";height="۳۱۰۰";zoom=1f;cx=.5f;cy=.5f}) { Text("جزئیات") }
                        TextButton(onClick={
                            current?.let { original ->
                                val limit=min(1.0,min(3200.0/max(original.w,original.h),sqrt(8_000_000.0/(original.w.toDouble()*original.h))))
                                width=PersianText.toPersianDigits((original.w*limit).roundToInt().coerceAtLeast(640).toString())
                                height=PersianText.toPersianDigits((original.h*limit).roundToInt().coerceAtLeast(640).toString())
                            }
                            zoom=1f;cx=.5f;cy=.5f
                        }) { Text("کامل") }
                    }
                    Slider(value=zoom,onValueChange={zoom=it},valueRange=1f..4f)
                }
                Text("اندازه‌ها سقف خروجی‌اند؛ بزرگ‌نمایی مصنوعی انجام نمی‌شود. فقط داخل قاب فرستاده می‌شود؛ مراقب حذف ردیف‌ها باشید.",color=Color(0xffffd989),style=MaterialTheme.typography.labelSmall)
                if (frame != null) Text("خروجی واقعی: "+PersianText.toPersianDigits("${frame.outputWidth} × ${frame.outputHeight}"),color=Color.White)
                else if (!busy && !automatic) Text("عرض و ارتفاع: ۶۴۰ تا ۳۲۰۰؛ حداکثر هشت میلیون پیکسل",color=Color(0xffffd989))
            }
            Canvas(Modifier.weight(1f).fillMaxWidth().clipToBounds().pointerInput(current,automatic) {
                if (!automatic && current != null) detectTransformGestures { _,pan,factor,_ ->
                    val frame = activeFrame ?: return@detectTransformGestures
                    val fit = min(size.width*.90f/(frame.right-frame.left),size.height*.90f/(frame.bottom-frame.top))
                    zoom=(zoom*factor).coerceIn(1f,4f)
                    cx=((frame.left+frame.right)/2f/current.w-pan.x/fit/current.w).coerceIn(0f,1f)
                    cy=((frame.top+frame.bottom)/2f/current.h-pan.y/fit/current.h).coerceIn(0f,1f)
                }
            }) {
                if (bitmap != null && current != null) {
                    val chosen = frame ?: EngineInputFrame(current.w,current.h,0,0,current.w,current.h,current.w,current.h)
                    val cw=chosen.right-chosen.left; val ch=chosen.bottom-chosen.top
                    val scale=min(size.width*.90f/cw,size.height*.90f/ch)
                    val fw=cw*scale;val fh=ch*scale
                    val x=(size.width-fw)/2;val y=(size.height-fh)/2
                    drawImage(bitmap,dstOffset=IntOffset((x-chosen.left*scale).roundToInt(),(y-chosen.top*scale).roundToInt()),
                        dstSize=IntSize(max(1,(current.w*scale).roundToInt()),max(1,(current.h*scale).roundToInt())))
                    val shade=Color.Black.copy(alpha=.65f)
                    drawRect(shade,Offset.Zero,Size(size.width,y))
                    drawRect(shade,Offset(0f,y+fh),Size(size.width,max(0f,size.height-y-fh)))
                    drawRect(shade,Offset(0f,y),Size(x,fh))
                    drawRect(shade,Offset(x+fw,y),Size(max(0f,size.width-x-fw),fh))
                    drawRect(if(automatic) Color(0xff43dfbb) else Color.Yellow,Offset(x,y),Size(fw,fh),style=Stroke(3.dp.toPx()))
                }
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            Row(modifier=Modifier.fillMaxWidth().background(Color(0xff101b19)).padding(top=12.dp,bottom=8.dp).testTag("engine-frame-actions"),
                horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                OutlinedButton(onClick=onDismiss,modifier=Modifier.weight(1f).heightIn(min=56.dp)) { Text("لغو") }
                Button(onClick={frame?.let(onApply)},enabled=!busy && frame != null,modifier=Modifier.weight(1f).heightIn(min=56.dp)) { Text("اعمال کادر") }
            }
            Text("پس از اعمال، صفحه را بازبینی و دکمهٔ خواندن را بزنید.",color=Color.White,style=MaterialTheme.typography.labelSmall)
        }
        }
    }
}
