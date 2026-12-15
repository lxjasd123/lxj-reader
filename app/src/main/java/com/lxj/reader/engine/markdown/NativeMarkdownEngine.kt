package com.lxj.reader.engine.markdown

import com.lxj.reader.engine.rich.BlockAlignment
import com.lxj.reader.engine.rich.RichBlock
import com.lxj.reader.engine.rich.RichDocument
import com.lxj.reader.engine.rich.RichTableCell
import com.lxj.reader.engine.rich.RichTableRow
import com.lxj.reader.engine.rich.TextSpan
import com.lxj.reader.model.DocumentEngineException
import com.lxj.reader.model.EngineError
import com.lxj.reader.model.NavigationTarget
import com.lxj.reader.model.TocItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.commonmark.ext.gfm.tables.TableBlock
import org.commonmark.ext.gfm.tables.TableBody
import org.commonmark.ext.gfm.tables.TableCell
import org.commonmark.ext.gfm.tables.TableHead
import org.commonmark.ext.gfm.tables.TableRow
import org.commonmark.ext.gfm.tables.TablesExtension
import org.commonmark.node.BlockQuote
import org.commonmark.node.BulletList
import org.commonmark.node.Code
import org.commonmark.node.Emphasis
import org.commonmark.node.FencedCodeBlock
import org.commonmark.node.HardLineBreak
import org.commonmark.node.Heading
import org.commonmark.node.HtmlBlock
import org.commonmark.node.HtmlInline
import org.commonmark.node.Image
import org.commonmark.node.IndentedCodeBlock
import org.commonmark.node.Link
import org.commonmark.node.ListItem
import org.commonmark.node.Node
import org.commonmark.node.OrderedList
import org.commonmark.node.Paragraph
import org.commonmark.node.SoftLineBreak
import org.commonmark.node.StrongEmphasis
import org.commonmark.node.Text
import org.commonmark.node.ThematicBreak
import org.commonmark.parser.Parser
import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

class NativeMarkdownEngine {

    private val parser: Parser = Parser.builder()
        .extensions(listOf(TablesExtension.create()))
        .build()

    suspend fun load(file: File, displayTitle: String): Result<RichDocument> = withContext(Dispatchers.IO) {
        runCatching {
            if (!file.exists()) throw DocumentEngineException(EngineError.FileNotFound)
            val rawBytes = file.readBytes()
            val text = decodeTextSmart(rawBytes)
            parseMarkdownString(text, displayTitle)
        }
    }

