package ir.atieh.formocr.safety

import androidx.room.*
import ir.atieh.formocr.data.*
import ir.atieh.formocr.pipeline.Column
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import java.security.MessageDigest

@Entity(tableName="safety_events")
data class ReviewEvent(@PrimaryKey(autoGenerate=true) val id:Long=0, val recordId:Long,
 val cellId:Long, val snapshot:String, val action:String, val value:String?,
 val actor:String, val reason:String, val at:Long)
@Entity(tableName="safety_observations")
data class RawObservation(@PrimaryKey val callId:String,val recordId:Long,val cellId:Long,
 val engine:String,val modelHash:String?,val sourceHash:String?,val crop:String?,
 val raw:String?,val confidence:Float?,val at:Long,val provenance:String)
@Entity(tableName="safety_imports")
data class ImportedEvidence(@PrimaryKey val digest:String,val format:String,val payload:String,val at:Long)
@Dao
interface SafetyDao {
 @Query("SELECT * FROM safety_events WHERE recordId=:recordId ORDER BY id") fun observeEvents(recordId:Long):kotlinx.coroutines.flow.Flow<List<ReviewEvent>>
 @Insert suspend fun append(event:ReviewEvent):Long
 @Insert suspend fun observation(observation:RawObservation)
 @Insert(onConflict=OnConflictStrategy.IGNORE) suspend fun archive(evidence:ImportedEvidence):Long
 @Query("SELECT * FROM safety_events WHERE recordId=:recordId ORDER BY id") suspend fun events(recordId:Long):List<ReviewEvent>
 @Query("SELECT * FROM safety_observations WHERE recordId=:recordId ORDER BY callId") suspend fun observations(recordId:Long):List<RawObservation>
}
fun sha(text:String):String = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8)).joinToString(""){"%02x".format(it)}
fun cellSnapshot(cell:Cell)=sha(cell.toString())
object SourceIdentity {
 @Volatile var read:((Record)->String?)?=null
 fun hash(record:Record):String?=read?.invoke(record)
}
fun recordSnapshot(record:Record,cells:List<Cell>,events:List<ReviewEvent>):String = sha((SourceIdentity.hash(record)?:"MISSING_SOURCE")+"\n"+record.toString()+"\n"+cells.sortedBy{it.id}.joinToString("\n")+"\n"+events.filter{it.cellId!=0L}.joinToString("\n"))

fun validCanonical(cell:Cell,value:String):Boolean {
 if(value.isEmpty())return true // Only explicit BLANK supplies empty.
 val column=Column.fromKey(cell.columnKey)?:return false
 val latin=ir.atieh.formocr.pipeline.PersianText.digitsToLatin(value)
 return when(column.kind){
  ir.atieh.formocr.pipeline.ColumnKind.TEXT->value.isNotBlank()
  ir.atieh.formocr.pipeline.ColumnKind.DATE->{
   val parts=latin.split('/')
   latin.matches(Regex("[0-9]{4}/[0-9]{2}/[0-9]{2}")) && parts[0].toInt() in 1200..1600 && parts[1].toInt() in 1..12 && parts[2].toInt() in 1..(if(parts[1].toInt()<=6)31 else 30) && !(parts[1]=="12"&&parts[2]=="30")
  }
  else->latin.matches(Regex("[0-9]+"))
 }
}

/** No state inferred from confidence/correction presence/imported approval. */
object AcceptedPolicy {
 const val DRAFT_STATUS="DRAFT_NOT_ACCEPTED"
 data class Projection(val final:Boolean,val cells:List<Cell>)
 fun project(record:Record,cells:List<Cell>,events:List<ReviewEvent>):Projection {
  val latest=events.filter{it.cellId!=0L}.groupBy{it.cellId}.mapValues{it.value.last()}
  val accepted=cells.filter { c -> latest[c.id]?.let { it.snapshot==cellSnapshot(c) && it.action in setOf("ACCEPT","CORRECT","BLANK") && it.value!=null && validCanonical(c,it.value) && (it.value.isNotEmpty() || it.action=="BLANK") }==true }
  val rows=cells.groupBy{it.rowIndex}
  // Fixed form only: unknown/generic schema cannot accidentally be complete.
  val complete=record.rowCount>0 && rows.size==record.rowCount && rows.values.all { row->row.size==Column.entries.size && row.map{it.columnKey}.toSet()==Column.entries.map{it.key}.toSet() } && cells.map{it.id}.distinct().size==cells.size
  val approval=events.lastOrNull{it.cellId==0L}
  val final=SourceIdentity.hash(record)!=null && cells.all{it.cellLeft!=null&&it.cellRight!=null&&it.cellTop!=null&&it.cellBottom!=null&&it.cellRight>it.cellLeft&&it.cellBottom>it.cellTop} && complete && accepted.size==cells.size && approval?.action=="ACCEPT_RECORD" && approval.snapshot==recordSnapshot(record,cells,events)
  // Drafts retain observations/legacy edits; only explicit matching review can approve them.
  // Matching REOPEN/REJECT removes a displayed old correction, never source bytes.
  return Projection(final,cells.map { c-> val e=latest[c.id];c.copy(correctedText=if(c in accepted)e!!.value else if(e!=null && e.snapshot==cellSnapshot(c) && e.action in setOf("REOPEN","REJECT")) null else c.correctedText,uncertain=!final,note=(if(final)"ACCEPTED_RECORD" else "DRAFT_NOT_ACCEPTED")+"; "+(c.note?:"")) })
 }
}

