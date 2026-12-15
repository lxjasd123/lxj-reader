package com.lxj.reader.ui.reader.spreadsheet

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Paint
import android.graphics.Typeface
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lxj.reader.data.settings.ReaderSettings
import com.lxj.reader.engine.spreadsheet.CellData
import com.lxj.reader.engine.spreadsheet.CellHAlign
import com.lxj.reader.engine.spreadsheet.SheetModel
import com.lxj.reader.engine.spreadsheet.SpreadsheetDocument
import com.lxj.reader.engine.spreadsheet.SpreadsheetSearchMatch
import com.lxj.reader.engine.spreadsheet.cellKey
import com.lxj.reader.engine.spreadsheet.columnIndexToName
import com.lxj.reader.engine.spreadsheet.formatCellAddress
import com.lxj.reader.model.NavigationTarget
import com.lxj.reader.ui.theme.LocalReaderPalette
import com.lxj.reader.ui.theme.ReaderPalette
import kotlin.math.max
import kotlin.math.min

@Composable
fun SpreadsheetViewerContent(
    document: SpreadsheetDocument,
    settings: ReaderSettings,
    initialTarget: NavigationTarget.SheetCellTarget?,
    jumpTarget: NavigationTarget.SheetCellTarget?,
    jumpCounter: Long,
    searchMatches: List<SpreadsheetSearchMatch>,
    activeMatchIndex: Int,
    onPositionChanged: (sheetIndex: Int, sheetName: String, row: Int, col: Int, totalSheets: Int) -> Unit,
    onOpenExternalUrl: (String) -> Unit,
    onToggleFreezeFirstRow: () -> Unit,
    onToggleFreezeFirstCol: () -> Unit,
    onToggleAutoFit: () -> Unit
) {
    val context = LocalContext.current
    val density = LocalDensity.current.density
    val palette = LocalReaderPalette.current

    val sheetCount = document.sheets.size.coerceAtLeast(1)
    var activeSheetIndex by remember {
        mutableIntStateOf((initialTarget?.sheetIndex ?: 0).coerceIn(0, sheetCount - 1))
    }
    var selectedRow by remember { mutableIntStateOf(initialTarget?.row ?: 0) }
    var selectedCol by remember { mutableIntStateOf(initialTarget?.col ?: 0) }
    var showCellDetailDialog by remember { mutableStateOf(false) }

    var zoom by remember { mutableFloatStateOf(1f) }
    var scrollX by remember(activeSheetIndex) { mutableFloatStateOf(0f) }
    var scrollY by remember(activeSheetIndex) { mutableFloatStateOf(0f) }

    val sheet = document.sheets.getOrNull(activeSheetIndex) ?: return

    val colWidthsDp = if (settings.excelAutoFit) sheet.autoFitColWidthsDp else sheet.colWidthsDp
    val colPrefixPx = remember(sheet, settings.excelAutoFit, zoom, density) {
        FloatArray(sheet.colCount + 1).apply {
            var acc = 0f
            for (c in 0 until sheet.colCount) {
                this[c] = acc
                acc += colWidthsDp[c] * density * zoom
            }
            this[sheet.colCount] = acc
        }
    }
    val rowPrefixPx = remember(sheet, zoom, density) {
        FloatArray(sheet.rowCount + 1).apply {
            var acc = 0f
            for (r in 0 until sheet.rowCount) {
                this[r] = acc
                acc += sheet.rowHeightsDp[r] * density * zoom
            }
            this[sheet.rowCount] = acc
        }
    }

    val freezeRows = remember(sheet, settings.excelFreezeFirstRow) {
        max(sheet.nativeFreezeRows, if (settings.excelFreezeFirstRow) 1 else 0)
            .coerceIn(0, (sheet.rowCount - 1).coerceAtLeast(0))
    }
    val freezeCols = remember(sheet, settings.excelFreezeFirstCol) {
        max(sheet.nativeFreezeCols, if (settings.excelFreezeFirstCol) 1 else 0)
            .coerceIn(0, (sheet.colCount - 1).coerceAtLeast(0))
    }

    val rowHeaderWidthPx = 40f * density * zoom.coerceIn(0.85f, 1.3f)
    val colHeaderHeightPx = 26f * density * zoom.coerceIn(0.85f, 1.3f)

    // Jump handler from Search / Bookmark / TOC
    LaunchedEffect(jumpCounter) {
        if (jumpTarget != null) {
            val sIdx = jumpTarget.sheetIndex.coerceIn(0, sheetCount - 1)
            activeSheetIndex = sIdx
            val targetSheet = document.sheets[sIdx]
            val r = jumpTarget.row.coerceIn(0, targetSheet.rowCount - 1)
            val c = jumpTarget.col.coerceIn(0, targetSheet.colCount - 1)
            selectedRow = r
            selectedCol = c
            // Scroll target into view cleanly
            val targetWidths = if (settings.excelAutoFit) targetSheet.autoFitColWidthsDp else targetSheet.colWidthsDp
            var xAcc = 0f
            for (i in 0 until c) xAcc += targetWidths[i] * density * zoom
            var yAcc = 0f
            for (i in 0 until r) yAcc += targetSheet.rowHeightsDp[i] * density * zoom
            scrollX = (xAcc - 80f * density).coerceAtLeast(0f)
            scrollY = (yAcc - 80f * density).coerceAtLeast(0f)
        }
    }

    LaunchedEffect(activeSheetIndex, selectedRow, selectedCol) {
        onPositionChanged(activeSheetIndex, sheet.name, selectedRow, selectedCol, sheetCount)
    }

    val selectedCell = sheet.getCell(selectedRow, selectedCol)
    val selectedAddress = formatCellAddress(selectedRow, selectedCol)

    val sheetMatchKeys = remember(searchMatches, activeSheetIndex) {
        searchMatches
            .filter { it.sheetIndex == activeSheetIndex }
            .map { cellKey(it.row, it.col) }
            .toSet()
    }
    val activeMatchKey = remember(searchMatches, activeMatchIndex, activeSheetIndex) {
        searchMatches.getOrNull(activeMatchIndex)
            ?.takeIf { it.sheetIndex == activeSheetIndex }
            ?.let { cellKey(it.row, it.col) }
    }

    if (showCellDetailDialog) {
        CellDetailDialog(
            sheetName = sheet.name,
            address = selectedAddress,
            cell = selectedCell,
            onCopy = { text ->
                copyCellText(context, text)
                showCellDetailDialog = false
            },
            onOpenUrl = { url ->
                showCellDetailDialog = false
                onOpenExternalUrl(url)
            },
            onDismiss = { showCellDetailDialog = false }
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.canvasBackground)
    ) {
        if (document.compatibilityNotice != null) {
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        Icons.Default.Info,
                        contentDescription = null,
                        modifier = Modifier.size(15.dp),
                        tint = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = document.compatibilityNotice,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                }
            }
        }

        // Active Cell Formula / Content Preview Bar
        Surface(
            tonalElevation = 2.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = MaterialTheme.colorScheme.primaryContainer
                ) {
                    Text(
                        text = selectedAddress,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = selectedCell?.displayText?.ifEmpty { "（空单元格）" } ?: "（空单元格）",
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (selectedCell?.linkUrl != null) {
                    IconButton(
                        onClick = { onOpenExternalUrl(selectedCell.linkUrl) },
                        modifier = Modifier.size(34.dp)
                    ) {
                        Icon(
                            Icons.Default.Link,
                            contentDescription = "打开单元格链接",
                            modifier = Modifier.size(18.dp),
                            tint = palette.linkColor
                        )
                    }
                }
                IconButton(
                    onClick = { showCellDetailDialog = true },
                    modifier = Modifier.size(34.dp)
                ) {
                    Icon(
                        Icons.Default.OpenInFull,
                        contentDescription = "展开查看单元格全文",
                        modifier = Modifier.size(18.dp)
                    )
                }
                IconButton(
                    onClick = {
                        val txt = selectedCell?.displayText.orEmpty()
                        if (txt.isNotEmpty()) copyCellText(context, txt)
                        else Toast.makeText(context, "当前单元格为空", Toast.LENGTH_SHORT).show()
                    },
                    modifier = Modifier.size(34.dp)
                ) {
                    Icon(
                        Icons.Default.ContentCopy,
                        contentDescription = "复制单元格",
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }

        HorizontalDivider(color = palette.gridLine)

        // 4-Quadrant Freeze-Pane Native Canvas Grid
        val textPaint = remember {
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                isSubpixelText = true
            }
        }
        val headerPaint = remember {
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                textAlign = Paint.Align.CENTER
                typeface = Typeface.DEFAULT_BOLD
            }
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .pointerInput(sheet, freezeRows, freezeCols, colPrefixPx, rowPrefixPx) {
                    detectTransformGestures { _, pan, zoomChange, _ ->
                        val newZoom = (zoom * zoomChange).coerceIn(0.55f, 2.5f)
                        zoom = newZoom
                        val maxX = (colPrefixPx.last() - (size.width - rowHeaderWidthPx) + 60f * density)
                            .coerceAtLeast(0f)
                        val maxY = (rowPrefixPx.last() - (size.height - colHeaderHeightPx) + 60f * density)
                            .coerceAtLeast(0f)
                        scrollX = (scrollX - pan.x).coerceIn(0f, maxX)
                        scrollY = (scrollY - pan.y).coerceIn(0f, maxY)
                    }
                }
                .pointerInput(sheet, freezeRows, freezeCols, colPrefixPx, rowPrefixPx, scrollX, scrollY) {
                    detectTapGestures(
                        onTap = { tap ->
                            val hit = hitTestCell(
                                tap = tap,
                                sheet = sheet,
                                colPrefixPx = colPrefixPx,
                                rowPrefixPx = rowPrefixPx,
                                freezeRows = freezeRows,
                                freezeCols = freezeCols,
                                rowHeaderWidthPx = rowHeaderWidthPx,
                                colHeaderHeightPx = colHeaderHeightPx,
                                scrollX = scrollX,
                                scrollY = scrollY
                            )
                            if (hit != null) {
                                val (r, c) = hit
                                val merged = sheet.findMergedRegion(r, c)
                                val anchorR = merged?.firstRow ?: r
                                val anchorC = merged?.firstCol ?: c
                                val wasSelected = (anchorR == selectedRow && anchorC == selectedCol)
                                selectedRow = anchorR
                                selectedCol = anchorC
                                val tappedCell = sheet.getCell(anchorR, anchorC)
                                // Auto-open full detail dialog if tapping an already-selected long cell
                                if (wasSelected && (tappedCell?.displayText?.length ?: 0) > 16) {
                                    showCellDetailDialog = true
                                }
                            }
                        },
                        onDoubleTap = { tap ->
                            val hit = hitTestCell(
                                tap = tap,
                                sheet = sheet,
                                colPrefixPx = colPrefixPx,
                                rowPrefixPx = rowPrefixPx,
                                freezeRows = freezeRows,
                                freezeCols = freezeCols,
                                rowHeaderWidthPx = rowHeaderWidthPx,
                                colHeaderHeightPx = colHeaderHeightPx,
                                scrollX = scrollX,
                                scrollY = scrollY
                            )
                            if (hit != null) {
                                val merged = sheet.findMergedRegion(hit.first, hit.second)
                                selectedRow = merged?.firstRow ?: hit.first
                                selectedCol = merged?.firstCol ?: hit.second
                                showCellDetailDialog = true
                            }
                        }
                    )
                }
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val freezeWidthPx = colPrefixPx[freezeCols]
                val freezeHeightPx = rowPrefixPx[freezeRows]
                val bodyLeft = rowHeaderWidthPx + freezeWidthPx
                val bodyTop = colHeaderHeightPx + freezeHeightPx

                // 1. Main scrollable body (bottom-right quadrant)
                clipRect(
                    left = bodyLeft,
                    top = bodyTop,
                    right = size.width,
                    bottom = size.height
                ) {
                    drawGridRegion(
                        sheet = sheet,
                        colPrefixPx = colPrefixPx,
                        rowPrefixPx = rowPrefixPx,
                        startRow = freezeRows,
                        endRowExclusive = sheet.rowCount,
                        startCol = freezeCols,
                        endColExclusive = sheet.colCount,
                        originX = rowHeaderWidthPx - scrollX,
                        originY = colHeaderHeightPx - scrollY,
                        clipLeft = bodyLeft,
                        clipTop = bodyTop,
                        clipRight = size.width,
                        clipBottom = size.height,
                        zoom = zoom,
                        density = density,
                        palette = palette,
                        selectedRow = selectedRow,
                        selectedCol = selectedCol,
                        searchMatchKeys = sheetMatchKeys,
                        activeMatchKey = activeMatchKey,
                        textPaint = textPaint
                    )
                }

                // 2. Frozen top rows (top-right quadrant)
                if (freezeRows > 0) {
                    clipRect(
                        left = bodyLeft,
                        top = colHeaderHeightPx,
                        right = size.width,
                        bottom = bodyTop
                    ) {
                        drawGridRegion(
                            sheet = sheet,
                            colPrefixPx = colPrefixPx,
                            rowPrefixPx = rowPrefixPx,
                            startRow = 0,
                            endRowExclusive = freezeRows,
                            startCol = freezeCols,
                            endColExclusive = sheet.colCount,
                            originX = rowHeaderWidthPx - scrollX,
                            originY = colHeaderHeightPx,
                            clipLeft = bodyLeft,
                            clipTop = colHeaderHeightPx,
                            clipRight = size.width,
                            clipBottom = bodyTop,
                            zoom = zoom,
                            density = density,
                            palette = palette,
                            selectedRow = selectedRow,
                            selectedCol = selectedCol,
                            searchMatchKeys = sheetMatchKeys,
                            activeMatchKey = activeMatchKey,
                            textPaint = textPaint
                        )
                    }
                }

                // 3. Frozen left columns (bottom-left quadrant)
                if (freezeCols > 0) {
                    clipRect(
                        left = rowHeaderWidthPx,
                        top = bodyTop,
                        right = bodyLeft,
                        bottom = size.height
                    ) {
                        drawGridRegion(
                            sheet = sheet,
                            colPrefixPx = colPrefixPx,
                            rowPrefixPx = rowPrefixPx,
                            startRow = freezeRows,
                            endRowExclusive = sheet.rowCount,
                            startCol = 0,
                            endColExclusive = freezeCols,
                            originX = rowHeaderWidthPx,
                            originY = colHeaderHeightPx - scrollY,
                            clipLeft = rowHeaderWidthPx,
                            clipTop = bodyTop,
                            clipRight = bodyLeft,
                            clipBottom = size.height,
                            zoom = zoom,
                            density = density,
                            palette = palette,
                            selectedRow = selectedRow,
                            selectedCol = selectedCol,
                            searchMatchKeys = sheetMatchKeys,
                            activeMatchKey = activeMatchKey,
                            textPaint = textPaint
                        )
                    }
                }

                // 4. Frozen top-left corner quadrant
                if (freezeRows > 0 && freezeCols > 0) {
                    clipRect(
                        left = rowHeaderWidthPx,
                        top = colHeaderHeightPx,
                        right = bodyLeft,
                        bottom = bodyTop
                    ) {
                        drawGridRegion(
                            sheet = sheet,
                            colPrefixPx = colPrefixPx,
                            rowPrefixPx = rowPrefixPx,
                            startRow = 0,
                            endRowExclusive = freezeRows,
                            startCol = 0,
                            endColExclusive = freezeCols,
                            originX = rowHeaderWidthPx,
                            originY = colHeaderHeightPx,
                            clipLeft = rowHeaderWidthPx,
                            clipTop = colHeaderHeightPx,
                            clipRight = bodyLeft,
                            clipBottom = bodyTop,
                            zoom = zoom,
                            density = density,
                            palette = palette,
                            selectedRow = selectedRow,
                            selectedCol = selectedCol,
                            searchMatchKeys = sheetMatchKeys,
                            activeMatchKey = activeMatchKey,
                            textPaint = textPaint
                        )
                    }
                }

                // 5. Column headers (A, B, C...)
                drawColumnHeaders(
                    sheet = sheet,
                    colPrefixPx = colPrefixPx,
                    freezeCols = freezeCols,
                    rowHeaderWidthPx = rowHeaderWidthPx,
                    colHeaderHeightPx = colHeaderHeightPx,
                    scrollX = scrollX,
                    selectedCol = selectedCol,
                    density = density,
                    zoom = zoom,
                    palette = palette,
                    headerPaint = headerPaint
                )

                // 6. Row headers (1, 2, 3...)
                drawRowHeaders(
                    sheet = sheet,
                    rowPrefixPx = rowPrefixPx,
                    freezeRows = freezeRows,
                    rowHeaderWidthPx = rowHeaderWidthPx,
                    colHeaderHeightPx = colHeaderHeightPx,
                    scrollY = scrollY,
                    selectedRow = selectedRow,
                    density = density,
                    zoom = zoom,
                    palette = palette,
                    headerPaint = headerPaint
                )

                // 7. Top-left origin corner cell
                drawRect(
                    color = palette.headerCellBg,
                    topLeft = Offset.Zero,
                    size = Size(rowHeaderWidthPx, colHeaderHeightPx)
                )
                drawRect(
                    color = palette.gridLine,
                    topLeft = Offset.Zero,
                    size = Size(rowHeaderWidthPx, colHeaderHeightPx),
                    style = Stroke(width = 1f)
                )

                // 8. Freeze pane divider lines
                if (freezeRows > 0) {
                    drawLine(
                        color = palette.selectionAccent.copy(alpha = 0.7f),
                        start = Offset(0f, bodyTop),
                        end = Offset(size.width, bodyTop),
                        strokeWidth = 2f * density
                    )
                }
                if (freezeCols > 0) {
                    drawLine(
                        color = palette.selectionAccent.copy(alpha = 0.7f),
                        start = Offset(bodyLeft, 0f),
                        end = Offset(bodyLeft, size.height),
                        strokeWidth = 2f * density
                    )
                }
            }
        }

        // Bottom Sheet Tabs + Quick Controls
        Surface(
            tonalElevation = 4.dp,
            shadowElevation = 6.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FilterChip(
                        selected = freezeRows > 0,
                        onClick = onToggleFreezeFirstRow,
                        label = { Text("冻首行", fontSize = 12.sp) }
                    )
                    FilterChip(
                        selected = freezeCols > 0,
                        onClick = onToggleFreezeFirstCol,
                        label = { Text("冻首列", fontSize = 12.sp) }
                    )
                    FilterChip(
                        selected = settings.excelAutoFit,
                        onClick = onToggleAutoFit,
                        label = { Text("列宽自适应", fontSize = 12.sp) }
                    )
                }

                HorizontalDivider(color = palette.gridLine)

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    document.sheets.forEachIndexed { idx, s ->
                        val active = idx == activeSheetIndex
                        Surface(
                            onClick = {
                                activeSheetIndex = idx
                                selectedRow = 0
                                selectedCol = 0
                            },
                            shape = RoundedCornerShape(8.dp),
                            color = if (active) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant
                            }
                        ) {
                            Text(
                                text = s.name,
                                color = if (active) {
                                    MaterialTheme.colorScheme.onPrimary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun DrawScope.drawGridRegion(
    sheet: SheetModel,
    colPrefixPx: FloatArray,
    rowPrefixPx: FloatArray,
    startRow: Int,
    endRowExclusive: Int,
    startCol: Int,
    endColExclusive: Int,
    originX: Float,
    originY: Float,
    clipLeft: Float,
    clipTop: Float,
    clipRight: Float,
    clipBottom: Float,
    zoom: Float,
    density: Float,
    palette: ReaderPalette,
    selectedRow: Int,
    selectedCol: Int,
    searchMatchKeys: Set<Long>,
    activeMatchKey: Long?,
    textPaint: Paint
) {
    if (startRow >= endRowExclusive || startCol >= endColExclusive) return

    val firstVisibleRow = findFirstIndex(rowPrefixPx, startRow, endRowExclusive, clipTop - originY)
    val lastVisibleRow = findLastIndex(rowPrefixPx, firstVisibleRow, endRowExclusive, clipBottom - originY)
    val firstVisibleCol = findFirstIndex(colPrefixPx, startCol, endColExclusive, clipLeft - originX)
    val lastVisibleCol = findLastIndex(colPrefixPx, firstVisibleCol, endColExclusive, clipRight - originX)

    // Fill background for visible area
    drawRect(
        color = palette.paperBackground,
        topLeft = Offset(clipLeft, clipTop),
        size = Size(clipRight - clipLeft, clipBottom - clipTop)
    )

    val drawnMergedAnchors = HashSet<Long>()

    for (r in firstVisibleRow..lastVisibleRow) {
        val top = originY + rowPrefixPx[r]
        val bottom = originY + rowPrefixPx[r + 1]

        for (c in firstVisibleCol..lastVisibleCol) {
            val merged = sheet.findMergedRegion(r, c)
            if (merged != null) {
                val anchorKey = cellKey(merged.firstRow, merged.firstCol)
                if (!drawnMergedAnchors.add(anchorKey)) continue
                val mLeft = originX + colPrefixPx[merged.firstCol]
                val mRight = originX + colPrefixPx[merged.lastCol + 1]
                val mTop = originY + rowPrefixPx[merged.firstRow]
                val mBottom = originY + rowPrefixPx[merged.lastRow + 1]
                drawSingleCell(
                    cell = sheet.getCell(merged.firstRow, merged.firstCol),
                    row = merged.firstRow,
                    col = merged.firstCol,
                    left = mLeft,
                    top = mTop,
                    right = mRight,
                    bottom = mBottom,
                    zoom = zoom,
                    density = density,
                    palette = palette,
                    isSelected = (selectedRow == merged.firstRow && selectedCol == merged.firstCol),
                    isSearchMatch = anchorKey in searchMatchKeys,
                    isActiveMatch = anchorKey == activeMatchKey,
                    textPaint = textPaint
                )
            } else {
                val left = originX + colPrefixPx[c]
                val right = originX + colPrefixPx[c + 1]
                val key = cellKey(r, c)
                drawSingleCell(
                    cell = sheet.getCell(r, c),
                    row = r,
                    col = c,
                    left = left,
                    top = top,
                    right = right,
                    bottom = bottom,
                    zoom = zoom,
                    density = density,
                    palette = palette,
                    isSelected = (selectedRow == r && selectedCol == c),
                    isSearchMatch = key in searchMatchKeys,
                    isActiveMatch = key == activeMatchKey,
                    textPaint = textPaint
                )
            }
        }
    }
}

private fun DrawScope.drawSingleCell(
    cell: CellData?,
    row: Int,
    col: Int,
    left: Float,
    top: Float,
    right: Float,
    bottom: Float,
    zoom: Float,
    density: Float,
    palette: ReaderPalette,
    isSelected: Boolean,
    isSearchMatch: Boolean,
    isActiveMatch: Boolean,
    textPaint: Paint
) {
    val w = right - left
    val h = bottom - top
    if (w <= 0f || h <= 0f) return

    val fillColor = when {
        isActiveMatch -> palette.activeSearchHighlightBg
        isSearchMatch -> palette.searchHighlightBg
        cell?.bgColorArgb != null -> adaptCellBgForTheme(Color(cell.bgColorArgb), palette)
        else -> palette.paperBackground
    }

    drawRect(
        color = fillColor,
        topLeft = Offset(left, top),
        size = Size(w, h)
    )

    // Standard gridline
    drawRect(
        color = palette.gridLine,
        topLeft = Offset(left, top),
        size = Size(w, h),
        style = Stroke(width = 1f)
    )

    // Explicit darker cell borders if defined in workbook
    if (cell != null) {
        val borderColor = palette.textSecondary.copy(alpha = 0.55f)
        val sw = 1.4f
        if (cell.borders.top) drawLine(borderColor, Offset(left, top), Offset(right, top), sw)
        if (cell.borders.bottom) drawLine(borderColor, Offset(left, bottom), Offset(right, bottom), sw)
        if (cell.borders.left) drawLine(borderColor, Offset(left, top), Offset(left, bottom), sw)
        if (cell.borders.right) drawLine(borderColor, Offset(right, top), Offset(right, bottom), sw)
    }

    // Cell text
    if (cell != null && cell.displayText.isNotEmpty()) {
        val padX = 5f * density * zoom.coerceIn(0.7f, 1.5f)
        val availW = (w - padX * 2f).coerceAtLeast(4f)
        textPaint.textSize = cell.fontSizeSp * density * zoom
        textPaint.typeface = when {
            cell.bold && cell.italic -> Typeface.create(Typeface.DEFAULT, Typeface.BOLD_ITALIC)
            cell.bold -> Typeface.DEFAULT_BOLD
            cell.italic -> Typeface.create(Typeface.DEFAULT, Typeface.ITALIC)
            else -> Typeface.DEFAULT
        }
        textPaint.isUnderlineText = cell.linkUrl != null
        val textColor = when {
            isActiveMatch || isSearchMatch -> Color(0xFF111827)
            cell.linkUrl != null -> palette.linkColor
            cell.textColorArgb != null -> adaptCellTextForTheme(Color(cell.textColorArgb), fillColor, palette)
            else -> palette.textPrimary
        }
        textPaint.color = textColor.toArgb()

        val canvas = drawContext.canvas.nativeCanvas
        canvas.save()
        canvas.clipRect(left + 1f, top + 1f, right - 1f, bottom - 1f)

        val fm = textPaint.fontMetrics
        val lineHeight = fm.descent - fm.ascent
        val rawLine = cell.displayText.replace('\n', ' ')
        val count = textPaint.breakText(rawLine, true, availW, null)
        val drawn = if (count < rawLine.length && count >= 2) {
            rawLine.substring(0, count - 1) + "…"
        } else {
            rawLine.substring(0, count)
        }
        val measuredW = textPaint.measureText(drawn)
        val drawX = when (cell.hAlign) {
            CellHAlign.CENTER -> left + (w - measuredW) / 2f
            CellHAlign.END -> right - padX - measuredW
            CellHAlign.START -> left + padX
        }
        val drawY = top + (h - lineHeight) / 2f - fm.ascent
        canvas.drawText(drawn, drawX, drawY, textPaint)
        canvas.restore()
    }

    if (isSelected) {
        drawRect(
            color = palette.selectionAccent,
            topLeft = Offset(left + 1f, top + 1f),
            size = Size((w - 2f).coerceAtLeast(1f), (h - 2f).coerceAtLeast(1f)),
            style = Stroke(width = 2.2f * density)
        )
    }
}

private fun DrawScope.drawColumnHeaders(
    sheet: SheetModel,
    colPrefixPx: FloatArray,
    freezeCols: Int,
    rowHeaderWidthPx: Float,
    colHeaderHeightPx: Float,
    scrollX: Float,
    selectedCol: Int,
    density: Float,
    zoom: Float,
    palette: ReaderPalette,
    headerPaint: Paint
) {
    headerPaint.textSize = 11f * density * zoom.coerceIn(0.85f, 1.3f)
    val fm = headerPaint.fontMetrics
    val textY = (colHeaderHeightPx - (fm.descent - fm.ascent)) / 2f - fm.ascent

    fun drawRange(startCol: Int, endColExclusive: Int, originX: Float, clipL: Float, clipR: Float) {
        if (startCol >= endColExclusive || clipR <= clipL) return
        clipRect(left = clipL, top = 0f, right = clipR, bottom = colHeaderHeightPx) {
            val first = findFirstIndex(colPrefixPx, startCol, endColExclusive, clipL - originX)
            val last = findLastIndex(colPrefixPx, first, endColExclusive, clipR - originX)
            for (c in first..last) {
                val l = originX + colPrefixPx[c]
                val r = originX + colPrefixPx[c + 1]
                val active = c == selectedCol
                drawRect(
                    color = if (active) palette.selectionAccent.copy(alpha = 0.22f) else palette.headerCellBg,
                    topLeft = Offset(l, 0f),
                    size = Size(r - l, colHeaderHeightPx)
                )
                drawRect(
                    color = palette.gridLine,
                    topLeft = Offset(l, 0f),
                    size = Size(r - l, colHeaderHeightPx),
                    style = Stroke(width = 1f)
                )
                headerPaint.color = if (active) palette.selectionAccent.toArgb() else palette.textSecondary.toArgb()
                drawContext.canvas.nativeCanvas.drawText(
                    columnIndexToName(c),
                    (l + r) / 2f,
                    textY,
                    headerPaint
                )
            }
        }
    }

    val freezeW = colPrefixPx[freezeCols]
    drawRange(0, freezeCols, rowHeaderWidthPx, rowHeaderWidthPx, rowHeaderWidthPx + freezeW)
    drawRange(freezeCols, sheet.colCount, rowHeaderWidthPx - scrollX, rowHeaderWidthPx + freezeW, size.width)
}

private fun DrawScope.drawRowHeaders(
    sheet: SheetModel,
    rowPrefixPx: FloatArray,
    freezeRows: Int,
    rowHeaderWidthPx: Float,
    colHeaderHeightPx: Float,
    scrollY: Float,
    selectedRow: Int,
    density: Float,
    zoom: Float,
    palette: ReaderPalette,
    headerPaint: Paint
) {
    headerPaint.textSize = 11f * density * zoom.coerceIn(0.85f, 1.3f)
    val fm = headerPaint.fontMetrics

    fun drawRange(startRow: Int, endRowExclusive: Int, originY: Float, clipT: Float, clipB: Float) {
        if (startRow >= endRowExclusive || clipB <= clipT) return
        clipRect(left = 0f, top = clipT, right = rowHeaderWidthPx, bottom = clipB) {
            val first = findFirstIndex(rowPrefixPx, startRow, endRowExclusive, clipT - originY)
            val last = findLastIndex(rowPrefixPx, first, endRowExclusive, clipB - originY)
            for (r in first..last) {
                val t = originY + rowPrefixPx[r]
                val b = originY + rowPrefixPx[r + 1]
                val active = r == selectedRow
                drawRect(
                    color = if (active) palette.selectionAccent.copy(alpha = 0.22f) else palette.headerCellBg,
                    topLeft = Offset(0f, t),
                    size = Size(rowHeaderWidthPx, b - t)
                )
                drawRect(
                    color = palette.gridLine,
                    topLeft = Offset(0f, t),
                    size = Size(rowHeaderWidthPx, b - t),
                    style = Stroke(width = 1f)
                )
                headerPaint.color = if (active) palette.selectionAccent.toArgb() else palette.textSecondary.toArgb()
                val textY = t + ((b - t) - (fm.descent - fm.ascent)) / 2f - fm.ascent
                drawContext.canvas.nativeCanvas.drawText(
                    (r + 1).toString(),
                    rowHeaderWidthPx / 2f,
                    textY,
                    headerPaint
                )
            }
        }
    }

    val freezeH = rowPrefixPx[freezeRows]
    drawRange(0, freezeRows, colHeaderHeightPx, colHeaderHeightPx, colHeaderHeightPx + freezeH)
    drawRange(freezeRows, sheet.rowCount, colHeaderHeightPx - scrollY, colHeaderHeightPx + freezeH, size.height)
}

private fun hitTestCell(
    tap: Offset,
    sheet: SheetModel,
    colPrefixPx: FloatArray,
    rowPrefixPx: FloatArray,
    freezeRows: Int,
    freezeCols: Int,
    rowHeaderWidthPx: Float,
    colHeaderHeightPx: Float,
    scrollX: Float,
    scrollY: Float
): Pair<Int, Int>? {
    if (tap.x < rowHeaderWidthPx || tap.y < colHeaderHeightPx) return null
    val freezeW = colPrefixPx[freezeCols]
    val freezeH = rowPrefixPx[freezeRows]

    val colCoord = if (tap.x < rowHeaderWidthPx + freezeW) {
        tap.x - rowHeaderWidthPx
    } else {
        tap.x - rowHeaderWidthPx + scrollX
    }
    val rowCoord = if (tap.y < colHeaderHeightPx + freezeH) {
        tap.y - colHeaderHeightPx
    } else {
        tap.y - colHeaderHeightPx + scrollY
    }

    val col = findFirstIndex(colPrefixPx, 0, sheet.colCount, colCoord)
    val row = findFirstIndex(rowPrefixPx, 0, sheet.rowCount, rowCoord)
    if (row !in 0 until sheet.rowCount || col !in 0 until sheet.colCount) return null
    return row to col
}

private fun findFirstIndex(prefix: FloatArray, minIdx: Int, maxExclusive: Int, target: Float): Int {
    if (maxExclusive <= minIdx) return minIdx
    var lo = minIdx
    var hi = maxExclusive - 1
    while (lo < hi) {
        val mid = (lo + hi) ushr 1
        if (prefix[mid + 1] <= target) lo = mid + 1 else hi = mid
    }
    return lo
}

private fun findLastIndex(prefix: FloatArray, minIdx: Int, maxExclusive: Int, target: Float): Int {
    if (maxExclusive <= minIdx) return minIdx
    var lo = minIdx
    var hi = maxExclusive - 1
    while (lo < hi) {
        val mid = (lo + hi + 1) ushr 1
        if (prefix[mid] < target) lo = mid else hi = mid - 1
    }
    return min(lo, maxExclusive - 1)
}

private fun adaptCellBgForTheme(color: Color, palette: ReaderPalette): Color {
    if (!palette.isDark) return color
    // Tone down bright white/pastel fills in dark mode so cells stay comfortable
    return if (color.luminance() > 0.85f) palette.paperBackground else color.copy(alpha = 0.72f)
}

private fun adaptCellTextForTheme(text: Color, bg: Color, palette: ReaderPalette): Color {
    val bgLum = bg.luminance()
    val txtLum = text.luminance()
    return if (kotlin.math.abs(bgLum - txtLum) < 0.25f) {
        if (bgLum < 0.45f) Color(0xFFE5E7EB) else Color(0xFF111827)
    } else {
        text
    }
}

@Composable
private fun CellDetailDialog(
    sheetName: String,
    address: String,
    cell: CellData?,
    onCopy: (String) -> Unit,
    onOpenUrl: (String) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("$sheetName · 单元格 $address") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
            ) {
                Text(
                    text = "显示内容",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(6.dp))
                SelectionContainer {
                    Text(
                        text = cell?.displayText?.ifEmpty { "（空单元格）" } ?: "（空单元格）",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                            .padding(10.dp)
                    )
                }

                if (!cell?.rawFormula.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = "原始公式（只读）",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    SelectionContainer {
                        Text(
                            text = "=${cell?.rawFormula}",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                                .padding(10.dp)
                        )
                    }
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("关闭") }
        },
        confirmButton = {
            if (cell?.linkUrl != null) {
                TextButton(onClick = { onOpenUrl(cell.linkUrl) }) {
                    Text("打开链接")
                }
            }
            if (!cell?.displayText.isNullOrEmpty()) {
                TextButton(onClick = { onCopy(cell!!.displayText) }) {
                    Text("复制内容")
                }
            }
        }
    )
}

private fun copyCellText(context: Context, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText("cell_value", text))
    Toast.makeText(context, "已复制单元格内容", Toast.LENGTH_SHORT).show()
}