    fun parseMarkdownString(markdown: String, displayTitle: String): RichDocument {
        val root = parser.parse(markdown)
        val blocks = mutableListOf<RichBlock>()
        val toc = mutableListOf<TocItem>()

        fun nextIndex(): Int = blocks.size

        fun visitTopLevel(node: Node?, listDepth: Int = 0) {
            var current = node
            while (current != null) {
                when (current) {
                    is Heading -> {
                        val spans = mutableListOf<TextSpan>()
                        collectInlines(current, spans, StyleState(), blocks) { nextIndex() }
                        val plain = spans.joinToString("") { it.text }.trim()
                        val idx = nextIndex()
                        blocks += RichBlock.Heading(
                            index = idx,
                            level = current.level.coerceIn(1, 6),
                            spans = spans,
                            searchableText = plain
                        )
                        if (plain.isNotEmpty()) {
                            toc += TocItem(
                                id = "md_h_$idx",
                                title = plain,
                                level = current.level.coerceIn(1, 6),
                                target = NavigationTarget.RichBlockTarget(idx)
                            )
                        }
                    }

                    is Paragraph -> {
                        val singleImage = current.firstChild as? Image
                        if (singleImage != null && singleImage.next == null) {
                            emitImageBlock(singleImage, blocks) { nextIndex() }
                        } else {
                            val spans = mutableListOf<TextSpan>()
                            collectInlines(current, spans, StyleState(), blocks) { nextIndex() }
                            val plain = spans.joinToString("") { it.text }
                            if (plain.isNotBlank()) {
                                blocks += RichBlock.Paragraph(
                                    index = nextIndex(),
                                    spans = spans,
                                    searchableText = plain
                                )
                            }
                        }
                    }

                    is BlockQuote -> {
                        val spans = mutableListOf<TextSpan>()
                        collectQuoteText(current, spans, blocks) { nextIndex() }
                        val plain = spans.joinToString("") { it.text }.trim()
                        if (plain.isNotEmpty()) {
                            blocks += RichBlock.Quote(
                                index = nextIndex(),
                                spans = spans,
                                searchableText = plain
                            )
                        }
                    }

                    is FencedCodeBlock -> {
                        blocks += RichBlock.CodeBlock(
                            index = nextIndex(),
                            code = current.literal.trimEnd('\n'),
                            language = current.info?.trim()?.takeIf { it.isNotEmpty() }
                        )
                    }

                    is IndentedCodeBlock -> {
                        blocks += RichBlock.CodeBlock(
                            index = nextIndex(),
                            code = current.literal.trimEnd('\n'),
                            language = null
                        )
                    }

                    is BulletList -> {
                        var item = current.firstChild
                        while (item != null) {
                            if (item is ListItem) {
                                emitListItem(item, listDepth, "•", blocks, toc) { nextIndex() }
                            }
                            item = item.next
                        }
                    }

                    is OrderedList -> {
                        var num = current.markerStartNumber ?: 1
                        var item = current.firstChild
                        while (item != null) {
                            if (item is ListItem) {
                                emitListItem(item, listDepth, "${num}.", blocks, toc) { nextIndex() }
                                num++
                            }
                            item = item.next
                        }
                    }

                    is ThematicBreak -> {
                        blocks += RichBlock.Divider(index = nextIndex())
                    }

                    is TableBlock -> {
                        val rows = mutableListOf<RichTableRow>()
                        val allText = StringBuilder()
                        var section = current.firstChild
                        while (section != null) {
                            val isHeaderSection = section is TableHead
                            if (section is TableHead || section is TableBody) {
                                var rowNode = section.firstChild
                                while (rowNode != null) {
                                    if (rowNode is TableRow) {
                                        val cells = mutableListOf<RichTableCell>()
                                        var cellNode = rowNode.firstChild
                                        while (cellNode != null) {
                                            if (cellNode is TableCell) {
                                                val spans = mutableListOf<TextSpan>()
                                                collectInlines(cellNode, spans, StyleState(), blocks) { nextIndex() }
                                                val plain = spans.joinToString("") { it.text }.trim()
                                                allText.append(plain).append(' ')
                                                val align = when (cellNode.alignment) {
                                                    TableCell.Alignment.CENTER -> BlockAlignment.CENTER
                                                    TableCell.Alignment.RIGHT -> BlockAlignment.END
                                                    else -> BlockAlignment.START
                                                }
                                                cells += RichTableCell(
                                                    spans = spans,
                                                    plainText = plain,
                                                    alignment = align,
                                                    isHeader = isHeaderSection || cellNode.isHeader
                                                )
                                            }
                                            cellNode = cellNode.next
                                        }
                                        if (cells.isNotEmpty()) {
                                            rows += RichTableRow(cells)
                                        }
                                    }
                                    rowNode = rowNode.next
                                }
                            }
                            section = section.next
                        }
                        if (rows.isNotEmpty()) {
                            blocks += RichBlock.TableBlock(
                                index = nextIndex(),
                                rows = rows,
                                searchableText = allText.toString().trim()
                            )
                        }
                    }

                    is HtmlBlock -> {
                        // Never execute HTML/scripts; show stripped plain text safely if non-empty
                        val stripped = current.literal
                            .replace(Regex("<[^>]+>"), " ")
                            .replace(Regex("\\s+"), " ")
                            .trim()
                        if (stripped.isNotEmpty()) {
                            blocks += RichBlock.Paragraph(
                                index = nextIndex(),
                                spans = listOf(TextSpan(stripped)),
                                searchableText = stripped
                            )
                        }
                    }

                    else -> {
                        visitTopLevel(current.firstChild, listDepth)
                    }
                }
                current = current.next
            }
        }

        visitTopLevel(root.firstChild)

        if (blocks.isEmpty()) {
            blocks += RichBlock.Paragraph(
                index = 0,
                spans = listOf(TextSpan("（空文档）")),
                searchableText = ""
            )
        }

        return RichDocument(
            title = displayTitle,
            blocks = blocks,
            toc = toc
        )
    }

    private fun emitListItem(
        item: ListItem,
        depth: Int,
        marker: String,
        blocks: MutableList<RichBlock>,
        toc: MutableList<TocItem>,
        nextIndex: () -> Int
    ) {
        var child = item.firstChild
        var emittedFirst = false
        while (child != null) {
            when (child) {
                is Paragraph -> {
                    val spans = mutableListOf<TextSpan>()
                    collectInlines(child, spans, StyleState(), blocks, nextIndex)
                    val plain = spans.joinToString("") { it.text }.trim()
                    if (plain.isNotEmpty()) {
                        blocks += RichBlock.BulletListItem(
                            index = nextIndex(),
                            depth = depth,
                            marker = if (!emittedFirst) marker else " ",
                            spans = spans,
                            searchableText = plain
                        )
                        emittedFirst = true
                    }
                }
                is BulletList -> {
                    var nested = child.firstChild
                    while (nested != null) {
                        if (nested is ListItem) {
                            emitListItem(nested, depth + 1, "◦", blocks, toc, nextIndex)
                        }
                        nested = nested.next
                    }
                }
                is OrderedList -> {
                    var num = child.markerStartNumber ?: 1
                    var nested = child.firstChild
                    while (nested != null) {
                        if (nested is ListItem) {
                            emitListItem(nested, depth + 1, "${num}.", blocks, toc, nextIndex)
                            num++
                        }
                        nested = nested.next
                    }
                }
                is FencedCodeBlock -> {
                    blocks += RichBlock.CodeBlock(
                        index = nextIndex(),
                        code = child.literal.trimEnd('\n'),
                        language = child.info?.trim()?.takeIf { it.isNotEmpty() }
                    )
                }
            }
            child = child.next
        }
    }

