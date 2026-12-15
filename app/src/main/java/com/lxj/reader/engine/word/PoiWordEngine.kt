package com.lxj.reader.engine.word

import com.lxj.reader.data.cache.ContainerKind
import com.lxj.reader.data.cache.MagicBytesSniffer
import com.lxj.reader.engine.rich.BlockAlignment
import com.lxj.reader.engine.rich.RichBlock
import com.lxj.reader.engine.rich.RichDocument
import com.lxj.reader.engine.rich.RichTableCell
import com.lxj.reader.engine.rich.RichTableRow
import com.lxj.reader.engine.rich.TextSpan
import com.lxj.reader.model.DocumentEngineException
import com.lxj.reader.model.DocumentFormat
import com.lxj.reader.model.EngineError
import com.lxj.reader.model.NavigationTarget
import com.lxj.reader.model.TocItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.apache.poi.EncryptedDocumentException
import org.apache.poi.hwpf.HWPFDocument
import org.apache.poi.hwpf.usermodel.CharacterRun
import org.apache.poi.hwpf.usermodel.Paragraph
import org.apache.poi.hwpf.usermodel.Range
import org.apache.poi.hwpf.usermodel.TableIterator
import org.apache.poi.poifs.filesystem.DocumentEntry
import org.apache.poi.poifs.filesystem.DocumentInputStream
import org.apache.poi.poifs.filesystem.POIFSFileSystem
import org.apache.poi.xwpf.usermodel.ParagraphAlignment
import org.apache.poi.xwpf.usermodel.UnderlinePatterns
import org.apache.poi.xwpf.usermodel.XWPFDocument
import org.apache.poi.xwpf.usermodel.XWPFHyperlinkRun
import org.apache.poi.xwpf.usermodel.XWPFParagraph
import org.apache.poi.xwpf.usermodel.XWPFTable
import java.io.File
import java.io.FileInputStream
import java.nio.charset.Charset
import java.util.zip.ZipFile
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element
import org.w3c.dom.Node

class PoiWordEngine : WordDocumentEngine {

    override val backend: WordEngineBackend = WordEngineBackend.POI_NATIVE
    override fun isAvailable(): Boolean = true

    override suspend fun load(
        file: File,
        format: DocumentFormat,
        displayTitle: String
    ): Result<RichDocument> = withContext(Dispatchers.IO) {
        runCatching {
            if (!file.exists()) throw DocumentEngineException(EngineError.FileNotFound)

            val sniff = MagicBytesSniffer.detect(file, file.name)
            if (sniff.isEncrypted) {
                throw DocumentEngineException(EngineError.EncryptedDocumentNotSupported)
            }

            when (sniff.containerKind) {
                ContainerKind.OOXML_ZIP -> parseOoxmlWithFallback(file, displayTitle)
                ContainerKind.OLE2 -> parseOle2WordOrWps(file, displayTitle)
                ContainerKind.RTF -> parseRtfFallback(file, displayTitle)
                else -> {
                    // Last-ditch check for plain XML/RTF/UTF-8 text disguised as .wps/.doc
                    val text = file.readText(Charsets.UTF_8).trim()
                    if (text.startsWith("{\\rtf")) {
                        parseRtfFallback(file, displayTitle)
                    } else {
                        throw DocumentEngineException(
                            EngineError.UnsupportedOrCorrupted("文件头不符合 Word/WPS 文档结构")
                        )
                    }
                }
            }
        }.recoverCatching { err ->
            when {
                err is DocumentEngineException -> throw err
                err is EncryptedDocumentException ||
                    err.message?.contains("encrypt", ignoreCase = true) == true ||
                    err.message?.contains("password", ignoreCase = true) == true -> {
                    throw DocumentEngineException(EngineError.EncryptedDocumentNotSupported, err)
                }
                else -> throw DocumentEngineException(
                    EngineError.UnsupportedOrCorrupted(err.message ?: "文档解析失败"),
                    err
                )
            }
        }
    }

    private fun parseOoxmlWithFallback(file: File, displayTitle: String): RichDocument {
        val primary = runCatching { parseDocxViaPoi(file, displayTitle) }
        if (primary.isSuccess) return primary.getOrThrow()

        val err = primary.exceptionOrNull()
        if (err is EncryptedDocumentException ||
            err?.message?.contains("encrypt", ignoreCase = true) == true
        ) {
            throw DocumentEngineException(EngineError.EncryptedDocumentNotSupported, err)
        }

        // Resilient OOXML fallback for Kingsoft WPS OOXML variants with custom namespaces
        return parseDocxXmlResilient(file, displayTitle)
    }

