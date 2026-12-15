package com.lxj.reader.data.repository

import android.content.ContentResolver
import android.net.Uri
import com.lxj.reader.data.cache.SandboxCacheManager
import com.lxj.reader.data.db.LxjReaderDatabaseHelper
import com.lxj.reader.model.BookmarkItem
import com.lxj.reader.model.CacheStats
import com.lxj.reader.model.NavigationTarget
import com.lxj.reader.model.RecentDocument
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

class DocumentRepository(
    private val db: LxjReaderDatabaseHelper,
    private val cacheManager: SandboxCacheManager
) {
    private val _recentDocuments = MutableStateFlow<List<RecentDocument>>(emptyList())
    val recentDocuments: StateFlow<List<RecentDocument>> = _recentDocuments.asStateFlow()

    private val _cacheStats = MutableStateFlow(CacheStats(0, 0L))
    val cacheStats: StateFlow<CacheStats> = _cacheStats.asStateFlow()

    suspend fun refresh() = withContext(Dispatchers.IO) {
        _recentDocuments.value = db.getAllRecentDocuments()
        _cacheStats.value = cacheManager.getCacheStats()
    }

    suspend fun importAndRecord(
        uri: Uri,
        intentMimeType: String? = null,
        contentResolver: ContentResolver? = null
    ): Result<RecentDocument> {
        val result = if (contentResolver != null) {
            cacheManager.importUriToSandbox(uri, intentMimeType, contentResolver)
        } else {
            cacheManager.importUriToSandbox(uri, intentMimeType)
        }
        result.onSuccess { doc ->
            withContext(Dispatchers.IO) {
                db.upsertRecentDocument(doc)
                _recentDocuments.value = db.getAllRecentDocuments()
                _cacheStats.value = cacheManager.getCacheStats()
            }
        }
        return result
    }

    suspend fun getDocumentById(docId: String): RecentDocument? = withContext(Dispatchers.IO) {
        db.getRecentDocumentById(docId)
    }

    suspend fun updateProgress(
        docId: String,
        target: NavigationTarget,
        progressPercent: Int,
        progressLabel: String
    ) = withContext(Dispatchers.IO) {
        db.updateReadingProgress(docId, target.toJson(), progressPercent, progressLabel)
        _recentDocuments.value = db.getAllRecentDocuments()
    }

    suspend fun togglePin(docId: String) = withContext(Dispatchers.IO) {
        val current = db.getRecentDocumentById(docId) ?: return@withContext
        db.setPinned(docId, !current.isPinned)
        _recentDocuments.value = db.getAllRecentDocuments()
    }

    suspend fun removeDocumentAndCache(docId: String) = withContext(Dispatchers.IO) {
        val current = db.getRecentDocumentById(docId)
        db.deleteRecentDocument(docId)
        current?.let { cacheManager.deleteCachedFile(it.cachedPath) }
        _recentDocuments.value = db.getAllRecentDocuments()
        _cacheStats.value = cacheManager.getCacheStats()
    }

    suspend fun clearAllCacheAndHistory() = withContext(Dispatchers.IO) {
        cacheManager.clearAll()
        db.deleteAllDocuments()
        _recentDocuments.value = emptyList()
        _cacheStats.value = cacheManager.getCacheStats()
    }

    suspend fun getBookmarks(docId: String): List<BookmarkItem> = withContext(Dispatchers.IO) {
        db.getBookmarksForDocument(docId)
    }

    suspend fun addBookmark(docId: String, label: String, target: NavigationTarget): List<BookmarkItem> =
        withContext(Dispatchers.IO) {
            db.insertBookmark(docId, label, target.toJson())
            db.getBookmarksForDocument(docId)
        }

    suspend fun deleteBookmark(docId: String, bookmarkId: Long): List<BookmarkItem> =
        withContext(Dispatchers.IO) {
            db.deleteBookmark(bookmarkId)
            db.getBookmarksForDocument(docId)
        }
}
