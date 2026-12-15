package com.lxj.reader.ui.reader

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.lxj.reader.data.repository.DocumentRepository
import com.lxj.reader.engine.markdown.NativeMarkdownEngine
import com.lxj.reader.engine.pdf.AndroidPdfEngine
import com.lxj.reader.engine.pdf.PdfSearchMatch
import com.lxj.reader.engine.rich.RichDocument
import com.lxj.reader.engine.rich.RichDocumentSearch
import com.lxj.reader.engine.rich.RichSearchMatch
import com.lxj.reader.engine.spreadsheet.PoiSpreadsheetEngine
import com.lxj.reader.engine.spreadsheet.SpreadsheetDocument
import com.lxj.reader.engine.spreadsheet.SpreadsheetSearch
import com.lxj.reader.engine.spreadsheet.SpreadsheetSearchMatch
import com.lxj.reader.engine.word.WordEngineRegistry
import com.lxj.reader.model.BookmarkItem
import com.lxj.reader.model.DocumentEngineException
import com.lxj.reader.model.DocumentFormat
import com.lxj.reader.model.EngineError
import com.lxj.reader.model.NavigationTarget
import com.lxj.reader.model.RecentDocument
import com.lxj.reader.model.TocItem
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

sealed class LoadedContent {
    data object Loading : LoadedContent()
    data class Error(val message: String) : LoadedContent()
    data class Pdf(val engine: AndroidPdfEngine) : LoadedContent()
    data class Rich(val document: RichDocument) : LoadedContent()
    data class Spreadsheet(val document: SpreadsheetDocument) : LoadedContent()
}

data class ReaderUiState(
    val document: RecentDocument? = null,
    val content: LoadedContent = LoadedContent.Loading,
    val toc: List<TocItem> = emptyList(),
    val bookmarks: List<BookmarkItem> = emptyList(),
    val initialTarget: NavigationTarget? = null,
    val pendingJumpTarget: NavigationTarget? = null,
    val jumpEventCounter: Long = 0L,
    val isSearchVisible: Boolean = false,
    val searchQuery: String = "",
    val isSearching: Boolean = false,
    val pdfMatches: List<PdfSearchMatch> = emptyList(),
    val richMatches: List<RichSearchMatch> = emptyList(),
    val sheetMatches: List<SpreadsheetSearchMatch> = emptyList(),
    val activeMatchIndex: Int = 0,
    val pendingExternalUrl: String? = null
) {
    val totalMatches: Int
        get() = when (content) {
            is LoadedContent.Pdf -> pdfMatches.size
            is LoadedContent.Rich -> richMatches.size
            is LoadedContent.Spreadsheet -> sheetMatches.size
            else -> 0
        }
}

