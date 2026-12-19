package ir.atieh.formocr.safety

import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

/** Append-only content publication + external transactional DB marker.
 * Never overwrites active DB, pages, models or settings. DB transaction callback
 * must atomically commit all new rows AND operation marker. Old state remains
 * unchanged on abort; published orphan blobs are kept for explicit GC, not
 * deleted during recovery. Not a destructive whole-application rollback tool.
 */
class StagedRestore(private val root:File,private val pages:File,private val checkpoint:(String)->Unit={}) {
 data class Blob(val source:File,val expectedHash:String)
 private fun hash(file:File):String {val d=MessageDigest.getInstance("SHA-256");file.inputStream().use{input->val b=ByteArray(65536);while(true){val n=input.read(b);if(n<0)break;d.update(b,0,n)}};return d.digest().joinToString(""){"%02x".format(it)}}
 private fun syncDirectory(file:File){java.nio.channels.FileChannel.open(file.toPath(),java.nio.file.StandardOpenOption.READ).use{it.force(true)}}
 private fun write(file:File,text:String){val temp=File(file.parentFile,file.name+".tmp");FileOutputStream(temp).use{it.write(text.toByteArray(Charsets.UTF_8));it.fd.sync()};Files.move(temp.toPath(),file.toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);syncDirectory(file.parentFile)}
 fun recover(committed:(String)->Boolean):List<String> = recoverWithRollback(committed,{false})
 fun recoverWithRollback(committed:(String)->Boolean,rolledBack:(String)->Boolean):List<String> {
  root.mkdirs();return root.listFiles().orEmpty().filter{it.isDirectory}.map{op->
   val id=op.name;require(id.matches(Regex("[a-zA-Z0-9-]+")))
   val state=if(rolledBack(id))"ROLLED_BACK_PRIOR_STATE_PRESERVED" else if(committed(id))"COMMITTED" else "ABORTED_PRIOR_STATE_PRESERVED"
   write(File(op,"state"),state);id+":"+state
  }
 }
 fun restore(id:String,blobs:Map<String,Blob>,committed:(String)->Boolean,commit:(Map<String,String>)->Unit):Map<String,String> {
  require(id.matches(Regex("[a-zA-Z0-9-]+")));root.mkdirs();pages.mkdirs()
  val op=File(root,id);check(!op.exists()){ "Operation ID already exists; recover before retry" };check(op.mkdir());syncDirectory(root)
  val mapping=linkedMapOf<String,String>()
  write(File(op,"state"),"PREPARING");checkpoint("PREPARING")
  for((name,blob) in blobs.toSortedMap()) {
   require(name.isNotBlank());require(blob.expectedHash.matches(Regex("[0-9a-f]{64}")));require(blob.source.isFile&&hash(blob.source)==blob.expectedHash){"Invalid source hash"}
   val targetName="restore-${blob.expectedHash}.jpg";val stage=File(op,targetName)
   blob.source.inputStream().use{input->FileOutputStream(stage).use{out->input.copyTo(out);out.fd.sync()}}
   check(hash(stage)==blob.expectedHash);mapping[name]=targetName;checkpoint("STAGED_FILE")
  }
  write(File(op,"manifest"),mapping.entries.joinToString("\n"){(name,path)->java.util.Base64.getEncoder().encodeToString(name.toByteArray(Charsets.UTF_8))+" "+path})
  write(File(op,"state"),"VALIDATED");checkpoint("VALIDATED")
  for(path in mapping.values.distinct()) {
   val target=File(pages,path);val staged=File(op,path)
   if(target.exists())check(hash(target)==hash(staged)){"Content address collision"}
   else {
    try {Files.createLink(target.toPath(),staged.toPath())} catch(e:java.nio.file.FileAlreadyExistsException){check(hash(target)==hash(staged)){"Content address collision"}}
   } // Atomic no-clobber publication; unsupported hardlinks fail closed.
   syncDirectory(pages);checkpoint("PUBLISHED_FILE")
  }
  write(File(op,"state"),"PUBLISHED");checkpoint("BEFORE_DB_COMMIT")
  commit(mapping)
  check(committed(id)){"DB operation marker missing"};checkpoint("AFTER_DB_COMMIT")
  write(File(op,"state"),"COMMITTED");checkpoint("COMMITTED")
  return mapping
 }
}
