package com.lxj.reader.engine.spreadsheet

import com.lxj.reader.data.cache.ContainerKind
import com.lxj.reader.data.cache.MagicBytesSniffer
import com.lxj.reader.model.DocumentEngineException
import com.lxj.reader.model.DocumentFormat
import com.lxj.reader.model.EngineError
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.apache.poi.EncryptedDocumentException
import org.apache.poi.hssf.usermodel.HSSFCellStyle
import org.apache.poi.hssf.usermodel.HSSFFont
import org.apache.poi.hssf.usermodel.HSSFWorkbook
import org.apache.poi.poifs.filesystem.DocumentEntry
import org.apache.poi.poifs.filesystem.DocumentInputStream
import org.apache.poi.poifs.filesystem.POIFSFileSystem
import org.apache.poi.ss.usermodel.BorderStyle
import org.apache.poi.ss.usermodel.Cell
import org.apache.poi.ss.usermodel.CellType
import org.apache.poi.ss.usermodel.DataFormatter
import org.apache.poi.ss.usermodel.DateUtil
import org.apache.poi.ss.usermodel.FillPatternType
import org.apache.poi.ss.usermodel.HorizontalAlignment
import org.apache.poi.ss.usermodel.Sheet
import org.apache.poi.ss.usermodel.VerticalAlignment
import org.apache.poi.ss.usermodel.Workbook
import org.apache.poi.xssf.usermodel.XSSFCellStyle
import org.apache.poi.xssf.usermodel.XSSFColor
import org.apache.poi.xssf.usermodel.XSSFFont
import org.apache.poi.xssf.usermodel.XSSFWorkbook
import java.io.File
import java.io.FileInputStream
import java.text.DecimalFormat
import java.text.SimpleDateFormat
import java.util.Locale
import kotlin.math.ceil

class PoiSpreadsheetEngine {

