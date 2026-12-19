package ir.atieh.formocr.safety

import ir.atieh.formocr.pipeline.Gray
import ir.atieh.formocr.pipeline.LineReader
import ir.atieh.formocr.data.FormDatabase
import androidx.room.*
import kotlinx.coroutines.*
import org.json.JSONObject
import java.security.MessageDigest

@Entity(tableName="safety_capture_links")
data class CaptureLink(@PrimaryKey val runId:String,val recordId:Long)
@Dao interface CaptureDao {
 @Insert suspend fun link(value:CaptureLink)
 @Query("SELECT o.* FROM safety_observations o JOIN safety_capture_links l ON o.callId LIKE l.runId || '/%' WHERE l.recordId=:recordId ORDER BY o.callId")
 suspend fun forRecord(recordId:Long):List<RawObservation>
 @Query("SELECT * FROM safety_imports WHERE format='full-zip-merge-marker' ORDER BY at DESC") suspend fun restoreOperations():List<ImportedEvidence>
 @Query("SELECT * FROM safety_imports WHERE digest=:digest") suspend fun evidence(digest:String):ImportedEvidence?
 @Query("SELECT COUNT(*) FROM safety_imports WHERE digest=:digest") suspend fun committed(digest:String):Int
}

/** Synchronous engine-boundary observer, never a new recognizer or decoder.
 * Each observation commits to Room BEFORE returning to fusion/normalization.
 * Sink failure does not alter engine output; it poisons the run, whose record
 * publication is refused. Partial/orphan run evidence remains immutable.
 */
object EvidenceCapture {
 data class Session(val db:FormDatabase,val id:String,val source:String,val models:String,var failure:Throwable?=null,var sequence:Long=0,var row:Int?=null,var column:String?=null)
 private val local=ThreadLocal<Session?>()
 fun <T> run(db:FormDatabase,id:String,source:String,models:String,body:()->T):T {
  check(local.get()==null);val session=Session(db,id,source,models);local.set(session)
  try {val result=body();check(session.failure==null){"Evidence persistence failed; scan not published"};return result}finally{local.remove()}
 }
 fun <T> cell(row:Int,column:String,body:()->T):T {
  val s=local.get()?:return body();val oldRow=s.row;val oldColumn=s.column;s.row=row;s.column=column
  try{return body()}finally{s.row=oldRow;s.column=oldColumn}
 }
 fun bytes(data:ByteArray):String=MessageDigest.getInstance("SHA-256").digest(data).joinToString(""){"%02x".format(it)}
 fun gray(g:Gray)=sha("${g.w}x${g.h}:"+bytes(g.data))
 fun floats(data:FloatArray):String {val b=java.nio.ByteBuffer.allocate(data.size*4).order(java.nio.ByteOrder.BIG_ENDIAN);data.forEach{b.putInt(it.toRawBits())};return bytes(b.array())}
 fun emit(engine:String,stage:String,crop:String,raw:String?,confidence:Float?,details:String="") {
  val s=local.get()?:return
  try {
   val meta=JSONObject().put("run",s.id).put("row",s.row?:JSONObject.NULL).put("column",s.column?:JSONObject.NULL).put("stage",stage).put("details",details).put("models",s.models).put("confidenceBits",confidence?.toRawBits()?.toString()?:JSONObject.NULL).put("thread",Thread.currentThread().name).toString()
   val modelHash=Regex("[0-9a-f]{64}").find(details)?.value
   val observation=RawObservation("${s.id}/${(++s.sequence).toString().padStart(12,'0')}",0,0,engine,modelHash,s.source,crop,raw,confidence,System.currentTimeMillis(),meta)
   runBlocking(Dispatchers.IO){s.db.safetyDao().observation(observation)}
  }catch(t:Exception){s.failure=t}
 }
 fun text(engine:String,stage:String,g:Gray,raw:String?,confidence:Float?,details:String="")=emit(engine,stage,gray(g),raw,confidence,details)
 fun line(engine:String,g:Gray,body:()->LineReader.Scored?):LineReader.Scored? {
  try {val r=body();text(engine,"RETURNED_BEFORE_FUSION",g,r?.text,r?.confidence);return r}
  catch(t:Exception){text(engine,"ENGINE_EXCEPTION",g,null,null,t.javaClass.name);throw t}
 }
}
