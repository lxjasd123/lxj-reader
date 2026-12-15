package com.lxj.reader.engine.rich

import com.lxj.reader.model.TocItem

enum class BlockAlignment {
    START,
    CENTER,
    END,
    JUSTIFY
}

data class TextSpan(
    val text: String,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val underline: Boolean = false,
    val strikethrough: Boolean = false,
    val code: Boolean = false,
    val fontSizeSp: Float? = null,
    val textColorArgb: Int? = null,
    val highlightColorArgb: Int? = null,
    val linkUrl: String? = null
)

data class RichTableCell(
    val spans: List<TextSpan>,
    val plainText: String,
    val colSpan: Int = 1,
    val rowSpan: Int = 1,
    val bgColorArgb: Int? = null,
    val alignment: BlockAlignment = BlockAlignment.START,
    val isHeader: Boolean = false
)

data class RichTableRow(
    val cells: List<RichTableCell>
)

sealed class RichBlock {
    abstract val index: Int
    abstract val searchableText: String

    data class Heading(
        override val index: Int,
        val level: Int,
        val spans: List<TextSpan>,
        override val searchableText: String,
        val alignment: BlockAlignment = BlockAlignment.START
    ) : RichBlock()

    data class Paragraph(
        override val index: Int,
        val spans: List<TextSpan>,
        override val searchableText: String,
        val alignment: BlockAlignment = BlockAlignment.START,
        val indentLeftDp: Float = 0f,
        val firstLineIndentDp: Float = 0f,
        val spacingBeforeDp: Float = 0f,
        val spacingAfterDp: Float = 8f,
        val bgColorArgb: Int? = null
    ) : RichBlock()

    data class Quote(
        override val index: Int,
        val spans: List<TextSpan>,
        override val searchableText: String
    ) : RichBlock()

    data class CodeBlock(
        override val index: Int,
        val code: String,
        val language: String? = null
    ) : RichBlock() {
        override val searchableText: String get() = code
    }

    data class BulletListItem(
        override val index: Int,
        val depth: Int,
        val marker: String,
        val spans: List<TextSpan>,
        override val searchableText: String
    ) : RichBlock()

    data class EmbeddedImage(
        override val index: Int,
        val imageBytes: ByteArray? = null,
        val widthPx: Int = 0,
        val heightPx: Int = 0,
        val altText: String? = null,
        val blockedRemoteUrl: String? = null
    ) : RichBlock() {
        override val searchableText: String get() = altText.orEmpty()

        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is EmbeddedImage) return false
            return index == other.index &&
                widthPx == other.widthPx &&
                heightPx == other.heightPx &&
                altText == other.altText &&
                blockedRemoteUrl == other.blockedRemoteUrl &&
                (imageBytes?.contentEquals(other.imageBytes ?: ByteArray(0))
                    ?: (other.imageBytes == null))
        }

        override fun hashCode(): Int {
            var result = index
            result = 31 * result + (imageBytes?.contentHashCode() ?: 0)
            result = 31 * result + widthPx
            result = 31 * result + heightPx
            result = 31 * result + (altText?.hashCode() ?: 0)
            result = 31 * result + (blockedRemoteUrl?.hashCode() ?: 0)
            return result
        }
    }

    data class TableBlock(
        override val index: Int,
        val rows: List<RichTableRow>,
        override val searchableText: String
    ) : RichBlock()

    data class Divider(
        override val index: Int
    ) : RichBlock() {
        override val searchableText: String get() = ""
    }
}

data class RichDocument(
    val title: String,
    val blocks: List<RichBlock>,
    val toc: List<TocItem>,
    val compatibilityNotice: String? = null
)

data class RichSearchMatch(
    val blockIndex: Int,
    val startOffset: Int,
    val endOffset: Int,
    val snippet: String
)

object RichDocumentSearch {
    fun search(document: RichDocument, rawQuery: String): List<RichSearchMatch> {
        val query = rawQuery.trim()
        if (query.isEmpty()) return emptyList()
        val matches = mutableListOf<RichSearchMatch>()
        val lowerQuery = query.lowercase()

        for (block in document.blocks) {
            val text = block.searchableText
            if (text.isEmpty()) continue
            val lowerText = text.lowercase()
            var start = 0
            while (true) {
                val found = lowerText.indexOf(lowerQuery, start)
                if (found < 0) break
                val end = found + query.length
                val snippetStart = (found - 18).coerceAtLeast(0)
                val snippetEnd = (end + 28).coerceAtMost(text.length)
                val snippet = text.substring(snippetStart, snippetEnd).replace('\n', ' ')
                matches += RichSearchMatch(
                    blockIndex = block.index,
                    startOffset = found,
                    endOffset = end,
                    snippet = snippet
                )
                start = end
            }
        }
        return matches
    }
}
