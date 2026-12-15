package com.lxj.reader.model

import org.json.JSONObject

enum class FormatGroup(val label: String) {
    ALL("全部"),
    PDF("PDF"),
    WORD("Word/WPS"),
    SPREADSHEET("表格/ET"),
    MARKDOWN("Markdown")
}

enum class DocumentFormat(
    val badge: String,
    val group: FormatGroup,
    val extensions: Set<String>
) {
    PDF("PDF", FormatGroup.PDF, setOf("pdf")),
    DOC("DOC", FormatGroup.WORD, setOf("doc")),
    DOCX("DOCX", FormatGroup.WORD, setOf("docx")),
    WPS("WPS", FormatGroup.WORD, setOf("wps")),
    XLS("XLS", FormatGroup.SPREADSHEET, setOf("xls")),
    XLSX("XLSX", FormatGroup.SPREADSHEET, setOf("xlsx")),
    ET("ET", FormatGroup.SPREADSHEET, setOf("et")),
    MARKDOWN("MD", FormatGroup.MARKDOWN, setOf("md", "markdown"));

    val primaryExtension: String
        get() = extensions.first()

    companion object {
        fun fromExtension(ext: String): DocumentFormat? {
            val normalized = ext.lowercase().removePrefix(".")
            return entries.firstOrNull { normalized in it.extensions }
        }

        fun fromStorageName(name: String): DocumentFormat =
            entries.firstOrNull { it.name == name } ?: PDF
    }
}

data class RecentDocument(
    val id: String,
    val displayName: String,
    val format: DocumentFormat,
    val cachedPath: String,
    val fileSizeBytes: Long,
    val lastOpenedAt: Long,
    val isPinned: Boolean = false,
    val lastPositionJson: String = "{}",
    val progressPercent: Int = 0,
    val progressLabel: String = ""
)

data class BookmarkItem(
    val id: Long,
    val docId: String,
    val label: String,
    val targetJson: String,
    val createdAt: Long
) {
    fun toNavigationTarget(): NavigationTarget? = NavigationTarget.fromJson(targetJson)
}

sealed class EngineError(val userMessage: String) {
    data object EncryptedDocumentNotSupported :
        EngineError("暂不支持打开已加密或受密码保护的文档")

    data class UnsupportedOrCorrupted(val detail: String) :
        EngineError("无法解析该文档：$detail")

    data object FileNotFound :
        EngineError("本地缓存文件不存在，请重新从系统文件选择器打开")
}

class DocumentEngineException(val error: EngineError, cause: Throwable? = null) :
    Exception(error.userMessage, cause)

sealed class NavigationTarget {
    data class PdfPage(val pageIndex: Int, val yFraction: Float = 0f) : NavigationTarget()
    data class RichBlockTarget(val blockIndex: Int, val charOffset: Int = 0) : NavigationTarget()
    data class SheetCellTarget(val sheetIndex: Int, val row: Int, val col: Int) : NavigationTarget()

    fun toJson(): String {
        val obj = JSONObject()
        when (this) {
            is PdfPage -> {
                obj.put("type", "pdf")
                obj.put("page", pageIndex)
                obj.put("y", yFraction.toDouble())
            }
            is RichBlockTarget -> {
                obj.put("type", "rich")
                obj.put("block", blockIndex)
                obj.put("offset", charOffset)
            }
            is SheetCellTarget -> {
                obj.put("type", "sheet")
                obj.put("sheet", sheetIndex)
                obj.put("row", row)
                obj.put("col", col)
            }
        }
        return obj.toString()
    }

    companion object {
        fun fromJson(json: String): NavigationTarget? {
            if (json.isBlank() || json == "{}") return null
            return runCatching {
                val obj = JSONObject(json)
                when (obj.optString("type")) {
                    "pdf" -> PdfPage(
                        pageIndex = obj.optInt("page", 0),
                        yFraction = obj.optDouble("y", 0.0).toFloat()
                    )
                    "rich" -> RichBlockTarget(
                        blockIndex = obj.optInt("block", 0),
                        charOffset = obj.optInt("offset", 0)
                    )
                    "sheet" -> SheetCellTarget(
                        sheetIndex = obj.optInt("sheet", 0),
                        row = obj.optInt("row", 0),
                        col = obj.optInt("col", 0)
                    )
                    else -> null
                }
            }.getOrNull()
        }
    }
}

data class TocItem(
    val id: String,
    val title: String,
    val level: Int,
    val target: NavigationTarget
)

data class CacheStats(
    val fileCount: Int,
    val totalBytes: Long
)
