package ir.atieh.formocr.safety
import androidx.room.withTransaction
import ir.atieh.formocr.data.*
import ir.atieh.formocr.backup.BackupDatabase
import org.json.JSONObject
import java.io.InputStream
import java.io.OutputStream

/** Database/evidence-only archive, NOT a page/model/training-file backup.
 * Native snapshots preserve every stored column. Restored approval is quarantined
 * in exact source payload, never installed as local review decisions.
 */
object SafetyArchive {
 suspend fun write(db:FormDatabase,out:OutputStream)=db.withTransaction {
  val root=JSONObject().put("magic","formocr-safety-db-evidence").put("schema",1)
   .put("database",BackupDatabase.snapshot(db.openHelper.writableDatabase))
  val bytes=root.toString().toByteArray(Charsets.UTF_8);require(bytes.size<=32*1024*1024){"Evidence archive exceeds supported size"};out.write(bytes)
 }
 suspend fun restore(db:FormDatabase,input:InputStream,sourceMap:Map<String,String> = emptyMap()):Int {
  val bytes=input.takeBounded();val text=bytes.toString(Charsets.UTF_8);require(text.toByteArray(Charsets.UTF_8).contentEquals(bytes)){"Invalid UTF-8"}
  val root=JSONObject(text)
  if(root.optString("magic")!= "formocr-safety-db-evidence")return SafetyRepository(db).importLegacy(bytes)
  require(root.getInt("schema")==1);val snapshot=root.getJSONObject("database");require(snapshot.getInt("version") in 8..10)
  val records=snapshot.getJSONArray("records");val cells=snapshot.getJSONArray("cells");require(records.length()<=10000&&cells.length()<=200000)
  val parsedRecords=(0 until records.length()).map{decodeRecord(records.getJSONObject(it))}
  val parsedCells=(0 until cells.length()).map{decodeCell(cells.getJSONObject(it))}
  require(parsedRecords.map{it.id}.distinct().size==parsedRecords.size)
  require(parsedCells.map{it.id}.distinct().size==parsedCells.size)
  require(parsedCells.all{c->parsedRecords.any{it.id==c.recordId}})
  return db.withTransaction {
   if(db.safetyDao().archive(ImportedEvidence(sha(text),"native-v9-quarantined",text,System.currentTimeMillis())) == -1L)return@withTransaction 0
   for(r in parsedRecords){val id=db.formDao().insertRecord(r.copy(id=0,imagePath=sourceMap[r.imagePath]));db.formDao().insertCells(parsedCells.filter{it.recordId==r.id}.map{it.copy(id=0,recordId=id)})}
   parsedRecords.size
  }
 }
 private fun InputStream.takeBounded():ByteArray {val out=java.io.ByteArrayOutputStream();val b=ByteArray(8192);while(true){val n=read(b);if(n<0)break;require(out.size()+n<=32*1024*1024){"Import exceeds 32 MiB"};out.write(b,0,n)};return out.toByteArray()}
 private fun decodeRecord(o:JSONObject)=Record(
  id=o.getLong("id"),
  capturedAt=o.getLong("capturedAt"),
  monthKey=if(o.isNull("monthKey")) null else o.getString("monthKey"),
  pageLabel=if(o.isNull("pageLabel")) null else o.getString("pageLabel"),
  title=if(o.isNull("title")) null else o.getString("title"),
  account=if(o.isNull("account")) null else o.getString("account"),
  rowCount=o.getInt("rowCount"),
  imagePath=if(o.isNull("imagePath")) null else o.getString("imagePath"),
  gridConfidence=o.getDouble("gridConfidence").toFloat(),
  engineNotes=if(o.isNull("engineNotes")) null else o.getString("engineNotes"),
  modelTag=if(o.isNull("modelTag")) null else o.getString("modelTag"),
  corrections=o.getString("corrections")
 )
 private fun decodeCell(o:JSONObject)=Cell(
  id=o.getLong("id"),
  recordId=o.getLong("recordId"),
  rowIndex=o.getInt("rowIndex"),
  columnKey=o.getString("columnKey"),
  rawText=o.getString("rawText"),
  normalizedText=o.getString("normalizedText"),
  confidence=o.getDouble("confidence").toFloat(),
  uncertain=o.getInt("uncertain")!=0,
  note=if(o.isNull("note")) null else o.getString("note"),
  correctedText=if(o.isNull("correctedText")) null else o.getString("correctedText"),
  correctedAt=if(o.isNull("correctedAt")) null else o.getLong("correctedAt"),
  cellLeft=if(o.isNull("cellLeft")) null else o.getInt("cellLeft"),
  cellTop=if(o.isNull("cellTop")) null else o.getInt("cellTop"),
  cellRight=if(o.isNull("cellRight")) null else o.getInt("cellRight"),
  cellBottom=if(o.isNull("cellBottom")) null else o.getInt("cellBottom"),
  rowLeft=if(o.isNull("rowLeft")) null else o.getInt("rowLeft"),
  rowTop=if(o.isNull("rowTop")) null else o.getInt("rowTop"),
  rowRight=if(o.isNull("rowRight")) null else o.getInt("rowRight"),
  rowBottom=if(o.isNull("rowBottom")) null else o.getInt("rowBottom"),
  rawYear=if(o.isNull("rawYear")) null else o.getInt("rawYear"),
  correctedYear=if(o.isNull("correctedYear")) null else o.getInt("correctedYear"),
  suggestedDate=if(o.isNull("suggestedDate")) null else o.getString("suggestedDate"),
  ocrConfidence=if(o.isNull("ocrConfidence")) null else o.getDouble("ocrConfidence").toFloat(),
  gridRowIndex=if(o.isNull("gridRowIndex")) null else o.getInt("gridRowIndex")
 )
}
