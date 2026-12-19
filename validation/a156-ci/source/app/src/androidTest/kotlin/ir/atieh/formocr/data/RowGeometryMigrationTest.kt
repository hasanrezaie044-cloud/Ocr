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
class RowGeometryMigrationTest {
    @Test fun additiveMigrationPreservesOldTextAndCorrections() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .callback(object : SupportSQLiteOpenHelper.Callback(6) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL("CREATE TABLE cells (id INTEGER PRIMARY KEY, rawText TEXT, correctedText TEXT)")
                        db.execSQL("INSERT INTO cells VALUES (1, 'raw', 'corrected')")
                    }
                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                }).build()
        )
        try {
            val db = helper.writableDatabase
            FormDatabase.MIGRATION_6_7.migrate(db)
            db.query("SELECT rawText, correctedText, rowLeft, rowTop, rowRight, rowBottom FROM cells").use {
                assertTrue(it.moveToFirst())
                assertEquals("raw", it.getString(0))
                assertEquals("corrected", it.getString(1))
                for (col in 2..5) assertTrue(it.isNull(col))
            }
        } finally {
            helper.close()
        }
    }
}