    private fun parseDocxViaPoi(file: File, displayTitle: String): RichDocument {
        val blocks = mutableListOf<RichBlock>()
        val toc = mutableListOf<TocItem>()

        FileInputStream(file).use { fis ->
            XWPFDocument(fis).use { doc ->
                val styles = doc.styles
                for (element in doc.bodyElements) {
                    when (element) {
                        is XWPFParagraph -> {
                            appendDocxParagraph(doc, element, styles, blocks, toc)
                        }
                        is XWPFTable -> {
                            appendDocxTable(doc, element, blocks)
                        }
                    }
                }
            }
        }

        if (blocks.isEmpty()) {
            blocks += RichBlock.Paragraph(
                index = 0,
                spans = listOf(TextSpan("（文档无可见正文内容）")),
                searchableText = ""
            )
        }

        return RichDocument(title = displayTitle, blocks = blocks, toc = toc)
    }

    private fun appendDocxParagraph(
        doc: XWPFDocument,
        paragraph: XWPFParagraph,
        styles: org.apache.poi.xwpf.usermodel.XWPFStyles?,
        blocks: MutableList<RichBlock>,
        toc: MutableList<TocItem>
    ) {
        val spans = mutableListOf<TextSpan>()
        val pendingImages = mutableListOf<RichBlock.EmbeddedImage>()

        for (run in paragraph.runs) {
            val linkUrl = if (run is XWPFHyperlinkRun) {
                runCatching { doc.getHyperlinkByID(run.hyperlinkId)?.url }.getOrNull()
            } else {
                null
            }

            val textColor = parseHexColor(run.color)
            val highlightColor = parseHighlightColor(run.textHighlightColor?.toString())
            val fontSize = run.fontSizeAsDouble?.toFloat()?.takeIf { it in 6f..72f }
            val runText = run.text().orEmpty()
            if (runText.isNotEmpty()) {
                spans += TextSpan(
                    text = runText,
                    bold = run.isBold,
                    italic = run.isItalic,
                    underline = run.underline != UnderlinePatterns.NONE || linkUrl != null,
                    strikethrough = run.isStrikeThrough,
                    fontSizeSp = fontSize,
                    textColorArgb = textColor,
                    highlightColorArgb = highlightColor,
                    linkUrl = linkUrl
                )
            }

            // Extract embedded pictures safely without touching java.awt
            for (pic in run.embeddedPictures) {
                val bytes = runCatching { pic.pictureData?.data }.getOrNull()
                if (bytes != null && bytes.isNotEmpty() && bytes.size <= MAX_IMAGE_BYTES) {
                    pendingImages += RichBlock.EmbeddedImage(
                        index = -1,
                        imageBytes = bytes,
                        altText = pic.description?.takeIf { it.isNotBlank() }
                    )
                }
            }
        }

        val plain = spans.joinToString("") { it.text }.trim()
        val alignment = mapParagraphAlignment(paragraph.alignment)
        val headingLevel = detectHeadingLevel(paragraph, styles)
        val bgColor = runCatching {
            parseHexColor(paragraph.ctp?.pPr?.shd?.fill?.toString())
        }.getOrNull()

        if (plain.isNotEmpty()) {
            val idx = blocks.size
            if (headingLevel != null) {
                blocks += RichBlock.Heading(
                    index = idx,
                    level = headingLevel,
                    spans = spans,
                    searchableText = plain,
                    alignment = alignment
                )
                toc += TocItem(
                    id = "word_h_$idx",
                    title = plain,
                    level = headingLevel,
                    target = NavigationTarget.RichBlockTarget(idx)
                )
            } else if (paragraph.numID != null) {
                val depth = paragraph.numIlvl?.toInt()?.coerceIn(0, 4) ?: 0
                val marker = if (paragraph.numFmt == "bullet") "•" else "▪"
                blocks += RichBlock.BulletListItem(
                    index = idx,
                    depth = depth,
                    marker = marker,
                    spans = spans,
                    searchableText = plain
                )
            } else {
                val leftIndentDp = (paragraph.indentationLeft.coerceAtLeast(0) / 20f).coerceAtMost(72f)
                val firstLineDp = (paragraph.indentationFirstLine.coerceAtLeast(0) / 20f).coerceAtMost(48f)
                val spaceBeforeDp = (paragraph.spacingBefore.coerceAtLeast(0) / 20f).coerceAtMost(24f)
                val spaceAfterDp = if (paragraph.spacingAfter >= 0) {
                    (paragraph.spacingAfter / 20f).coerceIn(4f, 24f)
                } else {
                    8f
                }
                blocks += RichBlock.Paragraph(
                    index = idx,
                    spans = spans,
                    searchableText = plain,
                    alignment = alignment,
                    indentLeftDp = leftIndentDp,
                    firstLineIndentDp = firstLineDp,
                    spacingBeforeDp = spaceBeforeDp,
                    spacingAfterDp = spaceAfterDp,
                    bgColorArgb = bgColor
                )
            }
        }

        for (img in pendingImages) {
            blocks += img.copy(index = blocks.size)
        }
    }

