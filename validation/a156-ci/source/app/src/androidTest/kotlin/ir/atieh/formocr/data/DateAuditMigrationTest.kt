package ir.atieh.formocr.data

import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DateAuditMigrationTest {
    @Test fun sevenToEightPreservesOcrHumanCorrectionAndGeometry() {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val helper=FrameworkSQLiteOpenHelperFactory().create(SupportSQLiteOpenHelper.Configuration.builder(context)
            .callback(object: SupportSQLiteOpenHelper.Callback(7) {
                override fun onCreate(db: SupportSQLiteDatabase) {
                    db.execSQL("CREATE TABLE cells (id INTEGER PRIMARY KEY, rawText TEXT, correctedText TEXT, rowTop INTEGER)")
                    db.execSQL("INSERT INTO cells VALUES (1,'1409/06/02','1405/06/02',102)")
                }
                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            }).build())
        try {
            val db=helper.writableDatabase
            FormDatabase.MIGRATION_7_8.migrate(db)
            db.query("SELECT rawText, correctedText, rowTop, rawYear, correctedYear, suggestedDate, ocrConfidence, gridRowIndex FROM cells").use {
                assertTrue(it.moveToFirst())
                assertEquals("1409/06/02",it.getString(0)); assertEquals("1405/06/02",it.getString(1)); assertEquals(102,it.getInt(2))
                for(i in 3..7) assertTrue(it.isNull(i))
            }
        } finally { helper.close() }
    }
}