    suspend fun load(
        file: File,
        format: DocumentFormat,
        displayTitle: String
    ): Result<SpreadsheetDocument> = withContext(Dispatchers.IO) {
        runCatching {
            if (!file.exists()) throw DocumentEngineException(EngineError.FileNotFound)
            val sniff = MagicBytesSniffer.detect(file, file.name)
            if (sniff.isEncrypted) {
                throw DocumentEngineException(EngineError.EncryptedDocumentNotSupported)
            }

            when (sniff.containerKind) {
                ContainerKind.OOXML_ZIP -> parseXssfWorkbook(file, displayTitle)
                ContainerKind.OLE2 -> parseOle2WorkbookOrEt(file, displayTitle)
                else -> throw DocumentEngineException(
                    EngineError.UnsupportedOrCorrupted("文件头不符合 Excel / 金山 .et 表格结构")
                )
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
                    EngineError.UnsupportedOrCorrupted(err.message ?: "表格解析失败"),
                    err
                )
            }
        }
    }

    private fun parseXssfWorkbook(file: File, displayTitle: String): SpreadsheetDocument {
        FileInputStream(file).use { fis ->
            XSSFWorkbook(fis).use { wb ->
                return extractWorkbook(wb, displayTitle, compatibilityNotice = null)
            }
        }
    }

    private fun parseOle2WorkbookOrEt(file: File, displayTitle: String): SpreadsheetDocument {
        POIFSFileSystem(file, true).use { fs ->
            val root = fs.root
            if (root.hasEntry("EncryptedPackage") || root.hasEntry("EncryptionInfo")) {
                throw DocumentEngineException(EngineError.EncryptedDocumentNotSupported)
            }
            val hasStandardWorkbook = root.hasEntry("Workbook") || root.hasEntry("Book")
            if (hasStandardWorkbook) {
                val hssfResult = runCatching {
                    HSSFWorkbook(fs).use { wb ->
                        extractWorkbook(wb, displayTitle, compatibilityNotice = null)
                    }
                }
                if (hssfResult.isSuccess) return hssfResult.getOrThrow()
                val err = hssfResult.exceptionOrNull()
                if (err is EncryptedDocumentException ||
                    err?.message?.contains("password", ignoreCase = true) == true ||
                    err?.message?.contains("encrypt", ignoreCase = true) == true
                ) {
                    throw DocumentEngineException(EngineError.EncryptedDocumentNotSupported, err)
                }
            }
            // Fallback for proprietary legacy Kingsoft .et binary streams
            return extractLegacyKingsoftEt(fs, displayTitle)
        }
    }

    private fun extractWorkbook(
        workbook: Workbook,
        displayTitle: String,
        compatibilityNotice: String?
    ): SpreadsheetDocument {
        val formatter = DataFormatter(Locale.CHINA)
        val sheets = mutableListOf<SheetModel>()
        var truncated = false

        val sheetCount = workbook.numberOfSheets
        for (sIdx in 0 until sheetCount) {
            val sheet = workbook.getSheetAt(sIdx)
            val result = extractSheet(workbook, sheet, sIdx, formatter)
            if (result.truncated) truncated = true
            sheets += result.model
        }

        val finalNotice = when {
            compatibilityNotice != null -> compatibilityNotice
            truncated -> "超大工作表已按安全上限（${MAX_ROWS}行 × ${MAX_COLS}列）截断以保障流畅阅读"
            else -> null
        }

        return SpreadsheetDocument(
            title = displayTitle,
            sheets = sheets,
            compatibilityNotice = finalNotice
        )
    }

    private data class SheetExtraction(val model: SheetModel, val truncated: Boolean)

    private fun extractSheet(
        workbook: Workbook,
        sheet: Sheet,
        sheetIndex: Int,
        formatter: DataFormatter
    ): SheetExtraction {
        val cells = LinkedHashMap<Long, CellData>()
        var maxPopulatedRow = -1
        var maxPopulatedCol = -1
        var truncated = false

        val rowHeightsMap = HashMap<Int, Float>()
        val maxCharLenByCol = HashMap<Int, Int>()

        for (row in sheet) {
            val rIdx = row.rowNum
            if (rIdx >= MAX_ROWS) {
                truncated = true
                break
            }
            val rowHeightPt = row.heightInPoints.takeIf { it > 0f } ?: 18f
            val rowHeightDp = (rowHeightPt * 1.45f).coerceIn(MIN_ROW_HEIGHT_DP, MAX_ROW_HEIGHT_DP)
            var rowHasContent = false

            for (cell in row) {
                val cIdx = cell.columnIndex
                if (cIdx >= MAX_COLS) {
                    truncated = true
                    continue
                }
                val displayText = extractCellDisplayText(cell, formatter)
                val rawFormula = if (cell.cellType == CellType.FORMULA) {
                    runCatching { cell.cellFormula }.getOrNull()
                } else null
                val linkUrl = runCatching { cell.hyperlink?.address?.takeIf { it.isNotBlank() } }.getOrNull()

                val style = cell.cellStyle
                val bgColor = resolveCellBgColor(workbook, style)
                val borders = extractBorderFlags(style)
                val hasVisibleStyle = bgColor != null ||
                    borders.top || borders.bottom || borders.left || borders.right

                if (displayText.isEmpty() && !hasVisibleStyle && linkUrl == null) continue

                rowHasContent = true
                if (rIdx > maxPopulatedRow) maxPopulatedRow = rIdx
                if (cIdx > maxPopulatedCol) maxPopulatedCol = cIdx

                val fontInfo = resolveFontInfo(workbook, style)
                val hAlign = when (style?.alignment) {
                    HorizontalAlignment.CENTER, HorizontalAlignment.CENTER_SELECTION -> CellHAlign.CENTER
                    HorizontalAlignment.RIGHT -> CellHAlign.END
                    else -> {
                        if (cell.cellType == CellType.NUMERIC ||
                            (cell.cellType == CellType.FORMULA &&
                                runCatching { cell.cachedFormulaResultType == CellType.NUMERIC }.getOrDefault(false))
                        ) CellHAlign.END else CellHAlign.START
                    }
                }
                val vAlign = when (style?.verticalAlignment) {
                    VerticalAlignment.TOP -> CellVAlign.TOP
                    VerticalAlignment.BOTTOM -> CellVAlign.BOTTOM
                    else -> CellVAlign.CENTER
                }

                cells[cellKey(rIdx, cIdx)] = CellData(
                    row = rIdx,
                    col = cIdx,
                    displayText = displayText,
                    rawFormula = rawFormula,
                    bgColorArgb = bgColor,
                    textColorArgb = fontInfo.colorArgb,
                    bold = fontInfo.bold,
                    italic = fontInfo.italic,
                    fontSizeSp = fontInfo.sizeSp,
                    hAlign = hAlign,
                    vAlign = vAlign,
                    wrapText = style?.wrapText == true,
                    borders = borders,
                    linkUrl = linkUrl
                )

                val visualUnits = estimateVisualCharUnits(displayText)
                val prevMax = maxCharLenByCol[cIdx] ?: 0
                if (visualUnits > prevMax) maxCharLenByCol[cIdx] = visualUnits
            }

            if (rowHasContent) {
                rowHeightsMap[rIdx] = rowHeightDp
            }
        }

        // Include merged regions in bounds
        val mergedRegions = mutableListOf<MergedRegion>()
        for (i in 0 until sheet.numMergedRegions) {
            val reg = sheet.getMergedRegion(i)
            if (reg.firstRow >= MAX_ROWS || reg.firstColumn >= MAX_COLS) continue
            val lastR = reg.lastRow.coerceAtMost(MAX_ROWS - 1)
            val lastC = reg.lastColumn.coerceAtMost(MAX_COLS - 1)
            mergedRegions += MergedRegion(reg.firstRow, lastR, reg.firstColumn, lastC)
            if (lastR > maxPopulatedRow) maxPopulatedRow = lastR
            if (lastC > maxPopulatedCol) maxPopulatedCol = lastC
        }

        val finalRows = (maxPopulatedRow + 1).coerceAtLeast(1)
        val finalCols = (maxPopulatedCol + 1).coerceAtLeast(1)

        val colWidthsDp = FloatArray(finalCols) { col ->
            val rawPx = runCatching { sheet.getColumnWidthInPixels(col) }.getOrDefault(76f)
            // POI pixel width assumes ~96dpi; map comfortably to dp
            (rawPx * 1.05f).coerceIn(MIN_COL_WIDTH_DP, MAX_COL_WIDTH_DP)
        }

        val autoFitColWidthsDp = FloatArray(finalCols) { col ->
            val units = maxCharLenByCol[col] ?: 6
            (units * 8.5f + 22f).coerceIn(MIN_COL_WIDTH_DP, MAX_AUTOFIT_COL_WIDTH_DP)
        }

        val defaultRowHeightDp = (sheet.defaultRowHeightInPoints.takeIf { it > 0f } ?: 18f)
            .let { (it * 1.45f).coerceIn(MIN_ROW_HEIGHT_DP, MAX_ROW_HEIGHT_DP) }

        val rowHeightsDp = FloatArray(finalRows) { r ->
            rowHeightsMap[r] ?: defaultRowHeightDp
        }

        val paneInfo = runCatching { sheet.paneInformation }.getOrNull()
        val nativeFreezeRows = if (paneInfo != null && paneInfo.isFreezePane) {
            paneInfo.horizontalSplitPosition.toInt().coerceIn(0, (finalRows - 1).coerceAtLeast(0))
        } else 0
        val nativeFreezeCols = if (paneInfo != null && paneInfo.isFreezePane) {
            paneInfo.verticalSplitPosition.toInt().coerceIn(0, (finalCols - 1).coerceAtLeast(0))
        } else 0

        return SheetExtraction(
            model = SheetModel(
                index = sheetIndex,
                name = sheet.sheetName.ifBlank { "Sheet${sheetIndex + 1}" },
                rowCount = finalRows,
                colCount = finalCols,
                nativeFreezeRows = nativeFreezeRows,
                nativeFreezeCols = nativeFreezeCols,
                colWidthsDp = colWidthsDp,
                autoFitColWidthsDp = autoFitColWidthsDp,
                rowHeightsDp = rowHeightsDp,
                mergedRegions = mergedRegions,
                cells = cells
            ),
            truncated = truncated
        )
    }

    private fun extractCellDisplayText(cell: Cell, formatter: DataFormatter): String {
        return when (cell.cellType) {
            CellType.STRING -> cell.richStringCellValue?.string.orEmpty()
            CellType.BOOLEAN -> if (cell.booleanCellValue) "TRUE" else "FALSE"
            CellType.BLANK, CellType._NONE -> ""
            CellType.ERROR -> "#ERR"
            CellType.NUMERIC -> {
                runCatching { formatter.formatCellValue(cell) }.getOrElse {
                    if (DateUtil.isCellDateFormatted(cell)) {
                        SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).format(cell.dateCellValue)
                    } else {
                        DecimalFormat("#.########").format(cell.numericCellValue)
                    }
                }
            }
            CellType.FORMULA -> {
                val formulaText = runCatching { cell.cellFormula }.getOrDefault("")
                if (formulaText.contains("DISPIMG", ignoreCase = true)) {
                    return "[WPS嵌入图片]"
                }
                val cachedType = runCatching { cell.cachedFormulaResultType }.getOrNull()
                when (cachedType) {
                    CellType.NUMERIC -> {
                        if (runCatching { DateUtil.isCellDateFormatted(cell) }.getOrDefault(false)) {
                            runCatching {
                                SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).format(cell.dateCellValue)
                            }.getOrElse { DecimalFormat("#.########").format(cell.numericCellValue) }
                        } else {
                            runCatching {
                                val fmtStr = cell.cellStyle?.dataFormatString
                                if (!fmtStr.isNullOrBlank() && fmtStr != "General") {
                                    formatter.formatRawCellContents(
                                        cell.numericCellValue,
                                        cell.cellStyle.dataFormat.toInt(),
                                        fmtStr
                                    )
                                } else {
                                    DecimalFormat("#.########").format(cell.numericCellValue)
                                }
                            }.getOrElse { DecimalFormat("#.########").format(cell.numericCellValue) }
                        }
                    }
                    CellType.STRING -> runCatching { cell.richStringCellValue?.string.orEmpty() }.getOrDefault("")
                    CellType.BOOLEAN -> runCatching { if (cell.booleanCellValue) "TRUE" else "FALSE" }.getOrDefault("")
                    CellType.ERROR -> "#ERR"
                    else -> if (formulaText.isNotBlank()) "=$formulaText" else ""
                }
            }
        }.trimEnd()
    }

    private data class FontInfo(
        val colorArgb: Int?,
        val bold: Boolean,
        val italic: Boolean,
        val sizeSp: Float
    )

    private fun resolveFontInfo(workbook: Workbook, style: org.apache.poi.ss.usermodel.CellStyle?): FontInfo {
        if (style == null) return FontInfo(null, false, false, 12f)
        return runCatching {
            val font = workbook.getFontAt(style.fontIndex)
            val colorArgb = when (font) {
                is XSSFFont -> xssfColorToArgb(font.xssfColor)
                is HSSFFont -> {
                    val hssfWb = workbook as? HSSFWorkbook
                    hssfWb?.customPalette?.getColor(font.color)?.triplet?.let { rgb ->
                        (0xFF shl 24) or ((rgb[0].toInt() and 0xFF) shl 16) or
                            ((rgb[1].toInt() and 0xFF) shl 8) or (rgb[2].toInt() and 0xFF)
                    }
                }
                else -> null
            }
            val sizeSp = font.fontHeightInPoints.toFloat().coerceIn(9f, 24f)
            FontInfo(colorArgb, font.bold, font.italic, sizeSp)
        }.getOrDefault(FontInfo(null, false, false, 12f))
    }

    private fun resolveCellBgColor(workbook: Workbook, style: org.apache.poi.ss.usermodel.CellStyle?): Int? {
        if (style == null || style.fillPattern == FillPatternType.NO_FILL) return null
        return runCatching {
            when (style) {
                is XSSFCellStyle -> xssfColorToArgb(style.fillForegroundXSSFColor)
                is HSSFCellStyle -> {
                    val hssfWb = workbook as? HSSFWorkbook
                    val color = hssfWb?.customPalette?.getColor(style.fillForegroundColor)
                    color?.triplet?.let { rgb ->
                        val argb = (0xFF shl 24) or ((rgb[0].toInt() and 0xFF) shl 16) or
                            ((rgb[1].toInt() and 0xFF) shl 8) or (rgb[2].toInt() and 0xFF)
                        // HSSF automatic index 64 resolves to black when unset; ignore automatic index
                        if (style.fillForegroundColor.toInt() == 64) null else argb
                    }
                }
                else -> null
            }
        }.getOrNull()
    }

    private fun xssfColorToArgb(color: XSSFColor?): Int? {
        if (color == null || color.isAuto) return null
        val rgb = color.rgbWithTint ?: color.rgb ?: return null
        return when (rgb.size) {
            3 -> (0xFF shl 24) or ((rgb[0].toInt() and 0xFF) shl 16) or
                ((rgb[1].toInt() and 0xFF) shl 8) or (rgb[2].toInt() and 0xFF)
            4 -> ((rgb[0].toInt() and 0xFF) shl 24) or ((rgb[1].toInt() and 0xFF) shl 16) or
                ((rgb[2].toInt() and 0xFF) shl 8) or (rgb[3].toInt() and 0xFF)
            else -> null
        }
    }

    private fun extractBorderFlags(style: org.apache.poi.ss.usermodel.CellStyle?): BorderFlags {
        if (style == null) return BorderFlags()
        return BorderFlags(
            top = style.borderTop != BorderStyle.NONE,
            bottom = style.borderBottom != BorderStyle.NONE,
            left = style.borderLeft != BorderStyle.NONE,
            right = style.borderRight != BorderStyle.NONE
        )
    }

    private fun estimateVisualCharUnits(text: String): Int {
        if (text.isEmpty()) return 0
        val longestLine = text.lineSequence().maxOfOrNull { line ->
            var units = 0f
            for (ch in line) {
                units += if (ch.code > 0x7F) 1.85f else 1.0f
            }
            ceil(units).toInt()
        } ?: 0
        return longestLine.coerceAtMost(38)
    }

    private fun extractLegacyKingsoftEt(fs: POIFSFileSystem, displayTitle: String): SpreadsheetDocument {
        val extractedLines = mutableListOf<String>()
        for (entry in fs.root.entries) {
            if (entry !is DocumentEntry) continue
            if (entry.size <= 0 || entry.size > 16 * 1024 * 1024) continue
            val bytes = DocumentInputStream(entry).use { it.readBytes() }
            val sb = StringBuilder()
            var i = 0
            while (i + 1 < bytes.size) {
                val code = (bytes[i].toInt() and 0xFF) or ((bytes[i + 1].toInt() and 0xFF) shl 8)
                val c = code.toChar()
                if (code in 0x20..0x7E || code in 0x4E00..0x9FFF || code in 0x3000..0x303F) {
                    sb.append(c)
                } else {
                    if (sb.length >= 2) {
                        val s = sb.toString().trim()
                        if (s.length >= 2) extractedLines += s
                    }
                    sb.clear()
                }
                i += 2
            }
            if (extractedLines.size >= 300) break
        }

        val unique = extractedLines.distinct().take(500)
        val cells = LinkedHashMap<Long, CellData>()
        if (unique.isEmpty()) {
            cells[cellKey(0, 0)] = CellData(
                row = 0,
                col = 0,
                displayText = "未能从该早期金山私有 .et 文件中解析表格数据，建议在电脑端另存为 .xlsx 后打开"
            )
        } else {
            unique.forEachIndexed { r, text ->
                cells[cellKey(r, 0)] = CellData(row = r, col = 0, displayText = text)
            }
        }
        val rows = unique.size.coerceAtLeast(1)
        val sheet = SheetModel(
            index = 0,
            name = "兼容提取",
            rowCount = rows,
            colCount = 1,
            nativeFreezeRows = 0,
            nativeFreezeCols = 0,
            colWidthsDp = floatArrayOf(280f),
            autoFitColWidthsDp = floatArrayOf(300f),
            rowHeightsDp = FloatArray(rows) { 32f },
            mergedRegions = emptyList(),
            cells = cells
        )
        return SpreadsheetDocument(
            title = displayTitle,
            sheets = listOf(sheet),
            compatibilityNotice = "检测到早期金山私有 .et 格式，已采用兼容模式提取表格文本"
        )
    }

    companion object {
        private const val MAX_ROWS = 20_000
        private const val MAX_COLS = 256
        private const val MIN_COL_WIDTH_DP = 52f
        private const val MAX_COL_WIDTH_DP = 260f
        private const val MAX_AUTOFIT_COL_WIDTH_DP = 320f
        private const val MIN_ROW_HEIGHT_DP = 28f
        private const val MAX_ROW_HEIGHT_DP = 160f
    }
}
