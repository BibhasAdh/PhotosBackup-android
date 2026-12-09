package com.g8row.photosbackup.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

class FailureRecord(val mediaId: Long, val name: String, val message: String, val at: Long)

/**
 * Remembers which MediaStore items are already in Google Photos, so a re-scan
 * only uploads what is new or changed, plus the items that last failed.
 */
class BackupDatabase private constructor(context: Context) :
    SQLiteOpenHelper(context, "backup.db", null, 1) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE items (
                media_id INTEGER PRIMARY KEY,
                modified INTEGER NOT NULL,
                media_key TEXT NOT NULL,
                bytes INTEGER NOT NULL,
                uploaded INTEGER NOT NULL,
                done_at INTEGER NOT NULL
            )""",
        )
        db.execSQL(
            """CREATE TABLE failures (
                media_id INTEGER PRIMARY KEY,
                name TEXT NOT NULL,
                message TEXT NOT NULL,
                at INTEGER NOT NULL
            )""",
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    /** MediaStore id to the `date_modified` it was backed up at. */
    fun loadDone(): Map<Long, Long> {
        val map = HashMap<Long, Long>()
        readableDatabase.rawQuery("SELECT media_id, modified FROM items", null).use { c ->
            while (c.moveToNext()) map[c.getLong(0)] = c.getLong(1)
        }
        return map
    }

    fun doneCount(): Int =
        readableDatabase.rawQuery("SELECT COUNT(*) FROM items", null).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }

    @Synchronized
    fun markDone(mediaId: Long, modified: Long, mediaKey: String, bytes: Long, uploaded: Boolean) {
        val values = ContentValues().apply {
            put("media_id", mediaId)
            put("modified", modified)
            put("media_key", mediaKey)
            put("bytes", bytes)
            put("uploaded", if (uploaded) 1 else 0)
            put("done_at", System.currentTimeMillis())
        }
        writableDatabase.insertWithOnConflict("items", null, values, SQLiteDatabase.CONFLICT_REPLACE)
        writableDatabase.delete("failures", "media_id = ?", arrayOf(mediaId.toString()))
    }

    @Synchronized
    fun recordFailure(mediaId: Long, name: String, message: String) {
        val values = ContentValues().apply {
            put("media_id", mediaId)
            put("name", name)
            put("message", message)
            put("at", System.currentTimeMillis())
        }
        writableDatabase.insertWithOnConflict("failures", null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun failures(): List<FailureRecord> {
        val list = ArrayList<FailureRecord>()
        readableDatabase.rawQuery("SELECT media_id, name, message, at FROM failures ORDER BY at DESC", null).use { c ->
            while (c.moveToNext()) list += FailureRecord(c.getLong(0), c.getString(1), c.getString(2), c.getLong(3))
        }
        return list
    }

    @Synchronized
    fun clearFailures() {
        writableDatabase.delete("failures", null, null)
    }

    /** Forget everything, so the next run checks the whole library against Google again. */
    @Synchronized
    fun forgetAll() {
        writableDatabase.delete("items", null, null)
        writableDatabase.delete("failures", null, null)
    }

    companion object {
        @Volatile private var instance: BackupDatabase? = null

        fun get(context: Context): BackupDatabase =
            instance ?: synchronized(this) {
                instance ?: BackupDatabase(context.applicationContext).also { instance = it }
            }
    }
}
