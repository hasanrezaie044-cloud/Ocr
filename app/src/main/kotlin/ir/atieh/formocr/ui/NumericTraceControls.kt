package ir.atieh.formocr.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.Switch
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import ir.atieh.formocr.pipeline.NumericTrace
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun NumericTraceControls() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var armed by remember { mutableStateOf(NumericTrace.armed(context)) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) scope.launch {
            busy = true
            try {
                withContext(Dispatchers.IO) { NumericTrace.export(context, uri) }
                message = "بسته ذخیره شد؛ فقط در صورت رضایت، آن را برای بررسی ارسال کنید."
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { message = e.message ?: "خروجی ناموفق بود" }
            finally { busy = false; armed = NumericTrace.armed(context) }
        }
    }
    Column {
        Text("ثبت اختیاری ورودی واقعی مدل ارقام — فقط یک اجرای بعدی دارای جدول")
        Text("بسته شامل تصویر کامل فرم و چند خانه، تانسور و خروجی خواننده است؛ اطلاعات شخصی دارد. فقط محلی در حافظهٔ موقت ذخیره می‌شود و خودکار ارسال یا وارد آموزش نمی‌شود. ثبت تاریخ و متن در این مرحله فعال نیست.")
        Switch(checked = armed, enabled = !busy, onCheckedChange = {
            NumericTrace.arm(context, it); armed = it
            message = if (it) "اکنون یک اسکن تازه انجام دهید؛ سپس برای ذخیرهٔ ZIP به اینجا برگردید." else "ثبت غیرفعال شد."
        })
        OutlinedButton(enabled = !busy, onClick = { export.launch("FormOCR_numeric_trace.zip") }) {
            Text(if (busy) "در حال ذخیره…" else "ذخیرهٔ بستهٔ تشخیص خانه‌ها (ZIP)")
        }
        OutlinedButton(enabled = !busy, onClick = {
            NumericTrace.clear(context)
            armed = false
            message = "ثبت غیرفعال و بسته‌های موقت حذف شدند."
        }) { Text("حذف بسته‌های تشخیصی و غیرفعال‌کردن ثبت") }
        if (message.isNotBlank()) Text(message)
    }
}
