package com.lxj.reader.data.db

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.lxj.reader.model.BookmarkItem
import com.lxj.reader.model.DocumentFormat
import com.lxj.reader.model.RecentDocument

class LxjReaderDatabaseHelper(context: Context) : SQLiteOpenHelper(
    context,
    DATABASE_NAME,
    null,
    DATABASE_VERSION
) {
    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.setForeignKeyConstraintsEnabled(true)
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE recent_documents (
                id TEXT PRIMARY KEY,
                display_name TEXT NOT NULL,
                format TEXT NOT NULL,
                cached_path TEXT NOT NULL,
                file_size_bytes INTEGER NOT NULL,
                last_opened_at INTEGER NOT NULL,
                is_pinned INTEGER NOT NULL DEFAULT 0,
                last_position_json TEXT NOT NULL DEFAULT '{}',
                progress_percent INTEGER NOT NULL DEFAULT 0,
                progress_label TEXT NOT NULL DEFAULT ''
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE bookmarks (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                doc_id TEXT NOT NULL,
                label TEXT NOT NULL,
                target_json TEXT NOT NULL,
                created_at INTEGER NOT NULL,
                FOREIGN KEY(doc_id) REFERENCES recent_documents(id) ON DELETE CASCADE
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX idx_bookmarks_doc_id ON bookmarks(doc_id)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // v1 initial schema
    }

    fun getAllRecentDocuments(): List<RecentDocument> {
        val list = mutableListOf<RecentDocument>()
        readableDatabase.query(
            TABLE_RECENT,
            null,
            null,
            null,
            null,
            null,
            "is_pinned DESC, last_opened_at DESC"
        ).use { cursor ->
            while (cursor.moveToNext()) {
                list += RecentDocument(
                    id = cursor.getString(cursor.getColumnIndexOrThrow("id")),
                    displayName = cursor.getString(cursor.getColumnIndexOrThrow("display_name")),
                    format = DocumentFormat.fromStorageName(
                        cursor.getString(cursor.getColumnIndexOrThrow("format"))
                    ),
                    cachedPath = cursor.getString(cursor.getColumnIndexOrThrow("cached_path")),
                    fileSizeBytes = cursor.getLong(cursor.getColumnIndexOrThrow("file_size_bytes")),
                    lastOpenedAt = cursor.getLong(cursor.getColumnIndexOrThrow("last_opened_at")),
                    isPinned = cursor.getInt(cursor.getColumnIndexOrThrow("is_pinned")) != 0,
                    lastPositionJson = cursor.getString(cursor.getColumnIndexOrThrow("last_position_json")),
                    progressPercent = cursor.getInt(cursor.getColumnIndexOrThrow("progress_percent")),
                    progressLabel = cursor.getString(cursor.getColumnIndexOrThrow("progress_label"))
                )
            }
        }
        return list
    }

    fun getRecentDocumentById(docId: String): RecentDocument? {
        readableDatabase.query(
            TABLE_RECENT,
            null,
            "id = ?",
            arrayOf(docId),
            null,
            null,
            null
        ).use { cursor ->
            if (!cursor.moveToFirst()) return null
            return RecentDocument(
                id = cursor.getString(cursor.getColumnIndexOrThrow("id")),
                displayName = cursor.getString(cursor.getColumnIndexOrThrow("display_name")),
                format = DocumentFormat.fromStorageName(
                    cursor.getString(cursor.getColumnIndexOrThrow("format"))
                ),
                cachedPath = cursor.getString(cursor.getColumnIndexOrThrow("cached_path")),
                fileSizeBytes = cursor.getLong(cursor.getColumnIndexOrThrow("file_size_bytes")),
                lastOpenedAt = cursor.getLong(cursor.getColumnIndexOrThrow("last_opened_at")),
                isPinned = cursor.getInt(cursor.getColumnIndexOrThrow("is_pinned")) != 0,
                lastPositionJson = cursor.getString(cursor.getColumnIndexOrThrow("last_position_json")),
                progressPercent = cursor.getInt(cursor.getColumnIndexOrThrow("progress_percent")),
                progressLabel = cursor.getString(cursor.getColumnIndexOrThrow("progress_label"))
            )
        }
    }

    fun upsertRecentDocument(doc: RecentDocument) {
        val existing = getRecentDocumentById(doc.id)
        val values = ContentValues().apply {
            put("id", doc.id)
            put("display_name", doc.displayName)
            put("format", doc.format.name)
            put("cached_path", doc.cachedPath)
            put("file_size_bytes", doc.fileSizeBytes)
            put("last_opened_at", doc.lastOpenedAt)
            put("is_pinned", if (existing?.isPinned ?: doc.isPinned) 1 else 0)
            put("last_position_json", existing?.lastPositionJson ?: doc.lastPositionJson)
            put("progress_percent", existing?.progressPercent ?: doc.progressPercent)
            put("progress_label", existing?.progressLabel ?: doc.progressLabel)
        }
        writableDatabase.insertWithOnConflict(
            TABLE_RECENT,
            null,
            values,
            SQLiteDatabase.CONFLICT_REPLACE
        )
    }

    fun updateReadingProgress(
        docId: String,
        positionJson: String,
        progressPercent: Int,
        progressLabel: String
    ) {
        val values = ContentValues().apply {
            put("last_position_json", positionJson)
            put("progress_percent", progressPercent.coerceIn(0, 100))
            put("progress_label", progressLabel)
            put("last_opened_at", System.currentTimeMillis())
        }
        writableDatabase.update(TABLE_RECENT, values, "id = ?", arrayOf(docId))
    }

    fun setPinned(docId: String, pinned: Boolean) {
        val values = ContentValues().apply {
            put("is_pinned", if (pinned) 1 else 0)
        }
        writableDatabase.update(TABLE_RECENT, values, "id = ?", arrayOf(docId))
    }

    fun deleteRecentDocument(docId: String) {
        writableDatabase.delete(TABLE_BOOKMARKS, "doc_id = ?", arrayOf(docId))
        writableDatabase.delete(TABLE_RECENT, "id = ?", arrayOf(docId))
    }

    fun deleteAllDocuments() {
        writableDatabase.delete(TABLE_BOOKMARKS, null, null)
        writableDatabase.delete(TABLE_RECENT, null, null)
    }

    fun getBookmarksForDocument(docId: String): List<BookmarkItem> {
        val list = mutableListOf<BookmarkItem>()
        readableDatabase.query(
            TABLE_BOOKMARKS,
            null,
            "doc_id = ?",
            arrayOf(docId),
            null,
            null,
            "created_at DESC"
        ).use { cursor ->
            while (cursor.moveToNext()) {
                list += BookmarkItem(
                    id = cursor.getLong(cursor.getColumnIndexOrThrow("id")),
                    docId = cursor.getString(cursor.getColumnIndexOrThrow("doc_id")),
                    label = cursor.getString(cursor.getColumnIndexOrThrow("label")),
                    targetJson = cursor.getString(cursor.getColumnIndexOrThrow("target_json")),
                    createdAt = cursor.getLong(cursor.getColumnIndexOrThrow("created_at"))
                )
            }
        }
        return list
    }

    fun insertBookmark(docId: String, label: String, targetJson: String): Long {
        val values = ContentValues().apply {
            put("doc_id", docId)
            put("label", label)
            put("target_json", targetJson)
            put("created_at", System.currentTimeMillis())
        }
        return writableDatabase.insert(TABLE_BOOKMARKS, null, values)
    }

    fun deleteBookmark(bookmarkId: Long) {
        writableDatabase.delete(TABLE_BOOKMARKS, "id = ?", arrayOf(bookmarkId.toString()))
    }

    companion object {
        private const val DATABASE_NAME = "lxj_reader.db"
        private const val DATABASE_VERSION = 1
        private const val TABLE_RECENT = "recent_documents"
        private const val TABLE_BOOKMARKS = "bookmarks"
    }
}
