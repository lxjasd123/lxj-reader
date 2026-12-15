package com.lxj.reader.ui.reader

import android.app.Activity
import android.content.pm.ActivityInfo
import android.view.WindowManager
import android.widget.Toast
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lxj.reader.data.settings.OrientationLock
import com.lxj.reader.data.settings.PdfScrollMode
import com.lxj.reader.data.settings.ReaderSettings
import com.lxj.reader.data.settings.ReaderSettingsRepository
import com.lxj.reader.data.settings.ReaderThemeMode
import com.lxj.reader.engine.spreadsheet.formatCellAddress
import com.lxj.reader.model.NavigationTarget
import com.lxj.reader.ui.components.ExternalLinkDialog
import com.lxj.reader.ui.reader.pdf.PdfViewerContent
import com.lxj.reader.ui.reader.rich.RichDocumentViewerContent
import com.lxj.reader.ui.reader.spreadsheet.SpreadsheetViewerContent
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReaderScreen(
    viewModel: ReaderViewModel,
    settingsRepository: ReaderSettingsRepository,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val activity = context as? Activity
    val scope = rememberCoroutineScope()

    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val settings by settingsRepository.settings.collectAsStateWithLifecycle(initialValue = ReaderSettings())

    var showBars by remember { mutableStateOf(true) }
    var showTocBookmarksSheet by remember { mutableStateOf(false) }
    var showSettingsSheet by remember { mutableStateOf(false) }

    // Track current reading position for instant bookmark creation
    var currentTarget by remember { mutableStateOf<NavigationTarget?>(null) }
    var currentBookmarkLabel by remember { mutableStateOf("当前位置") }

    // Apply Keep-Screen-On and Orientation Lock flags cleanly (never FLAG_SECURE)
    LaunchedEffect(settings.keepScreenOn) {
        if (settings.keepScreenOn) {
            activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    LaunchedEffect(settings.orientationLock) {
        activity?.requestedOrientation = when (settings.orientationLock) {
            OrientationLock.PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            OrientationLock.LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            OrientationLock.SYSTEM -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }

    uiState.pendingExternalUrl?.let { url ->
        ExternalLinkDialog(
            url = url,
            onDismiss = { viewModel.dismissExternalUrl() }
        )
    }

    if (showTocBookmarksSheet) {
        TocAndBookmarksSheet(
            toc = uiState.toc,
            bookmarks = uiState.bookmarks,
            onSelectTarget = { target ->
                showTocBookmarksSheet = false
                viewModel.jumpTo(target)
            },
            onAddCurrentBookmark = {
                val target = currentTarget
                if (target != null) {
                    viewModel.addBookmark(currentBookmarkLabel, target)
                    Toast.makeText(context, "已添加书签：$currentBookmarkLabel", Toast.LENGTH_SHORT).show()
                }
            },
            onDeleteBookmark = { id -> viewModel.deleteBookmark(id) },
            onDismiss = { showTocBookmarksSheet = false }
        )
    }

    if (showSettingsSheet) {
        ReaderSettingsBottomSheet(
            settings = settings,
            content = uiState.content,
            onThemeChange = { mode -> scope.launch { settingsRepository.setThemeMode(mode) } },
            onKeepScreenOnChange = { on -> scope.launch { settingsRepository.setKeepScreenOn(on) } },
            onOrientationChange = { lock -> scope.launch { settingsRepository.setOrientationLock(lock) } },
            onPdfScrollModeChange = { mode -> scope.launch { settingsRepository.setPdfScrollMode(mode) } },
            onPdfAutoCropChange = { crop -> scope.launch { settingsRepository.setPdfAutoCrop(crop) } },
            onPdfDarkInvertChange = { inv -> scope.launch { settingsRepository.setPdfDarkInvert(inv) } },
            onFontScaleChange = { scale -> scope.launch { settingsRepository.setFontScale(scale) } },
            onExcelFreezeRowChange = { v -> scope.launch { settingsRepository.setExcelFreezeFirstRow(v) } },
            onExcelFreezeColChange = { v -> scope.launch { settingsRepository.setExcelFreezeFirstCol(v) } },
            onExcelAutoFitChange = { v -> scope.launch { settingsRepository.setExcelAutoFit(v) } },
            onDismiss = { showSettingsSheet = false }
        )
    }

    Scaffold(
        topBar = {
            if (showBars || uiState.isSearchVisible || uiState.content is LoadedContent.Spreadsheet) {
                Column {
                    TopAppBar(
                        title = {
                            Text(
                                text = uiState.document?.displayName ?: "加载中…",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.titleMedium
                            )
                        },
                        navigationIcon = {
                            IconButton(onClick = onBack) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                            }
                        },
                        actions = {
                            IconButton(onClick = { viewModel.toggleSearchBar(!uiState.isSearchVisible) }) {
                                Icon(Icons.Default.Search, contentDescription = "文档内搜索")
                            }
                            IconButton(
                                onClick = {
                                    val target = currentTarget
                                    if (target != null) {
                                        viewModel.addBookmark(currentBookmarkLabel, target)
                                        Toast.makeText(context, "已添加书签：$currentBookmarkLabel", Toast.LENGTH_SHORT).show()
                                    }
                                }
                            ) {
                                Icon(Icons.Default.BookmarkAdd, contentDescription = "添加书签")
                            }
                            IconButton(onClick = { showTocBookmarksSheet = true }) {
                                Icon(Icons.AutoMirrored.Filled.List, contentDescription = "目录与书签")
                            }
                            IconButton(onClick = { showSettingsSheet = true }) {
                                Icon(Icons.Default.Tune, contentDescription = "阅读设置")
                            }
                        }
                    )

                    if (uiState.isSearchVisible) {
                        Surface(tonalElevation = 4.dp, modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                OutlinedTextField(
                                    value = uiState.searchQuery,
                                    onValueChange = viewModel::updateSearchQuery,
                                    placeholder = { Text("输入关键词全文搜索…") },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                if (uiState.isSearching) {
                                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                                } else if (uiState.searchQuery.isNotBlank()) {
                                    val countText = if (uiState.totalMatches > 0) {
                                        "${uiState.activeMatchIndex + 1}/${uiState.totalMatches}"
                                    } else {
                                        "0"
                                    }
                                    Text(
                                        text = countText,
                                        style = MaterialTheme.typography.labelMedium,
                                        modifier = Modifier.padding(horizontal = 4.dp)
                                    )
                                }
                                IconButton(
                                    onClick = { viewModel.prevSearchMatch() },
                                    enabled = uiState.totalMatches > 0
                                ) {
                                    Icon(Icons.Default.KeyboardArrowUp, contentDescription = "上一个结果")
                                }
                                IconButton(
                                    onClick = { viewModel.nextSearchMatch() },
                                    enabled = uiState.totalMatches > 0
                                ) {
                                    Icon(Icons.Default.KeyboardArrowDown, contentDescription = "下一个结果")
                                }
                                IconButton(onClick = { viewModel.toggleSearchBar(false) }) {
                                    Icon(Icons.Default.Close, contentDescription = "关闭搜索")
                                }
                            }
                        }
                    }
                }
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            when (val content = uiState.content) {
                is LoadedContent.Loading -> {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularProgressIndicator()
                            Spacer(modifier = Modifier.height(12.dp))
                            Text("正在纯本地解析文档…", style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }

                is LoadedContent.Error -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(32.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                text = "无法打开文档",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = content.message,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(modifier = Modifier.height(16.dp))
                            Button(onClick = onBack) { Text("返回首页") }
                        }
                    }
                }

                is LoadedContent.Pdf -> {
                    val initPage = (uiState.initialTarget as? NavigationTarget.PdfPage)?.pageIndex ?: 0
                    PdfViewerContent(
                        engine = content.engine,
                        settings = settings,
                        initialPage = initPage,
                        jumpTarget = uiState.pendingJumpTarget as? NavigationTarget.PdfPage,
                        jumpCounter = uiState.jumpEventCounter,
                        searchMatches = uiState.pdfMatches,
                        activeMatchIndex = uiState.activeMatchIndex,
                        showBars = showBars,
                        onToggleBars = { showBars = !showBars },
                        onCurrentPageChanged = { pageIdx, totalPages ->
                            val target = NavigationTarget.PdfPage(pageIdx)
                            val label = "第 ${pageIdx + 1} / $totalPages 页"
                            currentTarget = target
                            currentBookmarkLabel = "第 ${pageIdx + 1} 页"
                            val pct = (((pageIdx + 1).toFloat() / totalPages.coerceAtLeast(1)) * 100f).roundToInt()
                            viewModel.reportProgress(target, pct, label)
                        },
                        onOpenExternalUrl = { url -> viewModel.requestExternalUrl(url) },
                        onToggleScrollMode = {
                            val next = if (settings.pdfScrollMode == PdfScrollMode.CONTINUOUS_VERTICAL) {
                                PdfScrollMode.SINGLE_PAGE_HORIZONTAL
                            } else {
                                PdfScrollMode.CONTINUOUS_VERTICAL
                            }
                            scope.launch { settingsRepository.setPdfScrollMode(next) }
                        },
                        onToggleAutoCrop = {
                            scope.launch { settingsRepository.setPdfAutoCrop(!settings.pdfAutoCrop) }
                        },
                        onToggleDarkInvert = {
                            scope.launch { settingsRepository.setPdfDarkInvert(!settings.pdfDarkInvert) }
                        }
                    )
                }

                is LoadedContent.Rich -> {
                    val initBlock = (uiState.initialTarget as? NavigationTarget.RichBlockTarget)?.blockIndex ?: 0
                    RichDocumentViewerContent(
                        document = content.document,
                        settings = settings,
                        initialBlockIndex = initBlock,
                        jumpTarget = uiState.pendingJumpTarget as? NavigationTarget.RichBlockTarget,
                        jumpCounter = uiState.jumpEventCounter,
                        searchMatches = uiState.richMatches,
                        activeMatchIndex = uiState.activeMatchIndex,
                        showBars = showBars,
                        onToggleBars = { showBars = !showBars },
                        onBlockPositionChanged = { blockIdx, totalBlocks ->
                            val target = NavigationTarget.RichBlockTarget(blockIdx)
                            val pct = (((blockIdx + 1).toFloat() / totalBlocks.coerceAtLeast(1)) * 100f).roundToInt()
                            val snippet = content.document.blocks.getOrNull(blockIdx)
                                ?.searchableText?.take(18)?.ifBlank { "第 ${blockIdx + 1} 段" }
                                ?: "第 ${blockIdx + 1} 段"
                            currentTarget = target
                            currentBookmarkLabel = "$pct% · $snippet"
                            viewModel.reportProgress(target, pct, "$pct%")
                        },
                        onOpenExternalUrl = { url -> viewModel.requestExternalUrl(url) },
                        onChangeFontScale = { scale ->
                            scope.launch { settingsRepository.setFontScale(scale) }
                        }
                    )
                }

                is LoadedContent.Spreadsheet -> {
                    SpreadsheetViewerContent(
                        document = content.document,
                        settings = settings,
                        initialTarget = uiState.initialTarget as? NavigationTarget.SheetCellTarget,
                        jumpTarget = uiState.pendingJumpTarget as? NavigationTarget.SheetCellTarget,
                        jumpCounter = uiState.jumpEventCounter,
                        searchMatches = uiState.sheetMatches,
                        activeMatchIndex = uiState.activeMatchIndex,
                        onPositionChanged = { sheetIdx, sheetName, row, col, totalSheets ->
                            val target = NavigationTarget.SheetCellTarget(sheetIdx, row, col)
                            val addr = formatCellAddress(row, col)
                            currentTarget = target
                            currentBookmarkLabel = "$sheetName · $addr"
                            val pct = (((sheetIdx + 1).toFloat() / totalSheets.coerceAtLeast(1)) * 100f).roundToInt()
                            viewModel.reportProgress(target, pct, "$sheetName · $addr")
                        },
                        onOpenExternalUrl = { url -> viewModel.requestExternalUrl(url) },
                        onToggleFreezeFirstRow = {
                            scope.launch { settingsRepository.setExcelFreezeFirstRow(!settings.excelFreezeFirstRow) }
                        },
                        onToggleFreezeFirstCol = {
                            scope.launch { settingsRepository.setExcelFreezeFirstCol(!settings.excelFreezeFirstCol) }
                        },
                        onToggleAutoFit = {
                            scope.launch { settingsRepository.setExcelAutoFit(!settings.excelAutoFit) }
                        }
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TocAndBookmarksSheet(
    toc: List<com.lxj.reader.model.TocItem>,
    bookmarks: List<com.lxj.reader.model.BookmarkItem>,
    onSelectTarget: (NavigationTarget) -> Unit,
    onAddCurrentBookmark: () -> Unit,
    onDeleteBookmark: (Long) -> Unit,
    onDismiss: () -> Unit
) {
    var selectedTab by remember { mutableIntStateOf(0) }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .height(440.dp)
        ) {
            TabRow(selectedTabIndex = selectedTab) {
                Tab(selected = selectedTab == 0, onClick = { selectedTab = 0 }, text = { Text("目录 (${toc.size})") })
                Tab(selected = selectedTab == 1, onClick = { selectedTab = 1 }, text = { Text("书签 (${bookmarks.size})") })
            }

            if (selectedTab == 0) {
                if (toc.isEmpty()) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("当前文档未检测到目录大纲", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                } else {
                    LazyColumn(modifier = Modifier.fillMaxSize()) {
                        items(toc, key = { it.id }) { item ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onSelectTarget(item.target) }
                                    .padding(
                                        start = (16 + (item.level - 1).coerceAtLeast(0) * 14).dp,
                                        end = 16.dp,
                                        top = 12.dp,
                                        bottom = 12.dp
                                    )
                            ) {
                                Text(
                                    text = item.title,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (item.level == 1) FontWeight.Medium else FontWeight.Normal,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            HorizontalDivider()
                        }
                    }
                }
            } else {
                Column(modifier = Modifier.fillMaxSize()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.End
                    ) {
                        Button(onClick = onAddCurrentBookmark) {
                            Icon(Icons.Default.BookmarkAdd, contentDescription = null)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("添加当前位置为书签")
                        }
                    }
                    if (bookmarks.isEmpty()) {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text("暂无书签，点击上方按钮添加", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    } else {
                        LazyColumn(modifier = Modifier.fillMaxSize()) {
                            items(bookmarks, key = { it.id }) { bm ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            bm.toNavigationTarget()?.let(onSelectTarget)
                                        }
                                        .padding(horizontal = 16.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = bm.label,
                                        style = MaterialTheme.typography.bodyMedium,
                                        modifier = Modifier.weight(1f),
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    IconButton(onClick = { onDeleteBookmark(bm.id) }) {
                                        Icon(Icons.Default.DeleteOutline, contentDescription = "删除书签")
                                    }
                                }
                                HorizontalDivider()
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReaderSettingsBottomSheet(
    settings: ReaderSettings,
    content: LoadedContent,
    onThemeChange: (ReaderThemeMode) -> Unit,
    onKeepScreenOnChange: (Boolean) -> Unit,
    onOrientationChange: (OrientationLock) -> Unit,
    onPdfScrollModeChange: (PdfScrollMode) -> Unit,
    onPdfAutoCropChange: (Boolean) -> Unit,
    onPdfDarkInvertChange: (Boolean) -> Unit,
    onFontScaleChange: (Float) -> Unit,
    onExcelFreezeRowChange: (Boolean) -> Unit,
    onExcelFreezeColChange: (Boolean) -> Unit,
    onExcelAutoFitChange: (Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("阅读设置", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)

            Text("主题模式", style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ReaderThemeMode.entries.forEach { mode ->
                    FilterChip(
                        selected = settings.themeMode == mode,
                        onClick = { onThemeChange(mode) },
                        label = { Text(mode.label) }
                    )
                }
            }

            Text("屏幕方向", style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OrientationLock.entries.forEach { lock ->
                    FilterChip(
                        selected = settings.orientationLock == lock,
                        onClick = { onOrientationChange(lock) },
                        label = { Text(lock.label) }
                    )
                }
            }

            SettingSwitchRow("保持屏幕常亮", settings.keepScreenOn, onKeepScreenOnChange)

            when (content) {
                is LoadedContent.Pdf -> {
                    HorizontalDivider()
                    Text("PDF 专项设置", style = MaterialTheme.typography.labelLarge)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PdfScrollMode.entries.forEach { mode ->
                            FilterChip(
                                selected = settings.pdfScrollMode == mode,
                                onClick = { onPdfScrollModeChange(mode) },
                                label = { Text(mode.label) }
                            )
                        }
                    }
                    SettingSwitchRow("自动裁剪白边", settings.pdfAutoCrop, onPdfAutoCropChange)
                    SettingSwitchRow("深色模式智能反色", settings.pdfDarkInvert, onPdfDarkInvertChange)
                }

                is LoadedContent.Rich -> {
                    HorizontalDivider()
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("字号缩放：${(settings.fontScale * 100).roundToInt()}%")
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(
                                selected = false,
                                onClick = { onFontScaleChange((settings.fontScale - 0.1f).coerceAtLeast(0.75f)) },
                                label = { Text("A-") }
                            )
                            FilterChip(
                                selected = false,
                                onClick = { onFontScaleChange(1.0f) },
                                label = { Text("默认") }
                            )
                            FilterChip(
                                selected = false,
                                onClick = { onFontScaleChange((settings.fontScale + 0.1f).coerceAtMost(1.8f)) },
                                label = { Text("A+") }
                            )
                        }
                    }
                }

                is LoadedContent.Spreadsheet -> {
                    HorizontalDivider()
                    Text("表格专项设置", style = MaterialTheme.typography.labelLarge)
                    SettingSwitchRow("强制冻结首行", settings.excelFreezeFirstRow, onExcelFreezeRowChange)
                    SettingSwitchRow("强制冻结首列", settings.excelFreezeFirstCol, onExcelFreezeColChange)
                    SettingSwitchRow("列宽自适应", settings.excelAutoFit, onExcelAutoFitChange)
                }

                else -> Unit
            }

            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@Composable
private fun SettingSwitchRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