    private fun appendDocxTable(
        doc: XWPFDocument,
        table: XWPFTable,
        blocks: MutableList<RichBlock>
    ) {
        val rows = mutableListOf<RichTableRow>()
        val searchBuf = StringBuilder()

        for ((rowIdx, row) in table.rows.withIndex()) {
            val cells = mutableListOf<RichTableCell>()
            for (cell in row.tableCells) {
                val cellSpans = mutableListOf<TextSpan>()
                for ((pIdx, p) in cell.paragraphs.withIndex()) {
                    if (pIdx > 0) cellSpans += TextSpan("\n")
                    for (run in p.runs) {
                        val linkUrl = if (run is XWPFHyperlinkRun) {
                            runCatching { doc.getHyperlinkByID(run.hyperlinkId)?.url }.getOrNull()
                        } else null
                        val t = run.text().orEmpty()
                        if (t.isNotEmpty()) {
                            cellSpans += TextSpan(
                                text = t,
                                bold = run.isBold,
                                italic = run.isItalic,
                                underline = run.underline != UnderlinePatterns.NONE || linkUrl != null,
                                strikethrough = run.isStrikeThrough,
                                fontSizeSp = run.fontSizeAsDouble?.toFloat()?.takeIf { it in 6f..48f },
                                textColorArgb = parseHexColor(run.color),
                                linkUrl = linkUrl
                            )
                        }
                    }
                }
                val plain = cellSpans.joinToString("") { it.text }.trim()
                searchBuf.append(plain).append(' ')
                val colSpan = runCatching {
                    cell.ctTc?.tcPr?.gridSpan?.`val`?.toInt()?.coerceAtLeast(1) ?: 1
                }.getOrDefault(1)
                val bg = runCatching { parseHexColor(cell.color) }.getOrNull()
                val align = cell.paragraphs.firstOrNull()?.let { mapParagraphAlignment(it.alignment) }
                    ?: BlockAlignment.START
                cells += RichTableCell(
                    spans = cellSpans.ifEmpty { listOf(TextSpan("")) },
                    plainText = plain,
                    colSpan = colSpan,
                    bgColorArgb = bg,
                    alignment = align,
                    isHeader = rowIdx == 0
                )
            }
            if (cells.isNotEmpty()) rows += RichTableRow(cells)
        }

        if (rows.isNotEmpty()) {
            blocks += RichBlock.TableBlock(
                index = blocks.size,
                rows = rows,
                searchableText = searchBuf.toString().trim()
            )
        }
    }

    private fun parseDocxXmlResilient(file: File, displayTitle: String): RichDocument {
        val blocks = mutableListOf<RichBlock>()
        val toc = mutableListOf<TocItem>()

        ZipFile(file).use { zip ->
            val relsMap = readOoxmlRelationships(zip)
            val docEntry = zip.getEntry("word/document.xml")
                ?: throw DocumentEngineException(EngineError.UnsupportedOrCorrupted("OOXML 中缺少正文定义"))
            val factory = DocumentBuilderFactory.newInstance().apply {
                isNamespaceAware = true
                runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            }
            val xmlDoc = zip.getInputStream(docEntry).use { factory.newDocumentBuilder().parse(it) }
            val bodyList = xmlDoc.getElementsByTagNameNS("*", "body")
            if (bodyList.length > 0) {
                val body = bodyList.item(0)
                val children = body.childNodes
                for (i in 0 until children.length) {
                    val child = children.item(i) as? Element ?: continue
                    when (child.localName) {
                        "p" -> parseXmlParagraph(child, relsMap, blocks, toc)
                        "tbl" -> parseXmlTable(child, relsMap, blocks)
                    }
                }
            }
        }

        return RichDocument(
            title = displayTitle,
            blocks = blocks.ifEmpty {
                listOf(RichBlock.Paragraph(0, listOf(TextSpan("（空文档）")), ""))
            },
            toc = toc,
            compatibilityNotice = "已启用 OOXML 增强兼容模式解析文档"
        )
    }

