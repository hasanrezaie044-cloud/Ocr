package ir.atieh.formocr.safety

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.room.Room
import android.content.Context
import ir.atieh.formocr.data.FormDatabase
import ir.atieh.formocr.data.Record
import ir.atieh.formocr.data.Cell
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.Assert.*
import org.junit.runner.RunWith

/** Prepared instrumentation; NOT executed until a successful controlled Android run. */
@RunWith(AndroidJUnit4::class)
class SafetyPersistenceTest {
 @Test fun decisionSurvivesCloseReopenAndImmutableGuards()=runBlocking {
  val context=ApplicationProvider.getApplicationContext<Context>()
  check(context.packageName=="ir.atieh.formocr.safetycandidate.debug")
  val name="safety-instrumentation-${java.util.UUID.randomUUID()}.db"
  fun open()=Room.databaseBuilder(context,FormDatabase::class.java,name).addCallback(ConnectedSchema.callback).build()
  var db=open()
  try {
   val record=db.formDao().save(Record(capturedAt=123,rowCount=1),listOf(Cell(recordId=0,rowIndex=1,columnKey="origin",rawText="تهران",normalizedText="تهران",confidence=.7f,uncertain=true)))
   val cell=db.formDao().cells(record).single()
   SafetyRepository(db).decide(record,cell.id,cellSnapshot(cell),"BLANK","","test-reviewer","source confirmed blank")
   db.close();db=open()
   val event=db.safetyDao().events(record).single();assertEquals("BLANK",event.action);assertEquals("",event.value)
   assertEquals("تهران",db.formDao().cells(record).single().rawText)
   assertEquals(1,db.safetyDao().observations(record).size)
   assertFalse(AcceptedPolicy.project(db.formDao().record(record)!!,db.formDao().cells(record),listOf(event)).final)
   try {db.openHelper.writableDatabase.execSQL("DELETE FROM safety_events");fail("delete should fail")}catch(expected:android.database.SQLException){}
  } finally {db.close();context.deleteDatabase(name)} // Only UUID-owned test database.
 }
 @Test fun malformedLaterRecordDoesNotPartiallyImport()=runBlocking {
  val context=ApplicationProvider.getApplicationContext<Context>();check(context.packageName=="ir.atieh.formocr.safetycandidate.debug")
  val db=Room.inMemoryDatabaseBuilder(context,FormDatabase::class.java).addCallback(ConnectedSchema.callback).build()
  try {
   val text="""{"magic":"atieh-formocr-backup","schema":3,"records":[{"capturedAt":123,"cells":[]},42]}"""
   try {SafetyRepository(db).importLegacy(text.toByteArray());fail("malformed record should fail")}catch(expected:org.json.JSONException){}
   assertEquals(0,db.formDao().count())
  } finally {db.close()}
 }
 @Test fun nativeEvidenceRoundtripIsIdempotentAndQuarantinesApproval()=runBlocking {
  val context=ApplicationProvider.getApplicationContext<Context>();check(context.packageName=="ir.atieh.formocr.safetycandidate.debug")
  fun open()=Room.inMemoryDatabaseBuilder(context,FormDatabase::class.java).addCallback(ConnectedSchema.callback).build()
  val a=open();val b=open()
  try {
   val id=a.formDao().save(Record(capturedAt=123,rowCount=1,title="تهران"),listOf(Cell(recordId=0,rowIndex=1,columnKey="origin",rawText="تهران",normalizedText="تهران",confidence=.7f,uncertain=true,correctedText="")))
   val c=a.formDao().cells(id).single();SafetyRepository(a).decide(id,c.id,cellSnapshot(c),"BLANK","","test","confirmed blank")
   val out=java.io.ByteArrayOutputStream();SafetyArchive.write(a,out)
   assertEquals(1,SafetyArchive.restore(b,out.toByteArray().inputStream()))
   assertEquals(0,SafetyArchive.restore(b,out.toByteArray().inputStream()))
   val r=b.formDao().allRecords().single();val imported=b.formDao().cells(r.id).single()
   assertEquals("تهران",r.title);assertEquals("",imported.correctedText);assertTrue(b.safetyDao().events(r.id).isEmpty())
  } finally {a.close();b.close()}
 }
}
