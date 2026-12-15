package com.lxj.reader.engine.spreadsheet

import com.lxj.reader.model.NavigationTarget
import com.lxj.reader.model.TocItem

enum class CellHAlign {
    START,
    CENTER,
    END
}

enum class CellVAlign {
    TOP,
    CENTER,
    BOTTOM
}

data class BorderFlags(
    val top: Boolean = false,
    val bottom: Boolean = false,
    val left: Boolean = false,
    val right: Boolean = false
)

data class MergedRegion(
    val firstRow: Int,
    val lastRow: Int,
    val firstCol: Int,
    val lastCol: Int
) {
    fun contains(row: Int, col: Int): Boolean =
        row in firstRow..lastRow && col in firstCol..lastCol

    fun isAnchor(row: Int, col: Int): Boolean =
        row == firstRow && col == firstCol
}

data class CellData(
    val row: Int,
    val col: Int,
    val displayText: String,
    val rawFormula: String? = null,
    val bgColorArgb: Int? = null,
    val textColorArgb: Int? = null,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val fontSizeSp: Float = 12f,
    val hAlign: CellHAlign = CellHAlign.START,
    val vAlign: CellVAlign = CellVAlign.CENTER,
    val wrapText: Boolean = false,
    val borders: BorderFlags = BorderFlags(),
    val linkUrl: String? = null
)

data class SheetModel(
    val index: Int,
    val name: String,
    val rowCount: Int,
    val colCount: Int,
    val nativeFreezeRows: Int,
    val nativeFreezeCols: Int,
    val colWidthsDp: FloatArray,
    val autoFitColWidthsDp: FloatArray,
    val rowHeightsDp: FloatArray,
    val mergedRegions: List<MergedRegion>,
    val cells: Map<Long, CellData>
) {
    fun getCell(row: Int, col: Int): CellData? = cells[cellKey(row, col)]

    fun findMergedRegion(row: Int, col: Int): MergedRegion? =
        mergedRegions.firstOrNull { it.contains(row, col) }
}

data class SpreadsheetDocument(
    val title: String,
    val sheets: List<SheetModel>,
    val compatibilityNotice: String? = null
) {
    fun toTocItems(): List<TocItem> = sheets.map { sheet ->
        TocItem(
            id = "sheet_${sheet.index}",
            title = sheet.name,
            level = 1,
            target = NavigationTarget.SheetCellTarget(sheet.index, 0, 0)
        )
    }
}

data class SpreadsheetSearchMatch(
    val sheetIndex: Int,
    val sheetName: String,
    val row: Int,
    val col: Int,
    val cellAddress: String,
    val snippet: String
)

fun cellKey(row: Int, col: Int): Long =
    (row.toLong() shl 32) or (col.toLong() and 0xFFFFFFFFL)

fun columnIndexToName(colIndex: Int): String {
    var n = colIndex
    val sb = StringBuilder()
    while (n >= 0) {
        sb.append(('A'.code + (n % 26)).toChar())
        n = n / 26 - 1
    }
    return sb.reverse().toString()
}

fun formatCellAddress(row: Int, col: Int): String = "${columnIndexToName(col)}${row + 1}"

object SpreadsheetSearch {
    fun search(document: SpreadsheetDocument, rawQuery: String): List<SpreadsheetSearchMatch> {
        val query = rawQuery.trim()
        if (query.isEmpty()) return emptyList()
        val lowerQuery = query.lowercase()
        val matches = mutableListOf<SpreadsheetSearchMatch>()

        for (sheet in document.sheets) {
            val sortedCells = sheet.cells.values.sortedWith(compareBy({ it.row }, { it.col }))
            for (cell in sortedCells) {
                if (cell.displayText.isEmpty()) continue
                if (cell.displayText.lowercase().contains(lowerQuery)) {
                    val addr = formatCellAddress(cell.row, cell.col)
                    val snippet = if (cell.displayText.length > 60) {
                        cell.displayText.take(60) + "…"
                    } else {
                        cell.displayText
                    }
                    matches += SpreadsheetSearchMatch(
                        sheetIndex = sheet.index,
                        sheetName = sheet.name,
                        row = cell.row,
                        col = cell.col,
                        cellAddress = addr,
                        snippet = "${sheet.name} · $addr: $snippet"
                    )
                }
            }
        }
        return matches
    }
}
