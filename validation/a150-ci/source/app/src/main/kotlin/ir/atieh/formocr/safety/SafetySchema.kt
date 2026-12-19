package ir.atieh.formocr.safety
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

object SafetySchema {
 val tables=listOf("safety_events","safety_observations","safety_imports")
 val statements=listOf(
  "CREATE TABLE IF NOT EXISTS safety_events (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, recordId INTEGER NOT NULL, cellId INTEGER NOT NULL, snapshot TEXT NOT NULL, action TEXT NOT NULL, value TEXT, actor TEXT NOT NULL, reason TEXT NOT NULL, at INTEGER NOT NULL)",
  "CREATE TABLE IF NOT EXISTS safety_observations (callId TEXT NOT NULL PRIMARY KEY, recordId INTEGER NOT NULL, cellId INTEGER NOT NULL, engine TEXT NOT NULL, modelHash TEXT, sourceHash TEXT, crop TEXT, raw TEXT, confidence REAL, at INTEGER NOT NULL, provenance TEXT NOT NULL)",
  "CREATE TABLE IF NOT EXISTS safety_imports (digest TEXT NOT NULL PRIMARY KEY, format TEXT NOT NULL, payload TEXT NOT NULL, at INTEGER NOT NULL)"
 )
 fun guards(db:SupportSQLiteDatabase){for(t in tables)for(a in listOf("UPDATE","DELETE"))db.execSQL("CREATE TRIGGER IF NOT EXISTS immutable_${t}_${a} BEFORE $a ON $t BEGIN SELECT RAISE(ABORT,'append-only safety evidence'); END")}
 val MIGRATION_8_9=object:Migration(8,9){override fun migrate(db:SupportSQLiteDatabase){statements.forEach{db.execSQL(it)};guards(db)}}
 val callback=object:RoomDatabase.Callback(){override fun onCreate(db:SupportSQLiteDatabase){guards(db)}}
}