    private fun collectQuoteText(
        quote: BlockQuote,
        outSpans: MutableList<TextSpan>,
        blocks: MutableList<RichBlock>,
        nextIndex: () -> Int
    ) {
        var child = quote.firstChild
        var first = true
        while (child != null) {
            if (!first) outSpans += TextSpan("\n")
            when (child) {
                is Paragraph -> collectInlines(child, outSpans, StyleState(), blocks, nextIndex)
                is BlockQuote -> collectQuoteText(child, outSpans, blocks, nextIndex)
                else -> collectInlines(child, outSpans, StyleState(), blocks, nextIndex)
            }
            first = false
            child = child.next
        }
    }

    private fun collectInlines(
        parent: Node,
        outSpans: MutableList<TextSpan>,
        style: StyleState,
        blocks: MutableList<RichBlock>,
        nextIndex: () -> Int
    ) {
        var child = parent.firstChild
        while (child != null) {
            when (child) {
                is Text -> {
                    if (child.literal.isNotEmpty()) {
                        outSpans += style.toSpan(child.literal)
                    }
                }
                is Code -> {
                    outSpans += style.copy(code = true).toSpan(child.literal)
                }
                is Emphasis -> {
                    collectInlines(child, outSpans, style.copy(italic = true), blocks, nextIndex)
                }
                is StrongEmphasis -> {
                    collectInlines(child, outSpans, style.copy(bold = true), blocks, nextIndex)
                }
                is Link -> {
                    val dest = child.destination?.trim()?.takeIf { it.isNotEmpty() }
                    collectInlines(child, outSpans, style.copy(linkUrl = dest, underline = true), blocks, nextIndex)
                }
                is Image -> {
                    val url = child.destination?.trim().orEmpty()
                    val alt = extractPlainText(child).ifBlank { "图片" }
                    if (isRemoteUrl(url)) {
                        outSpans += TextSpan(text = "[已拦截外链图片: $alt]", italic = true)
                    } else {
                        outSpans += TextSpan(text = "[本地图片: $alt]", italic = true)
                    }
                }
                is SoftLineBreak -> {
                    outSpans += style.toSpan("\n")
                }
                is HardLineBreak -> {
                    outSpans += style.toSpan("\n")
                }
                is HtmlInline -> {
                    // Strip raw inline HTML tags safely
                }
                else -> {
                    collectInlines(child, outSpans, style, blocks, nextIndex)
                }
            }
            child = child.next
        }
    }

    private fun emitImageBlock(
        image: Image,
        blocks: MutableList<RichBlock>,
        nextIndex: () -> Int
    ) {
        val url = image.destination?.trim().orEmpty()
        val alt = extractPlainText(image).ifBlank { null }
        blocks += RichBlock.EmbeddedImage(
            index = nextIndex(),
            imageBytes = null,
            altText = alt,
            blockedRemoteUrl = if (isRemoteUrl(url)) url else null
        )
    }

    private fun extractPlainText(node: Node): String {
        val sb = StringBuilder()
        var child = node.firstChild
        while (child != null) {
            if (child is Text) sb.append(child.literal)
            else sb.append(extractPlainText(child))
            child = child.next
        }
        return sb.toString()
    }

    private fun isRemoteUrl(url: String): Boolean {
        val lower = url.lowercase()
        return lower.startsWith("http://") ||
            lower.startsWith("https://") ||
            lower.startsWith("//") ||
            lower.startsWith("ftp://")
    }

    private data class StyleState(
        val bold: Boolean = false,
        val italic: Boolean = false,
        val underline: Boolean = false,
        val code: Boolean = false,
        val linkUrl: String? = null
    ) {
        fun toSpan(text: String) = TextSpan(
            text = text,
            bold = bold,
            italic = italic,
            underline = underline,
            code = code,
            linkUrl = linkUrl
        )
    }

    companion object {
        fun decodeTextSmart(bytes: ByteArray): String {
            if (bytes.isEmpty()) return ""
            // Check UTF-8 BOM
            if (bytes.size >= 3 &&
                bytes[0] == 0xEF.toByte() &&
                bytes[1] == 0xBB.toByte() &&
                bytes[2] == 0xBF.toByte()
            ) {
                return String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
            }
            // Check UTF-16LE / UTF-16BE BOM
            if (bytes.size >= 2) {
                if (bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) {
                    return String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
                }
                if (bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
                    return String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
                }
            }
            // Strict UTF-8 validation
            val utf8Result = runCatching {
                val decoder = Charsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                decoder.decode(ByteBuffer.wrap(bytes)).toString()
            }
            if (utf8Result.isSuccess) return utf8Result.getOrThrow()

            // Fallback to GB18030 for Chinese Windows Markdown files
            return runCatching {
                String(bytes, Charset.forName("GB18030"))
            }.getOrElse {
                String(bytes, Charsets.UTF_8)
            }
        }
    }
}
