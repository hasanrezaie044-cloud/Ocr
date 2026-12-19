package ir.atieh.formocr.backup

import android.content.ContentValues
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import org.json.JSONArray
import org.json.JSONObject

/** Logical SQLite snapshot, in a Room transaction: includes IDs, all columns and corrections, not WAL races. */
internal object BackupDatabase {
    val tables = listOf("records", "cells", "training_samples", "safety_events", "safety_observations", "safety_imports", "safety_capture_links")
    fun snapshot(db: SupportSQLiteDatabase): JSONObject {
        val result = JSONObject().put("version", db.version)
        for (table in tables) {
            val rows = JSONArray()
            db.query("SELECT * FROM `$table`").use { cursor ->
                while (cursor.moveToNext()) {
                    val row = JSONObject()
                    for (i in 0 until cursor.columnCount) row.put(cursor.getColumnName(i), when (cursor.getType(i)) {
                        Cursor.FIELD_TYPE_NULL -> JSONObject.NULL
                        Cursor.FIELD_TYPE_INTEGER -> cursor.getLong(i)
                        Cursor.FIELD_TYPE_FLOAT -> cursor.getDouble(i)
                        Cursor.FIELD_TYPE_BLOB -> error("Unexpected binary database field")
                        else -> cursor.getString(i)
                    })
                    rows.put(row)
                }
            }
            result.put(table, rows)
        }
        return result
    }
    fun validate(db: SupportSQLiteDatabase, json: JSONObject) {
        require(json.getInt("version") == db.version) { "نسخهٔ دیتابیس پشتیبان با برنامه سازگار نیست" }
        for (table in tables) {
            val columns = mutableSetOf<String>()
            db.query("PRAGMA table_info(`$table`)").use { while (it.moveToNext()) columns += it.getString(1) }
            val rows = json.getJSONArray(table)
            for (i in 0 until rows.length()) require(rows.getJSONObject(i).keys().asSequence().toSet() == columns) {
                "ساختار دیتابیس نامعتبر است"
            }
        }
    }
    fun restore(db: SupportSQLiteDatabase, json: JSONObject) {
        validate(db, json)
        for (table in tables.reversed()) db.execSQL("DELETE FROM `$table`")
        for (table in tables) {
            val rows = json.getJSONArray(table)
            for (i in 0 until rows.length()) {
                val row = rows.getJSONObject(i)
                val values = ContentValues()
                for (key in row.keys()) when (val value = row.get(key)) {
                    JSONObject.NULL -> values.putNull(key)
                    is Int -> values.put(key, value)
                    is Long -> values.put(key, value)
                    is Number -> values.put(key, value.toDouble())
                    is String -> values.put(key, value)
                    else -> error("Invalid database value")
                }
                check(db.insert(table, SQLiteDatabase.CONFLICT_ABORT, values) != -1L)
            }
        }
    }
}
