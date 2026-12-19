package ir.atieh.formocr.safety

import androidx.compose.runtime.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import ir.atieh.formocr.FormOcrApp
import ir.atieh.formocr.data.Record
import ir.atieh.formocr.data.Cell
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** Canonical values shown ONLY beside separately labeled original evidence. */
@Composable fun SafetyPanel(record:Record?,cells:List<Cell>) {
 if(record==null||cells.isEmpty())return
 val app=LocalContext.current.applicationContext as FormOcrApp;val scope=rememberCoroutineScope()
 var allEvidence by remember(record.id){mutableStateOf(false)}
 var open by remember(record.id){mutableStateOf(false)}
 var revision by remember(record.id){mutableStateOf(0)}
 var selected by remember(record.id){mutableStateOf(cells.first().id)}
 val cell=cells.firstOrNull{it.id==selected}?:cells.first()
 var value by remember(cell.id){mutableStateOf("")};var actor by remember{mutableStateOf("")};var reason by remember(cell.id){mutableStateOf("")}
 var restoreIds by remember{mutableStateOf(emptyList<String>())}
 var restoreId by remember{mutableStateOf("")}
 val events by remember(record.id){app.database.safetyDao().observeEvents(record.id)}.collectAsState(initial=emptyList())
 var observations by remember(record.id){mutableStateOf(emptyList<RawObservation>())}
 var projection by remember(record.id){mutableStateOf(AcceptedPolicy.Projection(false,cells.map{it.copy(correctedText="",uncertain=true)}))}
 var busy by remember{mutableStateOf(false)};var loaded by remember{mutableStateOf(false)};var notice by remember{mutableStateOf("DRAFT / پیش‌نویس")}
 LaunchedEffect(record.id,revision,selected,events,cells){
  loaded=false
  restoreIds=app.database.captureDao().restoreOperations().map{it.digest.removePrefix("restore-op:")}
  observations=app.database.captureDao().forRecord(record.id)+app.database.safetyDao().observations(record.id)
  value=events.lastOrNull{it.cellId==cell.id}?.value?:""
  projection=withContext(Dispatchers.IO){AcceptedPolicy.project(record,cells,events)}
  loaded=true
 }
 Button(onClick={open=true}){Text(if(projection.final)"رکورد تأییدشده — بازبینی / تاریخچه" else "پیش‌نویس — بازبینی ایمن و مقادیر نهایی")}
 if(!open)return
 fun action(action:String,v:String?){scope.launch{busy=true;notice=runCatching{SafetyRepository(app.database).decide(record.id,cell.id,cellSnapshot(cell),action,v,actor,reason);"ذخیره شد؛ پذیرش رکورد باید تجدید شود"}.getOrElse{it.message?:"خطا"};revision++;busy=false}}
 AlertDialog(onDismissRequest={if(!busy)open=false},confirmButton={TextButton(onClick={open=false},enabled=!busy){Text("بستن")}},title={Text("مقایسه با تصویر اصلی؛ پیشنهاد، تأیید نیست")},text={
  CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl){
   Column(Modifier.heightIn(max=580.dp).verticalScroll(rememberScrollState())) {
    Text(notice)
    cells.forEach{c->val state=projection.cells.first{it.id==c.id};val last=events.lastOrNull{it.cellId==c.id}
     TextButton(onClick={selected=c.id},enabled=!busy){Text("${c.rowIndex} / ${c.columnKey}: "+when{last?.action=="BLANK"->"خالیِ عمدی (ثبت‌شده)";state.effectiveText.isNotEmpty()->state.effectiveText;else->"حل‌نشده"})}
    }
    Text("سلول ${cell.rowIndex}/${cell.columnKey}؛ عدم قطعیت: ${cell.uncertain}; ${cell.note?:""}")
    Text("خروجی انتخاب‌شدهٔ قدیمی (ممکن است تاریخ بازسازی‌شده باشد): ${cell.rawText}")
    Text("پیشنهاد نهایی جدا از موتور: ${cell.normalizedText}; suggestedDate=${cell.suggestedDate}; rawYear=${cell.rawYear}; correctedYear=${cell.correctedYear}")
    val visible=observations.distinctBy{it.callId}.filter{o->allEvidence || o.cellId==cell.id || runCatching{val m=JSONObject(o.provenance);m.optInt("row",-1)==cell.rowIndex&&m.optString("column")==cell.columnKey}.getOrDefault(false)}
    TextButton(onClick={allEvidence=!allEvidence}){Text(if(allEvidence)"فقط شواهد سلول انتخاب‌شده" else "نمایش همهٔ شواهد صفحه؛ بدون انتساب ساختگی")}
    if(visible.isEmpty())Text("شواهد مستقل موتور برای این سلول موجود نیست؛ از متن قدیمی جعل نمی‌شود.")
    visible.forEach{o->Text("${o.engine}\nraw=${o.raw ?: "[NO RESULT]"}\nconfidence=${o.confidence ?: "UNKNOWN"}\nmodel=${o.modelHash?:"UNKNOWN"}\ncrop=${o.crop}\n${o.provenance}")}
    Text("شواهد بدون انتساب سلول/هدر: ${observations.count{o->o.cellId==0L&&runCatching{JSONObject(o.provenance).isNull("row")}.getOrDefault(true)}}؛ برای ممیزی در پشتیبان حفظ شده‌اند.")
    OutlinedTextField(actor,{actor=it},label={Text("بازبین (الزامی)")})
    OutlinedTextField(reason,{reason=it},label={Text("دلیل بازبینی تصویر (الزامی)")})
    OutlinedTextField(value,{value=it},label={Text("مقدار نهایی دستی؛ ارقام فارسی مجازند")})
    val enabled=loaded&&!busy&&actor.isNotBlank()&&reason.isNotBlank()
    Button(onClick={value=cell.normalizedText},enabled=!busy){Text("کپی پیشنهاد برای بررسی — نه پذیرش")}
    Button(onClick={action("CORRECT",value)},enabled=enabled&&value.isNotBlank()){Text("ثبت اصلاح و پذیرش این سلول")}
    Button(onClick={action("BLANK","")},enabled=enabled){Text("تأیید صریح سلول عمداً خالی")}
    Button(onClick={action("REOPEN",null)},enabled=enabled){Text("بازگشایی بدون حذف تاریخچه")}
    Button(onClick={scope.launch{busy=true;notice=runCatching{SafetyRepository(app.database).acceptRecord(record.id,actor,reason);"رکورد کامل تأیید شد"}.getOrElse{it.message?:"پذیرش رد شد"};revision++;busy=false}},enabled=enabled){Text("پذیرش کامل رکورد با تمام سلول‌ها")}
    Text("شناسه‌های بازیابی (از جمله رکوردهای واردشده): ${restoreIds.joinToString()}")
    OutlinedTextField(restoreId,{restoreId=it},label={Text("شناسهٔ عملیات بازیابی برای بازگشت ممیزی‌شده")})
    Button(onClick={scope.launch{busy=true;notice=runCatching{RestoreArchive.rollback(app,restoreId,actor,reason);"فقط رکوردهای دست‌نخوردهٔ همان بازیابی حذف شدند؛ شواهد حفظ شد"}.getOrElse{it.message?:"بازگشت رد شد"};revision++;busy=false}},enabled=enabled&&restoreId.isNotBlank()){Text("بازگشت بازیابی؛ در صورت ویرایش رد می‌شود")}
    Text("تاریخچهٔ کامل و تغییرناپذیر:")
    events.filter{it.cellId==cell.id||it.cellId==0L}.forEach{Text("${it.at} ${it.actor} ${it.action}: [${it.value}] — ${it.reason}")}
   }
  }
 })
}