class SafetyRepository(private val db:FormDatabase) {
 suspend fun decide(recordId:Long,cellId:Long,expected:String,action:String,value:String?,actor:String,reason:String) = db.withTransaction {
  require(actor.isNotBlank()&&reason.isNotBlank());require(action in setOf("ACCEPT","CORRECT","BLANK","REOPEN","REJECT"))
  val c=db.formDao().cells(recordId).single{it.id==cellId};check(cellSnapshot(c)==expected){"Source changed; reopen review"}
  if(value!=null)require(validCanonical(c,value)){"Invalid canonical field value"}
  require(when(action){"BLANK"->value=="";"ACCEPT","CORRECT"->!value.isNullOrBlank();else->value==null})
  // Imported/legacy selections are explicitly labeled, never asserted as all original engines.
  if(db.safetyDao().observations(recordId).none{it.cellId==cellId})db.safetyDao().observation(RawObservation("legacy-cell-$cellId",recordId,cellId,"legacy-selected-only",null,null,null,c.rawText,c.ocrConfidence?:c.confidence,System.currentTimeMillis(),"INCOMPLETE_ENGINE_HISTORY; model=${db.formDao().record(recordId)?.modelTag}; normalized=${c.normalizedText}; priorCorrection=${c.correctedText}; priorAt=${c.correctedAt}"))
  db.safetyDao().append(ReviewEvent(recordId=recordId,cellId=cellId,snapshot=expected,action=action,value=value,actor=actor,reason=reason,at=System.currentTimeMillis()))
 }
 suspend fun acceptRecord(recordId:Long,actor:String,reason:String)=db.withTransaction {
  require(actor.isNotBlank()&&reason.isNotBlank());val r=requireNotNull(db.formDao().record(recordId));val cells=db.formDao().cells(recordId);val events=db.safetyDao().events(recordId)
  val proposed=ReviewEvent(recordId=recordId,cellId=0,snapshot=recordSnapshot(r,cells,events),action="ACCEPT_RECORD",value=null,actor=actor,reason=reason,at=System.currentTimeMillis())
  check(AcceptedPolicy.project(r,cells,events+proposed).final){"Full fixed schema and explicit review of every field required"};db.safetyDao().append(proposed)
 }
 /** Legacy parse completes before any DB writes. Entire batch + exact input commit together.
  * No training crop/path/preferences are installed from untrusted JSON. Exact
  * payload (including unverifiable training flags) is quarantined for recovery.
  */
 suspend fun importLegacy(bytes:ByteArray):Int {
  require(bytes.size<=32*1024*1024){"Import too large"};val text=bytes.toString(Charsets.UTF_8);require(text.toByteArray(Charsets.UTF_8).contentEquals(bytes)){"Invalid UTF-8"}
  val json=org.json.JSONObject(text)
  require(json.getInt("schema") in 2..3){"Only source-verified legacy schemas 2 and 3 supported"}
  val parsed=mutableListOf<Pair<Record,List<Cell>>>()
  Backup.restore(bytes.inputStream(),sink={r,c->require(parsed.size<10000);parsed+=r to c})
  val hash=sha(text)
  return db.withTransaction {
   if(db.safetyDao().archive(ImportedEvidence(hash,"legacy-json-quarantined",text,System.currentTimeMillis())) == -1L)return@withTransaction 0
   for((i,pair) in parsed.withIndex()) {
    val (r,c)=pair;val source=json.getJSONArray("records").getJSONObject(i)
    val restored=c.mapIndexed { j,cell->val original=source.getJSONArray("cells").getJSONObject(j)
      cell.copy(correctedText=if(original.isNull("correctedText"))null else original.getString("correctedText")) }
    db.formDao().save(r.copy(imagePath=null),restored)
   }
   parsed.size
  }
 }
 /** Do not overwrite old correction slot: append explicit audit instead. */
 suspend fun correctLegacy(cell:Cell,value:String?)=decide(cell.recordId,cell.id,cellSnapshot(cell),if(value.isNullOrBlank())"REOPEN" else "CORRECT",value?.takeIf{it.isNotBlank()},"local-reviewer","existing editor action; verify against page")
}

/** All default exports are drafts unless the DB-backed complete-record gate passes.
 * Missing provider fails closed, including isolated exporter calls/background jobs.
 */
object ExportGate {
 @Volatile var load:((Record,List<Cell>)->AcceptedPolicy.Projection)?=null
 fun project(record:Record,cells:List<Cell>):Pair<Record,List<Cell>> {
  val result=load?.invoke(record,cells)?:AcceptedPolicy.project(record,cells,emptyList())
  val label=if(result.final)"ACCEPTED" else AcceptedPolicy.DRAFT_STATUS
  return record.copy(pageLabel="$label | ${record.pageLabel?:""}",modelTag="$label | ${record.modelTag?:""}") to result.cells
 }
 fun install(db:()->FormDatabase) {load={r,c->runBlocking(Dispatchers.IO){val d=db();d.withTransaction {val stored=d.formDao().record(r.id);val actual=d.formDao().cells(r.id);if(stored!=r || actual.sortedBy{it.id}!=c.sortedBy{it.id})AcceptedPolicy.project(r,c,emptyList()) else AcceptedPolicy.project(r,c,d.safetyDao().events(r.id))}}}}
}
