package ir.atieh.formocr.safety
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
object ConnectedSchema {
 const val create="CREATE TABLE IF NOT EXISTS safety_capture_links (runId TEXT NOT NULL PRIMARY KEY, recordId INTEGER NOT NULL)"
 fun guards(db:SupportSQLiteDatabase){for(a in listOf("UPDATE","DELETE"))db.execSQL("CREATE TRIGGER IF NOT EXISTS immutable_safety_capture_links_$a BEFORE $a ON safety_capture_links BEGIN SELECT RAISE(ABORT,'append-only run linkage'); END")}
 val MIGRATION_9_10=object:Migration(9,10){override fun migrate(db:SupportSQLiteDatabase){db.execSQL(create);guards(db)}}
 val callback=object:RoomDatabase.Callback(){override fun onCreate(db:SupportSQLiteDatabase){SafetySchema.guards(db);guards(db)}}
}