    private fun parseXmlParagraph(
        pElem: Element,
        relsMap: Map<String, String>,
        blocks: MutableList<RichBlock>,
        toc: MutableList<TocItem>
    ) {
        val spans = mutableListOf<TextSpan>()
        var headingLevel: Int? = null
        val children = pElem.childNodes
        for (i in 0 until children.length) {
            val child = children.item(i) as? Element ?: continue
            when (child.localName) {
                "pPr" -> {
                    val pStyleNodes = child.getElementsByTagNameNS("*", "pStyle")
                    if (pStyleNodes.length > 0) {
                        val styleVal = (pStyleNodes.item(0) as? Element)?.getAttributeNS("*", "val")
                            ?: (pStyleNodes.item(0) as? Element)?.getAttribute("w:val")
                        headingLevel = parseHeadingLevelFromStyleName(styleVal)
                    }
                }
                "r" -> extractXmlRun(child, null, spans)
                "hyperlink" -> {
                    val rId = child.getAttributeNS(
                        "http://schemas.openxmlformats.org/officeDocument/2006/relationships",
                        "id"
                    ).ifBlank { child.getAttribute("r:id") }
                    val url = relsMap[rId]
                    val runs = child.getElementsByTagNameNS("*", "r")
                    for (r in 0 until runs.length) {
                        extractXmlRun(runs.item(r) as Element, url, spans)
                    }
                }
            }
        }
        val plain = spans.joinToString("") { it.text }.trim()
        if (plain.isEmpty()) return
        val idx = blocks.size
        if (headingLevel != null) {
            blocks += RichBlock.Heading(idx, headingLevel, spans, plain)
            toc += TocItem("xml_h_$idx", plain, headingLevel, NavigationTarget.RichBlockTarget(idx))
        } else {
            blocks += RichBlock.Paragraph(idx, spans, plain)
        }
    }

    private fun parseXmlTable(
        tblElem: Element,
        relsMap: Map<String, String>,
        blocks: MutableList<RichBlock>
    ) {
        val rows = mutableListOf<RichTableRow>()
        val searchBuf = StringBuilder()
        val trNodes = tblElem.childNodes
        var rowIndex = 0
        for (i in 0 until trNodes.length) {
            val tr = trNodes.item(i) as? Element ?: continue
            if (tr.localName != "tr") continue
            val cells = mutableListOf<RichTableCell>()
            val tcNodes = tr.childNodes
            for (j in 0 until tcNodes.length) {
                val tc = tcNodes.item(j) as? Element ?: continue
                if (tc.localName != "tc") continue
                val cellSpans = mutableListOf<TextSpan>()
                val pNodes = tc.getElementsByTagNameNS("*", "p")
                for (p in 0 until pNodes.length) {
                    if (p > 0) cellSpans += TextSpan("\n")
                    val runs = (pNodes.item(p) as Element).getElementsByTagNameNS("*", "r")
                    for (r in 0 until runs.length) {
                        extractXmlRun(runs.item(r) as Element, null, cellSpans)
                    }
                }
                val plain = cellSpans.joinToString("") { it.text }.trim()
                searchBuf.append(plain).append(' ')
                cells += RichTableCell(
                    spans = cellSpans.ifEmpty { listOf(TextSpan("")) },
                    plainText = plain,
                    isHeader = rowIndex == 0
                )
            }
            if (cells.isNotEmpty()) {
                rows += RichTableRow(cells)
                rowIndex++
            }
        }
        if (rows.isNotEmpty()) {
            blocks += RichBlock.TableBlock(blocks.size, rows, searchBuf.toString().trim())
        }
    }

