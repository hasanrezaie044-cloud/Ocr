package ir.atieh.formocr.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [Record::class, Cell::class, TrainingSampleEntity::class, ir.atieh.formocr.safety.ReviewEvent::class, ir.atieh.formocr.safety.RawObservation::class, ir.atieh.formocr.safety.ImportedEvidence::class, ir.atieh.formocr.safety.CaptureLink::class],
    version = 10,
    exportSchema = true
)
abstract class FormDatabase : RoomDatabase() {

    abstract fun captureDao(): ir.atieh.formocr.safety.CaptureDao

    abstract fun safetyDao(): ir.atieh.formocr.safety.SafetyDao

    abstract fun formDao(): FormDao

    abstract fun trainingDao(): TrainingDao

    companion object {
        private const val NAME = "safety-candidate-only.db"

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

        /**
         * v3 -> v4 adds the training-sample table.
         *
         * New tables only: no user data is touched, which is why this migration
         * is safe to run on a phone that has eight months of scanned forms.  The
         * column definitions mirror [TrainingSampleEntity] exactly -- Room
         * verifies the schema against the entity and refuses to open the
         * database if they disagree, so a typo here is a startup crash, not a
         * silent data loss.
         */
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """CREATE TABLE IF NOT EXISTS `training_samples` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `text` TEXT NOT NULL,
                        `category` TEXT NOT NULL,
                        `groupId` TEXT NOT NULL,
                        `imagePath` TEXT,
                        `verified` INTEGER NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        `contentHash` TEXT NOT NULL,
                        `note` TEXT,
                        `source` TEXT NOT NULL
                    )"""
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_training_samples_groupId` ON `training_samples` (`groupId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_training_samples_category` ON `training_samples` (`category`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_training_samples_verified` ON `training_samples` (`verified`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_training_samples_createdAt` ON `training_samples` (`createdAt`)")
            }
        }

        /**
         * v4 -> v5 adds the user-visible title of a scan.
         *
         * One nullable column, no table rewrite, no data loss: existing records
         * keep their OCR page label and simply show it until the user renames
         * them.
         */
        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE records ADD COLUMN title TEXT")
            }
        }

        /**
         * 1.16.0 — the correction workspace.
         *
         * Three nullable columns on `training_samples`: what the engine predicted,
         * the geometry that produced the crop, and which page it came from.  All
         * three are additive and nullable, so every row collected by 1.15.0 keeps
         * working and no migration has to invent values.  Nothing is dropped and
         * no table is rebuilt.
         */
        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE training_samples ADD COLUMN prediction TEXT")
                db.execSQL("ALTER TABLE training_samples ADD COLUMN cellBox TEXT")
                db.execSQL("ALTER TABLE training_samples ADD COLUMN pagePath TEXT")
            }
        }

        /** Additive nullable geometry: existing scans and corrections are untouched. */
        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                for (name in listOf("rowLeft", "rowTop", "rowRight", "rowBottom")) {
                    db.execSQL("ALTER TABLE cells ADD COLUMN $name INTEGER")
                }
            }
        }

        val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                for(name in listOf("rawYear", "correctedYear", "gridRowIndex"))
                    db.execSQL("ALTER TABLE cells ADD COLUMN $name INTEGER")
                db.execSQL("ALTER TABLE cells ADD COLUMN suggestedDate TEXT")
                db.execSQL("ALTER TABLE cells ADD COLUMN ocrConfidence REAL")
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
                    .addMigrations(
                        MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5,
                        MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, ir.atieh.formocr.safety.SafetySchema.MIGRATION_8_9, ir.atieh.formocr.safety.ConnectedSchema.MIGRATION_9_10
                    )
                    // No destructive fallback: silently dropping a user's
                    // scanned forms because of a schema change is unacceptable.
                    .addCallback(ir.atieh.formocr.safety.ConnectedSchema.callback)
                    .build()
                    .also { INSTANCE = it }
            }
    }
}
