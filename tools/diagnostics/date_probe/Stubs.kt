package ir.atieh.formocr.pipeline
object AppLog { fun add(s:String,t:Throwable?=null) { System.err.println(s) } }
object Bridge {
 val process=ProcessBuilder(System.getenv("PROBE_PYTHON"),"tools/diagnostics/date_probe/engines.py").redirectError(ProcessBuilder.Redirect.INHERIT).start()
 val writer=process.outputStream.bufferedWriter();val reader=process.inputStream.bufferedReader()
 fun ask(kind:String,w:Int,h:Int,data:ByteArray):String {
  writer.write("$kind|$w|$h|"+java.util.Base64.getEncoder().encodeToString(data)+"\n");writer.flush()
  return reader.readLine() ?: error("Engine bridge exited")
 }
}
class DigitRecognizer {
 companion object { const val INPUT_H=32;const val INPUT_W=128 }
 data class Reading(val text:String,val confidence:Float)
 fun recognize(a:FloatArray):Reading? {
  val b=java.nio.ByteBuffer.allocate(a.size*4);a.forEach { b.putFloat(it) }
  val s=Bridge.ask("C",128,32,b.array()).split('|');return Reading(s[0],s[1].toFloat())
 }
}
class TextEngine { fun readLine(g:Gray):String?=String(java.util.Base64.getDecoder().decode(Bridge.ask("T",g.w,g.h,g.data))) }
object OpenCvGridThresholds { fun each(page:Gray,consume:(String,Gray)->Unit) {} }
