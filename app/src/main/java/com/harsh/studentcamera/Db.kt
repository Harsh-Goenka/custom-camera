package com.harsh.studentcamera

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

data class Session(
    val id: Long,
    val school: String,
    val group: String,
    val prefix: String,
    val nextNumber: Int,
    val createdAt: Long,
    val savedCount: Int = 0,
    val firstNumber: Int? = null,
    val lastNumber: Int? = null,
) {
    val title get() = if (group.isBlank()) school else "$school · $group"
    val folder get() = Naming.folderName(school, group)
}

object Status {
    const val PENDING = "pending"
    const val SAVED = "saved"
    const val FAILED = "failed"
}

data class Photo(
    val id: Long,
    val sessionId: Long,
    val number: Int,
    val name: String,
    val uri: String?,
    val tempPath: String?,
    val status: String,
    val createdAt: Long,
)

/**
 * SQLite store. Photo numbers are reserved inside a transaction before the shutter fires,
 * so a crash never hands out the same number twice.
 */
class Db private constructor(context: Context) :
    SQLiteOpenHelper(context.applicationContext, "studentcamera.db", null, 1) {

    companion object {
        @Volatile private var instance: Db? = null
        fun get(context: Context): Db =
            instance ?: synchronized(this) { instance ?: Db(context).also { instance = it } }
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE sessions(
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                school TEXT NOT NULL,
                grp TEXT NOT NULL DEFAULT '',
                prefix TEXT NOT NULL,
                next_number INTEGER NOT NULL,
                created_at INTEGER NOT NULL)"""
        )
        db.execSQL(
            """CREATE TABLE photos(
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                session_id INTEGER NOT NULL,
                number INTEGER NOT NULL,
                name TEXT NOT NULL,
                uri TEXT,
                temp_path TEXT,
                status TEXT NOT NULL,
                created_at INTEGER NOT NULL)"""
        )
        db.execSQL("CREATE INDEX photos_session ON photos(session_id, number)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {}

    // ---------- sessions ----------

    fun createSession(school: String, group: String, prefix: String, start: Int): Long {
        val v = ContentValues().apply {
            put("school", school.trim())
            put("grp", group.trim())
            put("prefix", prefix)
            put("next_number", start.coerceAtLeast(0))
            put("created_at", System.currentTimeMillis())
        }
        return writableDatabase.insertOrThrow("sessions", null, v)
    }

    fun updateSession(id: Long, prefix: String, nextNumber: Int) {
        val v = ContentValues().apply {
            put("prefix", prefix)
            put("next_number", nextNumber.coerceAtLeast(0))
        }
        writableDatabase.update("sessions", v, "id=?", arrayOf(id.toString()))
    }

    fun deleteSessionRecord(id: Long) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("photos", "session_id=?", arrayOf(id.toString()))
            db.delete("sessions", "id=?", arrayOf(id.toString()))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    private val sessionQuery = """
        SELECT s.id, s.school, s.grp, s.prefix, s.next_number, s.created_at,
          (SELECT COUNT(DISTINCT number) FROM photos p WHERE p.session_id = s.id AND p.status = 'saved'),
          (SELECT MIN(number) FROM photos p WHERE p.session_id = s.id AND p.status = 'saved'),
          (SELECT MAX(number) FROM photos p WHERE p.session_id = s.id AND p.status = 'saved')
        FROM sessions s"""

    private fun Cursor.toSession() = Session(
        id = getLong(0), school = getString(1), group = getString(2), prefix = getString(3),
        nextNumber = getInt(4), createdAt = getLong(5), savedCount = getInt(6),
        firstNumber = if (isNull(7)) null else getInt(7),
        lastNumber = if (isNull(8)) null else getInt(8),
    )

    fun session(id: Long): Session? =
        readableDatabase.rawQuery("$sessionQuery WHERE s.id = ?", arrayOf(id.toString())).use { c ->
            if (c.moveToFirst()) c.toSession() else null
        }

    fun sessions(): List<Session> =
        readableDatabase.rawQuery("$sessionQuery ORDER BY s.created_at DESC", null).use { c ->
            buildList { while (c.moveToNext()) add(c.toSession()) }
        }

    // ---------- photos ----------

    private fun Cursor.toPhoto() = Photo(
        id = getLong(0), sessionId = getLong(1), number = getInt(2), name = getString(3),
        uri = if (isNull(4)) null else getString(4),
        tempPath = if (isNull(5)) null else getString(5),
        status = getString(6), createdAt = getLong(7),
    )

    private val photoCols = "id, session_id, number, name, uri, temp_path, status, created_at"

    /**
     * Reserves the next number (or the retake number) and inserts a pending row.
     * Runs in one transaction so numbering survives crashes.
     */
    fun reserve(sessionId: Long, retakeNumber: Int?): Photo {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val s = session(sessionId) ?: error("Session not found")
            val number = retakeNumber ?: s.nextNumber
            if (retakeNumber == null) {
                db.execSQL("UPDATE sessions SET next_number = ? WHERE id = ?", arrayOf<Any>(number + 1, sessionId))
            }
            val now = System.currentTimeMillis()
            val name = Naming.fileName(s.prefix, number)
            val v = ContentValues().apply {
                put("session_id", sessionId)
                put("number", number)
                put("name", name)
                put("status", Status.PENDING)
                put("created_at", now)
            }
            val id = db.insertOrThrow("photos", null, v)
            db.setTransactionSuccessful()
            return Photo(id, sessionId, number, name, null, null, Status.PENDING, now)
        } finally {
            db.endTransaction()
        }
    }

    fun setTempPath(photoId: Long, path: String) {
        val v = ContentValues().apply { put("temp_path", path) }
        writableDatabase.update("photos", v, "id=?", arrayOf(photoId.toString()))
    }

    /** Marks the photo saved and removes older rows for the same number (a retake replaces them). */
    fun markSaved(photo: Photo, uri: String) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete(
                "photos", "session_id=? AND number=? AND id<>? AND status=?",
                arrayOf(photo.sessionId.toString(), photo.number.toString(), photo.id.toString(), Status.SAVED)
            )
            val v = ContentValues().apply {
                put("uri", uri)
                putNull("temp_path")
                put("status", Status.SAVED)
            }
            db.update("photos", v, "id=?", arrayOf(photo.id.toString()))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun markFailed(photoId: Long) {
        val v = ContentValues().apply { put("status", Status.FAILED) }
        writableDatabase.update("photos", v, "id=?", arrayOf(photoId.toString()))
    }

    fun photo(id: Long): Photo? =
        readableDatabase.rawQuery("SELECT $photoCols FROM photos WHERE id=?", arrayOf(id.toString())).use { c ->
            if (c.moveToFirst()) c.toPhoto() else null
        }

    /** Saved photos of a session, newest number first. */
    fun savedPhotos(sessionId: Long): List<Photo> =
        readableDatabase.rawQuery(
            "SELECT $photoCols FROM photos WHERE session_id=? AND status=? ORDER BY number DESC, id DESC",
            arrayOf(sessionId.toString(), Status.SAVED)
        ).use { c -> buildList { while (c.moveToNext()) add(c.toPhoto()) } }

    fun lastSaved(sessionId: Long): Photo? =
        readableDatabase.rawQuery(
            "SELECT $photoCols FROM photos WHERE session_id=? AND status=? ORDER BY created_at DESC, id DESC LIMIT 1",
            arrayOf(sessionId.toString(), Status.SAVED)
        ).use { c -> if (c.moveToFirst()) c.toPhoto() else null }

    /** Photos not yet written to their destination (pending or failed). */
    fun unsaved(): List<Photo> =
        readableDatabase.rawQuery(
            "SELECT $photoCols FROM photos WHERE status<>? ORDER BY id",
            arrayOf(Status.SAVED)
        ).use { c -> buildList { while (c.moveToNext()) add(c.toPhoto()) } }

    /** Photos whose save failed (USB pulled out, storage full). They wait in app storage. */
    fun failedCount(sessionId: Long): Int =
        readableDatabase.rawQuery(
            "SELECT COUNT(*) FROM photos WHERE session_id=? AND status=?",
            arrayOf(sessionId.toString(), Status.FAILED)
        ).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }

    /**
     * Removes a photo row. If it was the highest number handed out and nothing newer is waiting,
     * the next number steps back so the number is reused.
     */
    fun removePhoto(photo: Photo) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("photos", "id=?", arrayOf(photo.id.toString()))
            val s = session(photo.sessionId)
            val stillUsed = db.rawQuery(
                "SELECT COUNT(*) FROM photos WHERE session_id=? AND number=?",
                arrayOf(photo.sessionId.toString(), photo.number.toString())
            ).use { c -> c.moveToFirst() && c.getInt(0) > 0 }
            if (s != null && !stillUsed && photo.number == s.nextNumber - 1) {
                db.execSQL("UPDATE sessions SET next_number = ? WHERE id = ?", arrayOf<Any>(photo.number, photo.sessionId))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }
}
