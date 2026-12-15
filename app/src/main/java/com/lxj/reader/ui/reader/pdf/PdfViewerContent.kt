package com.lxj.reader.ui.reader.pdf

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Point
import android.graphics.RectF
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.lxj.reader.data.settings.PdfScrollMode
import com.lxj.reader.data.settings.ReaderSettings
import com.lxj.reader.engine.pdf.AndroidPdfEngine
import com.lxj.reader.engine.pdf.PdfPageLinks
import com.lxj.reader.engine.pdf.PdfPageSize
import com.lxj.reader.engine.pdf.PdfSearchMatch
import com.lxj.reader.engine.pdf.PdfSelectionResult
import com.lxj.reader.model.NavigationTarget
import com.lxj.reader.ui.theme.LocalReaderPalette
import com.lxj.reader.ui.theme.pdfDarkInvertColorFilter
import com.lxj.reader.ui.theme.pdfEyeCareColorFilter
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@Composable
fun PdfViewerContent(
    engine: AndroidPdfEngine,
    settings: ReaderSettings,
    initialPage: Int,
    jumpTarget: NavigationTarget.PdfPage?,
    jumpCounter: Long,
    searchMatches: List<PdfSearchMatch>,
    activeMatchIndex: Int,
    showBars: Boolean,
    onToggleBars: () -> Unit,
    onCurrentPageChanged: (pageIndex: Int, totalPages: Int) -> Unit,
    onOpenExternalUrl: (String) -> Unit,
    onToggleScrollMode: () -> Unit,
    onToggleAutoCrop: () -> Unit,
    onToggleDarkInvert: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val palette = LocalReaderPalette.current
    val totalPages = engine.pageCount.coerceAtLeast(1)

    val safeInitial = initialPage.coerceIn(0, totalPages - 1)
    var currentPage by remember { mutableIntStateOf(safeInitial) }
    var activeSelection by remember { mutableStateOf<PdfSelectionResult?>(null) }

    val listState = rememberLazyListState(initialFirstVisibleItemIndex = safeInitial)
    val pagerState = rememberPagerState(initialPage = safeInitial, pageCount = { totalPages })

    // Global pinch-to-zoom for continuous scroll mode
    var continuousZoom by remember { mutableFloatStateOf(1f) }
    var continuousPanX by remember { mutableFloatStateOf(0f) }

    val colorFilter = remember(palette.isDark, palette.isEyeCare, settings.pdfDarkInvert) {
        when {
            palette.isDark && settings.pdfDarkInvert -> pdfDarkInvertColorFilter()
            palette.isEyeCare -> pdfEyeCareColorFilter()
            else -> null
        }
    }

    // Track current page in vertical scroll mode
    val visibleFirstPage by remember { derivedStateOf { listState.firstVisibleItemIndex } }
    LaunchedEffect(visibleFirstPage, settings.pdfScrollMode) {
        if (settings.pdfScrollMode == PdfScrollMode.CONTINUOUS_VERTICAL) {
            currentPage = visibleFirstPage.coerceIn(0, totalPages - 1)
            onCurrentPageChanged(currentPage, totalPages)
        }
    }

    // Track current page in single-page horizontal mode
    LaunchedEffect(pagerState.currentPage, settings.pdfScrollMode) {
        if (settings.pdfScrollMode == PdfScrollMode.SINGLE_PAGE_HORIZONTAL) {
            currentPage = pagerState.currentPage.coerceIn(0, totalPages - 1)
            onCurrentPageChanged(currentPage, totalPages)
        }
    }

    // Keep position synced when switching between continuous and single-page modes
    LaunchedEffect(settings.pdfScrollMode) {
        if (settings.pdfScrollMode == PdfScrollMode.CONTINUOUS_VERTICAL) {
            listState.scrollToItem(currentPage)
        } else {
            pagerState.scrollToPage(currentPage)
        }
    }

    // Handle external jump targets (TOC, Bookmark, Search)
    LaunchedEffect(jumpCounter) {
        if (jumpTarget != null) {
            val targetPage = jumpTarget.pageIndex.coerceIn(0, totalPages - 1)
            currentPage = targetPage
            if (settings.pdfScrollMode == PdfScrollMode.CONTINUOUS_VERTICAL) {
                listState.scrollToItem(targetPage)
            } else {
                pagerState.scrollToPage(targetPage)
            }
        }
    }

    fun jumpToPageInternal(pageIdx: Int) {
        val clamped = pageIdx.coerceIn(0, totalPages - 1)
        currentPage = clamped
        scope.launch {
            if (settings.pdfScrollMode == PdfScrollMode.CONTINUOUS_VERTICAL) {
                listState.scrollToItem(clamped)
            } else {
                pagerState.scrollToPage(clamped)
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.canvasBackground)
    ) {
        if (settings.pdfScrollMode == PdfScrollMode.CONTINUOUS_VERTICAL) {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        detectTransformGestures { _, pan, zoom, _ ->
                            val newZoom = (continuousZoom * zoom).coerceIn(1f, 3.5f)
                            continuousZoom = newZoom
                            if (newZoom <= 1.02f) {
                                continuousPanX = 0f
                            } else {
                                val maxPan = (size.width * (newZoom - 1f)) / 2f
                                continuousPanX = (continuousPanX + pan.x).coerceIn(-maxPan, maxPan)
                            }
                        }
                    }
            ) {
                val viewportWidthPx = with(LocalDensity.current) { maxWidth.toPx().roundToInt() }
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            scaleX = continuousZoom
                            scaleY = continuousZoom
                            translationX = continuousPanX
                        },
                    contentPadding = PaddingValues(vertical = 12.dp, horizontal = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(totalPages, key = { it }) { pageIdx ->
                        PdfPageCard(
                            engine = engine,
                            pageIndex = pageIdx,
                            viewportWidthPx = (viewportWidthPx * continuousZoom.coerceAtMost(2f)).roundToInt(),
                            autoCrop = settings.pdfAutoCrop,
                            colorFilter = colorFilter,
                            searchMatches = searchMatches.filter { it.pageIndex == pageIdx },
                            activeMatch = searchMatches.getOrNull(activeMatchIndex)
                                ?.takeIf { it.pageIndex == pageIdx },
                            selection = activeSelection?.takeIf { it.pageIndex == pageIdx },
                            onTapEmpty = {
                                if (activeSelection != null) activeSelection = null
                                else onToggleBars()
                            },
                            onDoubleTap = {
                                continuousZoom = if (continuousZoom > 1.2f) 1f else 2f
                                continuousPanX = 0f
                            },
                            onGotoPage = { dest -> jumpToPageInternal(dest) },
                            onOpenExternalUrl = onOpenExternalUrl,
                            onTextSelected = { sel -> activeSelection = sel }
                        )
                    }
                }
            }
        } else {
            HorizontalPager(
                state = pagerState,
                modifier = Modifier.fillMaxSize()
            ) { pageIdx ->
                var pageZoom by remember(pageIdx) { mutableFloatStateOf(1f) }
                var pagePan by remember(pageIdx) { mutableStateOf(Offset.Zero) }

                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(pageIdx) {
                            detectTransformGestures { _, pan, zoom, _ ->
                                val newZoom = (pageZoom * zoom).coerceIn(1f, 4f)
                                pageZoom = newZoom
                                if (newZoom <= 1.02f) {
                                    pagePan = Offset.Zero
                                } else {
                                    val maxX = (size.width * (newZoom - 1f)) / 2f
                                    val maxY = (size.height * (newZoom - 1f)) / 2f
                                    pagePan = Offset(
                                        (pagePan.x + pan.x).coerceIn(-maxX, maxX),
                                        (pagePan.y + pan.y).coerceIn(-maxY, maxY)
                                    )
                                }
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    val viewportWidthPx = with(LocalDensity.current) { maxWidth.toPx().roundToInt() }
                    Box(
                        modifier = Modifier
                            .padding(8.dp)
                            .graphicsLayer {
                                scaleX = pageZoom
                                scaleY = pageZoom
                                translationX = pagePan.x
                                translationY = pagePan.y
                            }
                    ) {
                        PdfPageCard(
                            engine = engine,
                            pageIndex = pageIdx,
                            viewportWidthPx = (viewportWidthPx * pageZoom.coerceAtMost(2f)).roundToInt(),
                            autoCrop = settings.pdfAutoCrop,
                            colorFilter = colorFilter,
                            searchMatches = searchMatches.filter { it.pageIndex == pageIdx },
                            activeMatch = searchMatches.getOrNull(activeMatchIndex)
                                ?.takeIf { it.pageIndex == pageIdx },
                            selection = activeSelection?.takeIf { it.pageIndex == pageIdx },
                            onTapEmpty = {
                                if (activeSelection != null) activeSelection = null
                                else onToggleBars()
                            },
                            onDoubleTap = {
                                pageZoom = if (pageZoom > 1.2f) 1f else 2f
                                pagePan = Offset.Zero
                            },
                            onGotoPage = { dest -> jumpToPageInternal(dest) },
                            onOpenExternalUrl = onOpenExternalUrl,
                            onTextSelected = { sel -> activeSelection = sel }
                        )
                    }
                }
            }
        }

        // Floating Text Selection Copy Bar
        activeSelection?.let { sel ->
            Surface(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 12.dp, start = 16.dp, end = 16.dp),
                shape = RoundedCornerShape(14.dp),
                tonalElevation = 6.dp,
                shadowElevation = 6.dp
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = sel.selectedText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(
                        onClick = {
                            copyToClipboard(context, sel.selectedText)
                            activeSelection = null
                        }
                    ) { Text("复制") }
                    TextButton(
                        onClick = {
                            scope.launch {
                                val full = engine.getPageText(sel.pageIndex)
                                if (full.isNotBlank()) copyToClipboard(context, full)
                                activeSelection = null
                            }
                        }
                    ) { Text("全页") }
                    TextButton(onClick = { activeSelection = null }) { Text("关闭") }
                }
            }
        }

        // Bottom PDF Controls Bar
        if (showBars) {
            Surface(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth(),
                tonalElevation = 6.dp,
                shadowElevation = 8.dp
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "第 ${currentPage + 1} / $totalPages 页",
                            style = MaterialTheme.typography.labelMedium
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        if (totalPages > 1) {
                            Slider(
                                value = currentPage.toFloat(),
                                onValueChange = { jumpToPageInternal(it.roundToInt()) },
                                valueRange = 0f..(totalPages - 1).toFloat(),
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilterChip(
                            selected = settings.pdfScrollMode == PdfScrollMode.SINGLE_PAGE_HORIZONTAL,
                            onClick = onToggleScrollMode,
                            label = { Text(settings.pdfScrollMode.label) }
                        )
                        FilterChip(
                            selected = settings.pdfAutoCrop,
                            onClick = onToggleAutoCrop,
                            label = { Text("切白边") }
                        )
                        if (palette.isDark) {
                            FilterChip(
                                selected = settings.pdfDarkInvert,
                                onClick = onToggleDarkInvert,
                                label = { Text("智能反色") }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PdfPageCard(
    engine: AndroidPdfEngine,
    pageIndex: Int,
    viewportWidthPx: Int,
    autoCrop: Boolean,
    colorFilter: androidx.compose.ui.graphics.ColorFilter?,
    searchMatches: List<PdfSearchMatch>,
    activeMatch: PdfSearchMatch?,
    selection: PdfSelectionResult?,
    onTapEmpty: () -> Unit,
    onDoubleTap: () -> Unit,
    onGotoPage: (Int) -> Unit,
    onOpenExternalUrl: (String) -> Unit,
    onTextSelected: (PdfSelectionResult) -> Unit
) {
    val scope = rememberCoroutineScope()
    val palette = LocalReaderPalette.current
    var pageSize by remember(pageIndex) { mutableStateOf(PdfPageSize(595f, 842f)) }
    var cropRect by remember(pageIndex, autoCrop) { mutableStateOf(RectF(0f, 0f, 1f, 1f)) }
    var bitmap by remember(pageIndex, autoCrop, viewportWidthPx) { mutableStateOf<Bitmap?>(null) }
    var pageLinks by remember(pageIndex) { mutableStateOf(PdfPageLinks()) }

    LaunchedEffect(pageIndex, autoCrop, viewportWidthPx) {
        pageSize = engine.getPageSize(pageIndex)
        cropRect = if (autoCrop) engine.getCropBounds(pageIndex) else RectF(0f, 0f, 1f, 1f)
        bitmap = engine.renderPage(pageIndex, viewportWidthPx, autoCrop)
        pageLinks = engine.getPageLinks(pageIndex)
    }

    val croppedAspect = remember(pageSize, cropRect) {
        val w = (pageSize.widthPt * cropRect.width()).coerceAtLeast(1f)
        val h = (pageSize.heightPt * cropRect.height()).coerceAtLeast(1f)
        (w / h).coerceIn(0.35f, 2.5f)
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(croppedAspect),
        shape = RoundedCornerShape(4.dp),
        shadowElevation = 2.dp,
        color = Color.White
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(pageIndex, pageSize, cropRect, pageLinks) {
                    detectTapGestures(
                        onDoubleTap = { onDoubleTap() },
                        onTap = { tapOffset ->
                            val pdfPt = viewToPdfPoint(tapOffset, size.width, size.height, pageSize, cropRect)
                            val extHit = pageLinks.externalLinks.firstOrNull { link ->
                                link.boundsInPdfPoints.any { it.contains(pdfPt.x.toFloat(), pdfPt.y.toFloat()) }
                            }
                            if (extHit != null) {
                                onOpenExternalUrl(extHit.url)
                                return@detectTapGestures
                            }
                            val gotoHit = pageLinks.gotoLinks.firstOrNull { link ->
                                link.boundsInPdfPoints.any { it.contains(pdfPt.x.toFloat(), pdfPt.y.toFloat()) }
                            }
                            if (gotoHit != null) {
                                onGotoPage(gotoHit.destinationPage)
                                return@detectTapGestures
                            }
                            onTapEmpty()
                        },
                        onLongPress = { pressOffset ->
                            val pdfPt = viewToPdfPoint(pressOffset, size.width, size.height, pageSize, cropRect)
                            scope.launch {
                                val sel = engine.selectTextAt(pageIndex, pdfPt, pdfPt)
                                if (sel != null) {
                                    onTextSelected(sel)
                                }
                            }
                        }
                    )
                },
            contentAlignment = Alignment.Center
        ) {
            val bmp = bitmap
            if (bmp != null && !bmp.isRecycled) {
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = "第 ${pageIndex + 1} 页",
                    contentScale = ContentScale.FillBounds,
                    colorFilter = colorFilter,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
            }

            // Search & Selection Highlights Overlay
            if (searchMatches.isNotEmpty() || selection != null) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    for (match in searchMatches) {
                        val isActive = match == activeMatch
                        val color = if (isActive) palette.activeSearchHighlightBg else palette.searchHighlightBg
                        for (rect in match.boundsInPdfPoints) {
                            val mapped = pdfRectToView(rect, size.width, size.height, pageSize, cropRect)
                            drawRect(
                                color = color,
                                topLeft = Offset(mapped.left, mapped.top),
                                size = Size(mapped.width(), mapped.height())
                            )
                        }
                    }
                    selection?.boundsInPdfPoints?.forEach { rect ->
                        val mapped = pdfRectToView(rect, size.width, size.height, pageSize, cropRect)
                        drawRect(
                            color = palette.selectionAccent.copy(alpha = 0.30f),
                            topLeft = Offset(mapped.left, mapped.top),
                            size = Size(mapped.width(), mapped.height())
                        )
                    }
                }
            }
        }
    }
}

private fun viewToPdfPoint(
    offset: Offset,
    viewW: Int,
    viewH: Int,
    pageSize: PdfPageSize,
    crop: RectF
): Point {
    val normX = (offset.x / viewW.coerceAtLeast(1)).coerceIn(0f, 1f)
    val normY = (offset.y / viewH.coerceAtLeast(1)).coerceIn(0f, 1f)
    val pdfX = (crop.left + normX * crop.width()) * pageSize.widthPt
    val pdfY = (crop.top + normY * crop.height()) * pageSize.heightPt
    return Point(pdfX.roundToInt(), pdfY.roundToInt())
}

private fun pdfRectToView(
    rect: RectF,
    viewW: Float,
    viewH: Float,
    pageSize: PdfPageSize,
    crop: RectF
): RectF {
    val cropW = (crop.width() * pageSize.widthPt).coerceAtLeast(1f)
    val cropH = (crop.height() * pageSize.heightPt).coerceAtLeast(1f)
    val originX = crop.left * pageSize.widthPt
    val originY = crop.top * pageSize.heightPt
    return RectF(
        ((rect.left - originX) / cropW) * viewW,
        ((rect.top - originY) / cropH) * viewH,
        ((rect.right - originX) / cropW) * viewW,
        ((rect.bottom - originY) / cropH) * viewH
    )
}

private fun copyToClipboard(context: Context, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText("pdf_text", text))
    Toast.makeText(context, "已复制到剪贴板", Toast.LENGTH_SHORT).show()
}
