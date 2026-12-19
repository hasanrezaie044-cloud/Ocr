package ir.atieh.formocr.safety

import ir.atieh.formocr.FormOcrApp
import ir.atieh.formocr.backup.BackupArchive
import ir.atieh.formocr.backup.BackupPolicy
import androidx.room.withTransaction
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.io.*

/** Full ZIP -> validated, non-destructive page/record MERGE.
 * Models/settings/training approval never restored into the running app.
 * Their original ZIP bytes remain private evidence; not executable configuration.
 */
object RestoreArchive {
 private val mutex=Mutex()
 private fun coordinator(app:FormOcrApp)=StagedRestore(File(app.filesDir,"safety-restore-journal"),File(app.filesDir,"pages"))
 suspend fun recover(app:FormOcrApp)=mutex.withLock {withContext(Dispatchers.IO){coordinator(app).recoverWithRollback({id->runBlocking {app.database.captureDao().committed("restore-op:$id")>0}},{id->runBlocking{app.database.captureDao().committed("restore-rollback:$id")>0}})}}
 suspend fun restore(app:FormOcrApp,input:InputStream)=mutex.withLock {withContext(Dispatchers.IO){
  val id=java.util.UUID.randomUUID().toString();val stage=File(app.filesDir,"safety-restore-input/$id").apply{mkdirs()}
  val zip=File(stage,"source.zip")
  input.use{source->FileOutputStream(zip).use{out->val b=ByteArray(65536);var total=0L;while(true){val n=source.read(b);if(n<0)break;total+=n;require(total<=256L*1024*1024){"Restore exceeds candidate 256MiB limit"};out.write(b,0,n)};out.fd.sync()}}
  // Hash-manifest validation completes before any file is published or DB touched.
  val unpacked=File(stage,"validated").apply{mkdirs()};zip.inputStream().use{BackupArchive.unpack(it,unpacked)}
  val json=File(unpacked,"database.json").readText();val snapshot=JSONObject(json);require(snapshot.getInt("version") in 8..10){"Unsupported full-backup DB version"}
  val rows=snapshot.getJSONArray("records");val blobs=linkedMapOf<String,StagedRestore.Blob>()
  for(i in 0 until rows.length()){
   val row=rows.getJSONObject(i);if(row.isNull("imagePath"))continue
   val name=row.getString("imagePath");val file=BackupPolicy.target(unpacked,"files/pages/$name")
   if(file.isFile)blobs[name]=StagedRestore.Blob(file,BackupPolicy.hash(file))
  }
  val native=JSONObject().put("magic","formocr-safety-db-evidence").put("schema",1).put("database",snapshot).toString().toByteArray(Charsets.UTF_8)
  val db=app.database
  coordinator(app).restore(id,blobs,{op->runBlocking {db.captureDao().committed("restore-op:$op")>0}}){mapping->
   runBlocking {db.withTransaction {
    val before=db.formDao().allRecords().map{it.id}.toSet()
    SafetyArchive.restore(db,native.inputStream(),mapping)
    val owned=org.json.JSONArray()
    for(record in db.formDao().allRecords().filter{it.id !in before})owned.put(JSONObject().put("id",record.id).put("fingerprint",sha(record.toString()+db.formDao().cells(record.id).toString())))
    db.safetyDao().archive(ImportedEvidence("restore-op:$id","full-zip-merge-marker",JSONObject().put("zipSha256",BackupPolicy.hash(zip)).put("privateSource",zip.relativeTo(app.filesDir).invariantSeparatorsPath).put("ownedRecords",owned).put("originalDatabase",snapshot).toString(),System.currentTimeMillis()))
   }}
  }
 }}
 /** Revert only this operation's newly imported, UNEDITED records. Original
  * records/files never changed; raw ZIP/import history remains immutable.
  */
 suspend fun rollback(app:FormOcrApp,id:String,actor:String,reason:String)=mutex.withLock {
  require(actor.isNotBlank()&&reason.isNotBlank())
  app.database.withTransaction {
   val db=app.database;val marker=requireNotNull(db.captureDao().evidence("restore-op:$id"))
   check(db.captureDao().committed("restore-rollback:$id")==0){"Already rolled back"}
   val owned=JSONObject(marker.payload).getJSONArray("ownedRecords")
   val ids=(0 until owned.length()).map{i->
    val row=owned.getJSONObject(i);val record=requireNotNull(db.formDao().record(row.getLong("id")))
    check(db.safetyDao().events(record.id).isEmpty()){ "Record reviewed after restore; rollback refused" }
    check(sha(record.toString()+db.formDao().cells(record.id).toString())==row.getString("fingerprint")){"Record edited; rollback refused"};record.id
   }
   for(recordId in ids)db.formDao().deleteRecord(recordId)
   db.safetyDao().archive(ImportedEvidence("restore-rollback:$id","audited-restore-rollback",JSONObject().put("actor",actor).put("reason",reason).toString(),System.currentTimeMillis()))
  }
 }

}
