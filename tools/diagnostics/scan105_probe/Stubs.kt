package ir.atieh.formocr.pipeline
object AppLog { fun add(s:String,t:Throwable?=null) { println(s) } }
class DigitRecognizer { companion object { const val INPUT_H=32;const val INPUT_W=128 }; data class Reading(val text:String,val confidence:Float); fun recognize(a:FloatArray):Reading?=null }
class TextEngine { fun readLine(g:Gray):String?=null }
object OpenCvGridThresholds { fun each(page:Gray,consume:(String,Gray)->Unit) {} }
