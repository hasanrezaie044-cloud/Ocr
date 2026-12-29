package ir.atieh.formocr.pipeline

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.json.JSONObject
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class Form94RegressionTest {
 @Test fun replayBothPhysicalFormsWithActualNativeEngines() {
  check(org.opencv.android.OpenCVLoader.initLocal())
  val inst=InstrumentationRegistry.getInstrumentation()
  val assets=inst.context.assets
  val target=inst.targetContext
  val data=File(target.filesDir,"regression94/tessdata").also{it.mkdirs()}
  target.assets.open("tessdata/fas.traineddata").use{input->File(data,"fas.traineddata").outputStream().use{input.copyTo(it)}}
  val chars=requireNotNull(TextEngine.openSingleChar(data.parent!!,"fas"))
  val line=requireNotNull(TextEngine.open(data.parent!!,"fas"))
  val model=DigitRecognizer(target)
  assertTrue(model.available)
  val date=DateReader(line,model,chars)
  val ctor=NumericReader::class.java.constructors.firstOrNull{it.parameterTypes.size==2 && it.parameterTypes[1]==TextEngine::class.java}
  val numeric=if(ctor!=null)ctor.newInstance(model,chars) as NumericReader else NumericReader(model)
  val cases=JSONObject(assets.open("manifest.json").bufferedReader().use{it.readText()}).getJSONArray("cases")
  assertEquals(240,cases.length())
  val output=JSONArray()
  for(i in 0 until cases.length()) {
   val entry=cases.getJSONObject(i)
   val bytes=assets.open(entry.getString("path")).use{it.readBytes()}
   val sha=java.security.MessageDigest.getInstance("SHA-256").digest(bytes).joinToString(""){"%02x".format(it.toInt()and 255)}
   assertEquals(entry.getString("sha256"),sha)
   var at=0
   fun lineHeader():String{val start=at;while(bytes[at].toInt()!=10)at++;return String(bytes,start,at++-start)}
   require(lineHeader()=="P5");val dims=lineHeader().trim().split(Regex("\\s+")).map{it.toInt()};require(lineHeader()=="255")
   val gray=Gray(dims[0],dims[1],bytes.copyOfRange(at,bytes.size))
   val key=entry.getString("column");val col=TableColumn.fromKey(key);val row=entry.getInt("row")
   val result=if(key=="date")date.read(gray,col,row).value else numeric.read(gray,col,row).value
   output.put(JSONObject().put("form",entry.getString("form")).put("row",row).put("column",key)
      .put("value",PersianText.toAsciiDigits(result?.normalized.orEmpty())).put("phone93",entry.getString("phone93"))
      .put("note",result?.note.orEmpty()))
  }
  File(target.filesDir,"regression94.json").writeText(output.toString(2))
  println("REGRESSION94 cases=${output.length()}; output=files/regression94.json; reviewed development forms, not a blind test")
 }
}
