package com.lxj.reader.data.cache

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.lxj.reader.model.CacheStats
import com.lxj.reader.model.DocumentEngineException
import com.lxj.reader.model.DocumentFormat
import com.lxj.reader.model.EngineError
import com.lxj.reader.model.RecentDocument
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.net.URLDecoder
import java.security.MessageDigest

class SandboxCacheManager(private val context: Context) {

    private val cacheDir: File
        get() = File(context.filesDir, CACHE_FOLDER_NAME).apply {
            if (!exists()) mkdirs()
        }

    suspend fun importUriToSandbox(
        uri: Uri,
        intentMimeType: String? = null,
        resolver: ContentResolver = context.contentResolver
    ): Result<RecentDocument> = withContext(Dispatchers.IO) {
        runCatching {
            val displayName = resolveDisplayName(uri, resolver)
            val tempFile = File(cacheDir, "tmp_${System.nanoTime()}.bin")
            val digest = MessageDigest.getInstance("SHA-256")
            var totalBytes = 0L

            try {
                val inputStream = openUriStream(uri, resolver)
                    ?: throw DocumentEngineException(
                        EngineError.UnsupportedOrCorrupted("无法读取外部文件（临时访问权限可能已失效）")
                    )
                inputStream.use { input ->
                    FileOutputStream(tempFile).use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            digest.update(buffer, 0, read)
                            output.write(buffer, 0, read)
                            totalBytes += read
                        }
                        output.flush()
                    }
                }

                val sniff = MagicBytesSniffer.detect(tempFile, displayName)
                if (sniff.isEncrypted) {
                    tempFile.delete()
                    throw DocumentEngineException(EngineError.EncryptedDocumentNotSupported)
                }

                val resolvedMime = runCatching { resolver.getType(uri) }.getOrNull()
                val format = sniff.format
                    ?: inferFormatFromMime(resolvedMime)
                    ?: inferFormatFromMime(intentMimeType)
                    ?: inferMarkdownIfPlainText(resolvedMime ?: intentMimeType, displayName)
                    ?: throw DocumentEngineException(
                        EngineError.UnsupportedOrCorrupted(
                            "不支持的文件格式（仅支持 PDF / DOC / DOCX / WPS / XLS / XLSX / ET / MD）"
                        )
                    )

                val sha256 = digest.digest().joinToString("") { "%02x".format(it) }
                val finalFile = File(cacheDir, "$sha256.${format.primaryExtension}")
                if (finalFile.exists()) {
                    tempFile.delete()
                } else {
                    if (!tempFile.renameTo(finalFile)) {
                        tempFile.copyTo(finalFile, overwrite = true)
                        tempFile.delete()
                    }
                }

                val cleanDisplayName = if (displayName == "未命名文档") {
                    "未命名文档.${format.primaryExtension}"
                } else {
                    displayName
                }

                RecentDocument(
                    id = sha256,
                    displayName = cleanDisplayName,
                    format = format,
                    cachedPath = finalFile.absolutePath,
                    fileSizeBytes = totalBytes,
                    lastOpenedAt = System.currentTimeMillis()
                )
            } catch (t: Throwable) {
                tempFile.delete()
                throw t
            }
        }
    }

    private fun openUriStream(uri: Uri, resolver: ContentResolver): InputStream? {
        runCatching { resolver.openInputStream(uri) }.getOrNull()?.let { return it }
        runCatching { resolver.openAssetFileDescriptor(uri, "r")?.createInputStream() }
            .getOrNull()?.let { return it }
        if (resolver !== context.contentResolver) {
            runCatching { context.contentResolver.openInputStream(uri) }.getOrNull()?.let { return it }
        }
        return null
    }

    fun deleteCachedFile(path: String) {
        runCatching {
            val file = File(path)
            if (file.exists() && file.canonicalPath.startsWith(cacheDir.canonicalPath)) {
                file.delete()
            }
        }
    }

    fun clearAll() {
        runCatching {
            cacheDir.listFiles()?.forEach { it.delete() }
        }
    }

    fun getCacheStats(): CacheStats {
        val files = cacheDir.listFiles()?.filter { it.isFile } ?: emptyList()
        return CacheStats(
            fileCount = files.size,
            totalBytes = files.sumOf { it.length() }
        )
    }

    private fun resolveDisplayName(uri: Uri, resolver: ContentResolver): String {
        if (uri.scheme == "content") {
            runCatching {
                resolver.query(
                    uri,
                    arrayOf(OpenableColumns.DISPLAY_NAME),
                    null,
                    null,
                    null
                )?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0) {
                            val name = cursor.getString(idx)
                            if (!name.isNullOrBlank()) return name.trim()
                        }
                    }
                }
            }
            for (param in listOf("filename", "name", "file", "title")) {
                val q = runCatching { uri.getQueryParameter(param) }.getOrNull()
                if (!q.isNullOrBlank()) return extractNameFromRawUriSegment(q)
            }
        }
        val fromSegment = extractNameFromRawUriSegment(uri.lastPathSegment)
        return fromSegment.ifBlank { "未命名文档" }
    }

    private fun inferMarkdownIfPlainText(mimeType: String?, displayName: String): DocumentFormat? {
        val lowerName = displayName.lowercase()
        if (lowerName.endsWith(".md") || lowerName.endsWith(".markdown")) {
            return DocumentFormat.MARKDOWN
        }
        return null
    }

    companion object {
        private const val CACHE_FOLDER_NAME = "doc_cache"

        fun extractNameFromRawUriSegment(raw: String?): String {
            if (raw.isNullOrBlank()) return ""
            val decoded = runCatching { URLDecoder.decode(raw, "UTF-8") }.getOrDefault(raw)
            return decoded
                .substringBefore('?')
                .substringBefore('#')
                .substringAfterLast('/')
                .substringAfterLast(':')
                .trim()
        }

        fun inferFormatFromMime(mimeType: String?): DocumentFormat? = when (mimeType?.lowercase()?.substringBefore(';')?.trim()) {
            "application/pdf" -> DocumentFormat.PDF
            "application/msword",
            "application/vnd.ms-word",
            "application/doc",
            "application/ms-doc",
            "application/wps-office.doc" -> DocumentFormat.DOC
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            "application/wps-office.docx" -> DocumentFormat.DOCX
            "application/wps-office.wps",
            "application/wps-office.wpt",
            "application/kswps",
            "application/vnd.ms-works" -> DocumentFormat.WPS
            "application/vnd.ms-excel",
            "application/excel",
            "application/x-excel",
            "application/x-msexcel",
            "application/wps-office.xls" -> DocumentFormat.XLS
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            "application/vnd.ms-excel.sheet.macroenabled.12",
            "application/wps-office.xlsx" -> DocumentFormat.XLSX
            "application/wps-office.et",
            "application/wps-office.ett",
            "application/kset" -> DocumentFormat.ET
            "text/markdown",
            "text/x-markdown",
            "application/markdown" -> DocumentFormat.MARKDOWN
            else -> null
        }
    }
}