class ReaderViewModel(
    private val docId: String,
    private val repository: DocumentRepository,
    private val markdownEngine: NativeMarkdownEngine,
    private val wordEngineRegistry: WordEngineRegistry,
    private val spreadsheetEngine: PoiSpreadsheetEngine
) : ViewModel() {

    private val _uiState = MutableStateFlow(ReaderUiState())
    val uiState: StateFlow<ReaderUiState> = _uiState.asStateFlow()

    private var pdfEngineRef: AndroidPdfEngine? = null
    private var searchJob: Job? = null
    private var saveProgressJob: Job? = null

    init {
        loadDocument()
    }

    private fun loadDocument() {
        viewModelScope.launch {
            _uiState.update { it.copy(content = LoadedContent.Loading) }
            val doc = repository.getDocumentById(docId)
            if (doc == null) {
                _uiState.update { it.copy(content = LoadedContent.Error(EngineError.FileNotFound.userMessage)) }
                return@launch
            }
            val file = File(doc.cachedPath)
            if (!file.exists()) {
                _uiState.update {
                    it.copy(
                        document = doc,
                        content = LoadedContent.Error(EngineError.FileNotFound.userMessage)
                    )
                }
                return@launch
            }

            val savedTarget = NavigationTarget.fromJson(doc.lastPositionJson)
            val bookmarks = repository.getBookmarks(docId)
            _uiState.update {
                it.copy(
                    document = doc,
                    bookmarks = bookmarks,
                    initialTarget = savedTarget
                )
            }

            when (doc.format) {
                DocumentFormat.PDF -> {
                    AndroidPdfEngine.open(file)
                        .onSuccess { engine ->
                            pdfEngineRef = engine
                            _uiState.update { it.copy(content = LoadedContent.Pdf(engine)) }
                            // Load PDF outline asynchronously so first page renders immediately
                            viewModelScope.launch {
                                val outline = engine.loadOutline()
                                _uiState.update { it.copy(toc = outline) }
                            }
                        }
                        .onFailure { err -> emitError(err) }
                }

                DocumentFormat.MARKDOWN -> {
                    markdownEngine.load(file, doc.displayName)
                        .onSuccess { rich ->
                            _uiState.update {
                                it.copy(content = LoadedContent.Rich(rich), toc = rich.toc)
                            }
                        }
                        .onFailure { err -> emitError(err) }
                }

                DocumentFormat.DOC, DocumentFormat.DOCX, DocumentFormat.WPS -> {
                    wordEngineRegistry.activeEngine().load(file, doc.format, doc.displayName)
                        .onSuccess { rich ->
                            _uiState.update {
                                it.copy(content = LoadedContent.Rich(rich), toc = rich.toc)
                            }
                        }
                        .onFailure { err -> emitError(err) }
                }

                DocumentFormat.XLS, DocumentFormat.XLSX, DocumentFormat.ET -> {
                    spreadsheetEngine.load(file, doc.format, doc.displayName)
                        .onSuccess { sheetDoc ->
                            _uiState.update {
                                it.copy(
                                    content = LoadedContent.Spreadsheet(sheetDoc),
                                    toc = sheetDoc.toTocItems()
                                )
                            }
                        }
                        .onFailure { err -> emitError(err) }
                }
            }
        }
    }

    private fun emitError(err: Throwable) {
        val msg = if (err is DocumentEngineException) err.error.userMessage
        else err.message ?: "无法打开该文档"
        _uiState.update { it.copy(content = LoadedContent.Error(msg)) }
    }

    fun requestExternalUrl(url: String) {
        val trimmed = url.trim()
        if (trimmed.isNotEmpty()) {
            _uiState.update { it.copy(pendingExternalUrl = trimmed) }
        }
    }

    fun dismissExternalUrl() {
        _uiState.update { it.copy(pendingExternalUrl = null) }
    }

    fun jumpTo(target: NavigationTarget) {
        _uiState.update {
            it.copy(
                pendingJumpTarget = target,
                jumpEventCounter = it.jumpEventCounter + 1L
            )
        }
    }

    fun toggleSearchBar(visible: Boolean) {
        if (!visible) {
            searchJob?.cancel()
            _uiState.update {
                it.copy(
                    isSearchVisible = false,
                    searchQuery = "",
                    isSearching = false,
                    pdfMatches = emptyList(),
                    richMatches = emptyList(),
                    sheetMatches = emptyList(),
                    activeMatchIndex = 0
                )
            }
        } else {
            _uiState.update { it.copy(isSearchVisible = true) }
        }
    }

    fun updateSearchQuery(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
        searchJob?.cancel()
        if (query.isBlank()) {
            _uiState.update {
                it.copy(
                    isSearching = false,
                    pdfMatches = emptyList(),
                    richMatches = emptyList(),
                    sheetMatches = emptyList(),
                    activeMatchIndex = 0
                )
            }
            return
        }

        searchJob = viewModelScope.launch {
            delay(260)
            _uiState.update { it.copy(isSearching = true) }
            when (val content = _uiState.value.content) {
                is LoadedContent.Pdf -> {
                    val matches = content.engine.searchAllPages(query)
                    _uiState.update {
                        it.copy(isSearching = false, pdfMatches = matches, activeMatchIndex = 0)
                    }
                    matches.firstOrNull()?.let { jumpTo(NavigationTarget.PdfPage(it.pageIndex)) }
                }
                is LoadedContent.Rich -> {
                    val matches = RichDocumentSearch.search(content.document, query)
                    _uiState.update {
                        it.copy(isSearching = false, richMatches = matches, activeMatchIndex = 0)
                    }
                    matches.firstOrNull()?.let {
                        jumpTo(NavigationTarget.RichBlockTarget(it.blockIndex, it.startOffset))
                    }
                }
                is LoadedContent.Spreadsheet -> {
                    val matches = SpreadsheetSearch.search(content.document, query)
                    _uiState.update {
                        it.copy(isSearching = false, sheetMatches = matches, activeMatchIndex = 0)
                    }
                    matches.firstOrNull()?.let {
                        jumpTo(NavigationTarget.SheetCellTarget(it.sheetIndex, it.row, it.col))
                    }
                }
                else -> _uiState.update { it.copy(isSearching = false) }
            }
        }
    }

    fun nextSearchMatch() {
        val total = _uiState.value.totalMatches
        if (total <= 0) return
        val next = (_uiState.value.activeMatchIndex + 1) % total
        selectSearchMatch(next)
    }

    fun prevSearchMatch() {
        val total = _uiState.value.totalMatches
        if (total <= 0) return
        val prev = (_uiState.value.activeMatchIndex - 1 + total) % total
        selectSearchMatch(prev)
    }

    private fun selectSearchMatch(index: Int) {
        _uiState.update { it.copy(activeMatchIndex = index) }
        val s = _uiState.value
        when (s.content) {
            is LoadedContent.Pdf -> s.pdfMatches.getOrNull(index)?.let {
                jumpTo(NavigationTarget.PdfPage(it.pageIndex))
            }
            is LoadedContent.Rich -> s.richMatches.getOrNull(index)?.let {
                jumpTo(NavigationTarget.RichBlockTarget(it.blockIndex, it.startOffset))
            }
            is LoadedContent.Spreadsheet -> s.sheetMatches.getOrNull(index)?.let {
                jumpTo(NavigationTarget.SheetCellTarget(it.sheetIndex, it.row, it.col))
            }
            else -> Unit
        }
    }

    fun addBookmark(label: String, target: NavigationTarget) {
        viewModelScope.launch {
            val updated = repository.addBookmark(docId, label, target)
            _uiState.update { it.copy(bookmarks = updated) }
        }
    }

    fun deleteBookmark(bookmarkId: Long) {
        viewModelScope.launch {
            val updated = repository.deleteBookmark(docId, bookmarkId)
            _uiState.update { it.copy(bookmarks = updated) }
        }
    }

    fun reportProgress(target: NavigationTarget, progressPercent: Int, progressLabel: String) {
        saveProgressJob?.cancel()
        saveProgressJob = viewModelScope.launch {
            delay(400)
            repository.updateProgress(docId, target, progressPercent, progressLabel)
        }
    }

    override fun onCleared() {
        super.onCleared()
        pdfEngineRef?.close()
        pdfEngineRef = null
    }

    class Factory(
        private val docId: String,
        private val repository: DocumentRepository,
        private val markdownEngine: NativeMarkdownEngine,
        private val wordEngineRegistry: WordEngineRegistry,
        private val spreadsheetEngine: PoiSpreadsheetEngine
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            ReaderViewModel(docId, repository, markdownEngine, wordEngineRegistry, spreadsheetEngine) as T
    }
}
