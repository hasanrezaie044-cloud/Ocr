package ir.atieh.formocr.data

import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import ir.atieh.formocr.pipeline.OcrRunOwnership
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Uses the unchanged Room v8 schema and production DAO, not a fake persistence sink. */
@RunWith(AndroidJUnit4::class)
class OcrRunTransactionTest {
    @Test fun cancellationRollsBackNewRunWithoutChangingExistingCorrections() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, FormDatabase::class.java).build()
        try {
            val dao = db.formDao()
            val old = dao.save(Record(capturedAt = 1), listOf(Cell(
                recordId = 0, rowIndex = 1, columnKey = "km", rawText = "۱۲",
                normalizedText = "12", confidence = .8f, uncertain = false,
                correctedText = "13", correctedAt = 2, gridRowIndex = 1
            )))
            val gate = OcrRunOwnership(); val run = gate.acquire()!!
            val inserted = CompletableDeferred<Unit>()
            val job = launch(Dispatchers.Default) {
                try {
                    db.withTransaction {
                        gate.requireCurrent(run)
                        dao.save(Record(capturedAt = 3), emptyList())
                        inserted.complete(Unit)
                        awaitCancellation()
                    }
                } finally { gate.release(run) }
            }
            withTimeout(10_000) { inserted.await() }
            gate.invalidate(); job.cancelAndJoin()
            assertEquals(1, dao.count())
            val cell = dao.cells(old).single()
            assertEquals("۱۲", cell.rawText)
            assertEquals("13", cell.correctedText)
            assertEquals(1, cell.gridRowIndex)
            assertFalse(gate.isBusy())
        } finally { db.close() }
    }
}