    private fun extractXmlRun(runElem: Element, linkUrl: String?, out: MutableList<TextSpan>) {
        var bold = false
        var italic = false
        val sb = StringBuilder()
        val children = runElem.childNodes
        for (i in 0 until children.length) {
            val child = children.item(i) as? Element ?: continue
            when (child.localName) {
                "rPr" -> {
                    bold = child.getElementsByTagNameNS("*", "b").length > 0
                    italic = child.getElementsByTagNameNS("*", "i").length > 0
                }
                "t" -> sb.append(child.textContent)
                "tab" -> sb.append("\t")
                "br" -> sb.append("\n")
            }
        }
        val text = sb.toString()
        if (text.isNotEmpty()) {
            out += TextSpan(
                text = text,
                bold = bold,
                italic = italic,
                underline = linkUrl != null,
                linkUrl = linkUrl
            )
        }
    }

    private fun readOoxmlRelationships(zip: ZipFile): Map<String, String> {
        val entry = zip.getEntry("word/_rels/document.xml.rels") ?: return emptyMap()
        val map = mutableMapOf<String, String>()
        runCatching {
            val factory = DocumentBuilderFactory.newInstance().apply {
                isNamespaceAware = true
                runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            }
            val xml = zip.getInputStream(entry).use { factory.newDocumentBuilder().parse(it) }
            val nodes = xml.getElementsByTagNameNS("*", "Relationship")
            for (i in 0 until nodes.length) {
                val el = nodes.item(i) as? Element ?: continue
                val id = el.getAttribute("Id")
                val target = el.getAttribute("Target")
                if (id.isNotBlank() && target.isNotBlank()) map[id] = target
            }
        }
        return map
    }

    private fun parseOle2WordOrWps(file: File, displayTitle: String): RichDocument {
        POIFSFileSystem(file, true).use { fs ->
            val root = fs.root
            if (root.hasEntry("EncryptedPackage") || root.hasEntry("EncryptionInfo")) {
                throw DocumentEngineException(EngineError.EncryptedDocumentNotSupported)
            }
            if (root.hasEntry("WordDocument")) {
                return parseHwpfDocument(fs, displayTitle)
            }
            // Legacy proprietary Kingsoft .wps OLE2 container without WordDocument stream
            return extractLegacyKingsoftWps(fs, displayTitle)
        }
    }

    private fun parseHwpfDocument(fs: POIFSFileSystem, displayTitle: String): RichDocument {
        val blocks = mutableListOf<RichBlock>()
        val toc = mutableListOf<TocItem>()

        HWPFDocument(fs).use { doc ->
            val fib = doc.fileInformationBlock
            if (fib.fibBase?.isFEncrypted == true) {
                throw DocumentEngineException(EngineError.EncryptedDocumentNotSupported)
            }

            val range: Range = doc.range
            val numParagraphs = range.numParagraphs()
            val tableIterator = TableIterator(range)
            var pIndex = 0

            while (pIndex < numParagraphs) {
                val p: Paragraph = range.getParagraph(pIndex)
                if (p.isInTable && tableIterator.hasNext()) {
                    val table = tableIterator.next()
                    val rows = mutableListOf<RichTableRow>()
                    val searchBuf = StringBuilder()
                    var consumedParagraphs = 0

                    for (r in 0 until table.numRows()) {
                        val row = table.getRow(r)
                        val cells = mutableListOf<RichTableCell>()
                        for (c in 0 until row.numCells()) {
                            val cell = row.getCell(c)
                            val cellSpans = mutableListOf<TextSpan>()
                            for (cp in 0 until cell.numParagraphs()) {
                                consumedParagraphs++
                                if (cp > 0) cellSpans += TextSpan("\n")
                                extractHwpfParagraphSpans(doc, cell.getParagraph(cp), cellSpans)
                            }
                            val plain = cellSpans.joinToString("") { it.text }.trim()
                            searchBuf.append(plain).append(' ')
                            cells += RichTableCell(
                                spans = cellSpans.ifEmpty { listOf(TextSpan("")) },
                                plainText = plain,
                                isHeader = r == 0
                            )
                        }
                        if (cells.isNotEmpty()) rows += RichTableRow(cells)
                    }
                    if (rows.isNotEmpty()) {
                        blocks += RichBlock.TableBlock(
                            index = blocks.size,
                            rows = rows,
                            searchableText = searchBuf.toString().trim()
                        )
                    }
                    pIndex += consumedParagraphs.coerceAtLeast(1)
                    continue
                }

                val spans = mutableListOf<TextSpan>()
                val embeddedImages = extractHwpfParagraphSpans(doc, p, spans)
                val plain = spans.joinToString("") { it.text }.trim()

                if (plain.isNotEmpty()) {
                    val idx = blocks.size
                    val lvl = p.lvl
                    val styleName = runCatching {
                        doc.styleSheet?.getStyleDescription(p.styleIndex.toInt())?.name
                    }.getOrNull()
                    val headingLevel = parseHeadingLevelFromStyleName(styleName)
                        ?: if (lvl in 0..5) lvl + 1 else null
                    val align = when (p.justification) {
                        1 -> BlockAlignment.CENTER
                        2 -> BlockAlignment.END
                        3 -> BlockAlignment.JUSTIFY
                        else -> BlockAlignment.START
                    }
                    if (headingLevel != null) {
                        blocks += RichBlock.Heading(idx, headingLevel, spans, plain, align)
                        toc += TocItem("doc_h_$idx", plain, headingLevel, NavigationTarget.RichBlockTarget(idx))
                    } else {
                        blocks += RichBlock.Paragraph(idx, spans, plain, align)
                    }
                }

                for (img in embeddedImages) {
                    blocks += img.copy(index = blocks.size)
                }

                pIndex++
            }
        }

        if (blocks.isEmpty()) {
            blocks += RichBlock.Paragraph(0, listOf(TextSpan("（空文档）")), "")
        }
        return RichDocument(title = displayTitle, blocks = blocks, toc = toc)
    }

