package ir.atieh.formocr.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [Record::class, Cell::class],
    version = 3,
    exportSchema = true
)
abstract class FormDatabase : RoomDatabase() {

    abstract fun formDao(): FormDao

    companion object {
        private const val NAME = "formocr.db"

        /**
         * v1 -> v2 stored per-cell corrections inline in `records.corrections`
         * only.  Moving them to a proper column keeps the OCR output immutable
         * while still allowing the reviewer to edit a value.  Existing
         * correction blobs are preserved untouched so no human work is lost.
         */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE cells ADD COLUMN correctedText TEXT")
                db.execSQL("ALTER TABLE cells ADD COLUMN correctedAt INTEGER")
            }
        }

        /**
         * v2 -> v3 stores each cell's rectangle on the page image so the
         * review UI can draw a real locator box.  Old rows keep null rects and
         * simply show no overlay rather than a fabricated one.
         */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE cells ADD COLUMN cellLeft INTEGER")
                db.execSQL("ALTER TABLE cells ADD COLUMN cellTop INTEGER")
                db.execSQL("ALTER TABLE cells ADD COLUMN cellRight INTEGER")
                db.execSQL("ALTER TABLE cells ADD COLUMN cellBottom INTEGER")
            }
        }

        @Volatile
        private var INSTANCE: FormDatabase? = null

        fun get(context: Context): FormDatabase =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    FormDatabase::class.java,
                    NAME
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
                    // No destructive fallback: silently dropping a user's
                    // scanned forms because of a schema change is unacceptable.
                    .build()
                    .also { INSTANCE = it }
            }
    }
}
