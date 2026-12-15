package com.lxj.reader.ui.home

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.lxj.reader.data.repository.DocumentRepository
import com.lxj.reader.model.FormatGroup
import com.lxj.reader.model.RecentDocument
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class HomeUiState(
    val documents: List<RecentDocument> = emptyList(),
    val selectedGroup: FormatGroup = FormatGroup.ALL,
    val searchQuery: String = "",
    val isSearchActive: Boolean = false,
    val isImporting: Boolean = false,
    val errorMessage: String? = null
)

class HomeViewModel(
    private val repository: DocumentRepository
) : ViewModel() {

    private val selectedGroup = MutableStateFlow(FormatGroup.ALL)
    private val searchQuery = MutableStateFlow("")
    private val isSearchActive = MutableStateFlow(false)
    private val isImporting = MutableStateFlow(false)
    private val errorMessage = MutableStateFlow<String?>(null)

    val uiState: StateFlow<HomeUiState> = combine(
        repository.recentDocuments,
        selectedGroup,
        searchQuery,
        isSearchActive,
        isImporting,
        errorMessage
    ) { values ->
        @Suppress("UNCHECKED_CAST")
        val allDocs = values[0] as List<RecentDocument>
        val group = values[1] as FormatGroup
        val query = (values[2] as String).trim()
        val searching = values[3] as Boolean
        val importing = values[4] as Boolean
        val error = values[5] as String?

        val filtered = allDocs.filter { doc ->
            val groupMatch = group == FormatGroup.ALL || doc.format.group == group
            val queryMatch = query.isEmpty() || doc.displayName.contains(query, ignoreCase = true)
            groupMatch && queryMatch
        }

        HomeUiState(
            documents = filtered,
            selectedGroup = group,
            searchQuery = values[2] as String,
            isSearchActive = searching,
            isImporting = importing,
            errorMessage = error
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HomeUiState())

    init {
        viewModelScope.launch { repository.refresh() }
    }

    fun selectGroup(group: FormatGroup) {
        selectedGroup.value = group
    }

    fun setSearchActive(active: Boolean) {
        isSearchActive.value = active
        if (!active) searchQuery.value = ""
    }

    fun updateSearchQuery(query: String) {
        searchQuery.value = query
    }

    fun clearError() {
        errorMessage.value = null
    }

    fun importUri(uri: Uri, onImported: (RecentDocument) -> Unit) {
        viewModelScope.launch {
            isImporting.value = true
            errorMessage.value = null
            repository.importAndRecord(uri)
                .onSuccess { doc ->
                    isImporting.value = false
                    onImported(doc)
                }
                .onFailure { err ->
                    isImporting.value = false
                    errorMessage.value = err.message ?: "无法打开所选文档"
                }
        }
    }

    fun togglePin(docId: String) {
        viewModelScope.launch { repository.togglePin(docId) }
    }

    fun removeDocument(docId: String) {
        viewModelScope.launch { repository.removeDocumentAndCache(docId) }
    }

    class Factory(private val repository: DocumentRepository) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T = HomeViewModel(repository) as T
    }
}