    private fun extractHwpfParagraphSpans(
        doc: HWPFDocument,
        paragraph: Paragraph,
        outSpans: MutableList<TextSpan>
    ): List<RichBlock.EmbeddedImage> {
        val images = mutableListOf<RichBlock.EmbeddedImage>()
        var pendingHyperlinkUrl: String? = null
        var inFieldCode = false
        val fieldCodeBuf = StringBuilder()

        for (i in 0 until paragraph.numCharacterRuns()) {
            val run: CharacterRun = paragraph.getCharacterRun(i)
            // Check for embedded picture
            val picturesTable = doc.picturesTable
            if (picturesTable != null && picturesTable.hasPicture(run)) {
                runCatching {
                    val pic = picturesTable.extractPicture(run, false)
                    val bytes = pic?.content
                    if (bytes != null && bytes.isNotEmpty() && bytes.size <= MAX_IMAGE_BYTES) {
                        images += RichBlock.EmbeddedImage(index = -1, imageBytes = bytes)
                    }
                }
            }

            val raw = run.text().orEmpty()
            val cleaned = StringBuilder()
            for (ch in raw) {
                when (ch.code) {
                    0x13 -> {
                        inFieldCode = true
                        fieldCodeBuf.clear()
                    }
                    0x14 -> {
                        inFieldCode = false
                        val fc = fieldCodeBuf.toString()
                        val match = Regex("""HYPERLINK\s+"([^"]+)"""").find(fc)
                        pendingHyperlinkUrl = match?.groupValues?.getOrNull(1)
                    }
                    0x15 -> {
                        inFieldCode = false
                        pendingHyperlinkUrl = null
                    }
                    0x07, 0x0D, 0x0C, 0x01, 0x08 -> Unit
                    0x0B -> cleaned.append('\n')
                    else -> {
                        if (inFieldCode) fieldCodeBuf.append(ch)
                        else cleaned.append(ch)
                    }
                }
            }

            val text = cleaned.toString()
            if (text.isNotEmpty()) {
                val fontSize = (run.fontSize / 2f).takeIf { it in 6f..72f }
                val color = run.ico24.takeIf { it != -1 && it != 0 }?.let { bgr ->
                    val r = bgr and 0xFF
                    val g = (bgr shr 8) and 0xFF
                    val b = (bgr shr 16) and 0xFF
                    (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                }
                outSpans += TextSpan(
                    text = text,
                    bold = run.isBold,
                    italic = run.isItalic,
                    underline = run.underlineCode != 0 || pendingHyperlinkUrl != null,
                    strikethrough = run.isStrikeThrough,
                    fontSizeSp = fontSize,
                    textColorArgb = color,
                    linkUrl = pendingHyperlinkUrl
                )
            }
        }
        return images
    }

    private fun extractLegacyKingsoftWps(fs: POIFSFileSystem, displayTitle: String): RichDocument {
        val extractedParagraphs = mutableListOf<String>()
        val preferredOrder = listOf("Wps", "Content", "Document", "Contents", "Text")
        val entries = fs.root.entries.asSequence().filterIsInstance<DocumentEntry>().toList()
        val sortedEntries = entries.sortedBy { entry ->
            val idx = preferredOrder.indexOfFirst { it.equals(entry.name, ignoreCase = true) }
            if (idx >= 0) idx else 100
        }

        for (entry in sortedEntries) {
            if (entry.size <= 0 || entry.size > 16 * 1024 * 1024) continue
            val bytes = DocumentInputStream(entry).use { it.readBytes() }
            val candidates = extractReadableRunsFromBinary(bytes)
            if (candidates.isNotEmpty()) {
                extractedParagraphs.addAll(candidates)
                if (extractedParagraphs.size >= 5) break
            }
        }

        val blocks = extractedParagraphs.distinct().mapIndexed { idx, line ->
            RichBlock.Paragraph(index = idx, spans = listOf(TextSpan(line)), searchableText = line)
        }.ifEmpty {
            listOf(
                RichBlock.Paragraph(
                    index = 0,
                    spans = listOf(TextSpan("未能从该早期金山私有 .wps 文件中提取到可读文本，建议在电脑端另存为 .docx 后阅读，或等待第二阶段 LibreOfficeKit 内核支持。")),
                    searchableText = ""
                )
            )
        }

        return RichDocument(
            title = displayTitle,
            blocks = blocks,
            toc = emptyList(),
            compatibilityNotice = "检测到早期金山私有 .wps 格式，已采用兼容模式解析核心正文"
        )
    }

    private fun parseRtfFallback(file: File, displayTitle: String): RichDocument {
        val raw = runCatching { file.readText(Charset.forName("GB18030")) }
            .getOrElse { file.readText(Charsets.UTF_8) }
        val stripped = stripRtfToPlainText(raw)
        val paragraphs = stripped.split(Regex("\\r?\\n+"))
            .map { it.trim() }
            .filter { it.isNotEmpty() }

        val blocks = paragraphs.mapIndexed { idx, line ->
            RichBlock.Paragraph(index = idx, spans = listOf(TextSpan(line)), searchableText = line)
        }.ifEmpty {
            listOf(RichBlock.Paragraph(0, listOf(TextSpan("（空文档）")), ""))
        }

        return RichDocument(
            title = displayTitle,
            blocks = blocks,
            toc = emptyList(),
            compatibilityNotice = "检测到 RTF 封装文档，已自动采用兼容模式解析"
        )
    }

    private fun stripRtfToPlainText(rtf: String): String {
        val out = StringBuilder()
        var i = 0
        var skipGroupDepth = 0
        var depth = 0
        val skippedDestinations = setOf("fonttbl", "colortbl", "stylesheet", "info", "pict", "header", "footer")

        while (i < rtf.length) {
            val ch = rtf[i]
            when (ch) {
                '{' -> {
                    depth++
                    i++
                }
                '}' -> {
                    if (skipGroupDepth == depth) skipGroupDepth = 0
                    depth = (depth - 1).coerceAtLeast(0)
                    i++
                }
                '\\' -> {
                    i++
                    if (i >= rtf.length) break
                    val next = rtf[i]
                    if (next == '\'' && i + 2 < rtf.length) {
                        val hex = rtf.substring(i + 1, i + 3)
                        val byteVal = hex.toIntOrNull(16)
                        if (skipGroupDepth == 0 && byteVal != null && byteVal in 32..126) {
                            out.append(byteVal.toChar())
                        }
                        i += 3
                    } else if (next == '\\' || next == '{' || next == '}') {
                        if (skipGroupDepth == 0) out.append(next)
                        i++
                    } else if (next == 'u' && i + 1 < rtf.length && (rtf[i + 1].isDigit() || rtf[i + 1] == '-')) {
                        var end = i + 1
                        if (rtf[end] == '-') end++
                        while (end < rtf.length && rtf[end].isDigit()) end++
                        val code = rtf.substring(i + 1, end).toIntOrNull()
                        if (skipGroupDepth == 0 && code != null) {
                            val unsigned = if (code < 0) code + 65536 else code
                            out.append(unsigned.toChar())
                        }
                        i = end
                        if (i < rtf.length && rtf[i] == ' ') i++
                        if (i < rtf.length && rtf[i] == '?') i++
                    } else {
                        val start = i
                        while (i < rtf.length && rtf[i].isLetter()) i++
                        val word = rtf.substring(start, i)
                        while (i < rtf.length && (rtf[i].isDigit() || rtf[i] == '-')) i++
                        if (i < rtf.length && rtf[i] == ' ') i++
                        if (word in skippedDestinations && skipGroupDepth == 0) {
                            skipGroupDepth = depth
                        } else if (skipGroupDepth == 0) {
                            if (word == "par" || word == "line") out.append('\n')
                            else if (word == "tab") out.append('\t')
                        }
                    }
                }
                '\r', '\n' -> i++
                else -> {
                    if (skipGroupDepth == 0) out.append(ch)
                    i++
                }
            }
        }
        return out.toString()
    }

    private fun extractReadableRunsFromBinary(bytes: ByteArray): List<String> {
        val utf16Runs = mutableListOf<String>()
        val sb = StringBuilder()
        var i = 0
        while (i + 1 < bytes.size) {
            val code = (bytes[i].toInt() and 0xFF) or ((bytes[i + 1].toInt() and 0xFF) shl 8)
            val c = code.toChar()
            if (isPrintableTextChar(c)) {
                sb.append(c)
            } else {
                if (sb.length >= 6) {
                    val trimmed = sb.toString().trim()
                    if (trimmed.length >= 6 && trimmed.any { it.isLetterOrDigit() || it.code in 0x4E00..0x9FFF }) {
                        utf16Runs += trimmed
                    }
                }
                sb.clear()
            }
            i += 2
        }
        if (sb.length >= 6) {
            val trimmed = sb.toString().trim()
            if (trimmed.length >= 6) utf16Runs += trimmed
        }
        return utf16Runs.take(500)
    }

    private fun isPrintableTextChar(c: Char): Boolean {
        val code = c.code
        return code in 0x20..0x7E ||
            code in 0x4E00..0x9FFF ||
            code in 0x3000..0x303F ||
            code in 0xFF00..0xFFEF
    }

    private fun detectHeadingLevel(
        paragraph: XWPFParagraph,
        styles: org.apache.poi.xwpf.usermodel.XWPFStyles?
    ): Int? {
        val outline = runCatching {
            paragraph.ctp?.pPr?.outlineLvl?.`val`?.toInt()
        }.getOrNull()
        if (outline != null && outline in 0..5) return outline + 1

        val styleId = paragraph.styleID ?: paragraph.style
        parseHeadingLevelFromStyleName(styleId)?.let { return it }
        val styleName = runCatching { styleId?.let { styles?.getStyle(it)?.name } }.getOrNull()
        return parseHeadingLevelFromStyleName(styleName)
    }

    private fun parseHeadingLevelFromStyleName(styleName: String?): Int? {
        if (styleName.isNullOrBlank()) return null
        val lower = styleName.lowercase().trim()
        val match = Regex("""(?:heading|标题|toc)\s*([1-6])""").find(lower)
        if (match != null) return match.groupValues[1].toIntOrNull()
        if (lower == "title" || lower == "标题") return 1
        return null
    }

    private fun mapParagraphAlignment(alignment: ParagraphAlignment?): BlockAlignment = when (alignment) {
        ParagraphAlignment.CENTER -> BlockAlignment.CENTER
        ParagraphAlignment.RIGHT, ParagraphAlignment.END -> BlockAlignment.END
        ParagraphAlignment.BOTH, ParagraphAlignment.DISTRIBUTE -> BlockAlignment.JUSTIFY
        else -> BlockAlignment.START
    }

    private fun parseHexColor(raw: String?): Int? {
        if (raw.isNullOrBlank() || raw.equals("auto", ignoreCase = true)) return null
        val clean = raw.removePrefix("#").trim()
        if (clean.length != 6) return null
        val rgb = clean.toIntOrNull(16) ?: return null
        return (0xFF shl 24) or rgb
    }

    private fun parseHighlightColor(name: String?): Int? = when (name?.lowercase()) {
        "yellow" -> 0xFFFFF59D.toInt()
        "green" -> 0xFFC8E6C9.toInt()
        "cyan" -> 0xFFB2EBF2.toInt()
        "magenta" -> 0xFFF8BBD0.toInt()
        "lightGray", "lightgray" -> 0xFFE0E0E0.toInt()
        else -> null
    }

    companion object {
        private const val MAX_IMAGE_BYTES = 12 * 1024 * 1024
    }
}
