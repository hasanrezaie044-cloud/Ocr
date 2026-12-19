package ir.atieh.formocr.safety
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import ir.atieh.formocr.data.FormDatabase
import ir.atieh.formocr.data.Record
import ir.atieh.formocr.pipeline.Gray
import ir.atieh.formocr.pipeline.LineReader
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Prepared, NOT EXECUTED instrumentation. These tests use actual Room/JSON,
 * but synthetic engine outputs; native recognition parity is a separate gate. */
@RunWith(AndroidJUnit4::class) class ConnectedEvidenceTest {
 @Test fun originalRawDatePersistsBeforeNormalizationAndAfterLink()=runBlocking {
  val c=ApplicationProvider.getApplicationContext<Context>();check(c.packageName=="ir.atieh.formocr.safetycandidate.debug")
  val db=Room.inMemoryDatabaseBuilder(c,FormDatabase::class.java).addCallback(ConnectedSchema.callback).build()
  try {
   val raw=" ۱۴۰۹/۰۶/۰۲\n";val score=LineReader.Scored(raw,null);val g=Gray.of(4,4)
   val returned=withContext(Dispatchers.Default){EvidenceCapture.run(db,"test-capture-one","gray-source","synthetic-no-model") {
    EvidenceCapture.cell(1,"date") {EvidenceCapture.line("synthetic-engine",g){score}}
   }}
   assertSame(score,returned)
   val record=db.formDao().insertRecord(Record(capturedAt=123,rowCount=1))
   db.captureDao().link(CaptureLink("test-capture-one",record))
   val rows=db.captureDao().forRecord(record);assertEquals(1,rows.size);assertEquals(raw,rows.single().raw);assertNull(rows.single().confidence)
   assertEquals(1,org.json.JSONObject(rows.single().provenance).getInt("row"))
   assertEquals("date",org.json.JSONObject(rows.single().provenance).getString("column"))
   val normalized=ir.atieh.formocr.pipeline.PersianText.digitsToLatin(raw).trim()
   assertNotEquals(raw,normalized);assertEquals(raw,db.captureDao().forRecord(record).single().raw)
  }finally{db.close()}
 }
 @Test fun persistenceFailureRefusesPublicationAndThreadScopeClears()=runBlocking {
  val c=ApplicationProvider.getApplicationContext<Context>();check(c.packageName=="ir.atieh.formocr.safetycandidate.debug")
  val db=Room.inMemoryDatabaseBuilder(c,FormDatabase::class.java).addCallback(ConnectedSchema.callback).build();db.close()
  withContext(Dispatchers.Default){
   try {EvidenceCapture.run(db,"broken","source","synthetic"){EvidenceCapture.emit("test","RAW","crop","exact",.5f)};fail("must refuse run")}
   catch(expected:IllegalStateException){}
   // No active scope -> observer must be a no-op outside record processing.
   EvidenceCapture.emit("outside","RAW","crop","not-a-record",null)
  }
 }
}
