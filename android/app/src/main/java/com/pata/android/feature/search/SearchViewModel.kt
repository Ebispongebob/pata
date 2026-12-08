package com.pata.android.feature.search

import androidx.lifecycle.ViewModel
import com.pata.android.core.contract.VaultEngine
import com.pata.android.core.model.EntityType
import com.pata.android.core.model.SearchResultItem
import com.pata.android.core.model.TagSummary
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class SearchTypeFilter(val label: String, val entityType: EntityType?) {
    ALL("全部", null),
    TASK("任务", EntityType.TASK),
    NOTE("笔记", EntityType.NOTE),
    ACTIVITY("活动记录", EntityType.ACTIVITY),
    FILE("附件文件", EntityType.FILE)
}

data class SearchUiState(
    val isRestoringQuery: Boolean = true,
    val query: String = "",
    val committedQuery: String = "",
    val selectedFilter: SearchTypeFilter = SearchTypeFilter.ALL,
    val isSearching: Boolean = false,
    val allResults: List<SearchResultItem> = emptyList(),
    val visibleResults: List<SearchResultItem> = emptyList(),
    val tagShortcuts: List<TagSummary> = emptyList(),
    val errorMessage: String? = null
) {
    val hasQuery: Boolean get() = query.isNotBlank()
    val hasNoMatches: Boolean
        get() = hasQuery && !isSearching && committedQuery.isNotBlank() && visibleResults.isEmpty()
}

class SearchViewModel(
    private val vaultEngine: VaultEngine,
    private val queryStore: SearchQueryStore,
    initialQuery: String = "",
    dispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val debounceMillis: Long = 250L
) : ViewModel() {
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val _uiState = MutableStateFlow(SearchUiState())
    val uiState: StateFlow<SearchUiState> = _uiState.asStateFlow()

    private var searchJob: Job? = null

    init {
        scope.launch {
            val storedQuery = runCatching { queryStore.readLastQuery() }.getOrNull().orEmpty()
            val restoredQuery = initialQuery.ifBlank { storedQuery }
            _uiState.update {
                it.copy(
                    isRestoringQuery = false,
                    query = restoredQuery,
                    committedQuery = ""
                )
            }
            loadTagShortcuts()
            if (restoredQuery.isNotBlank()) {
                performSearch(restoredQuery, persist = false)
            }
        }
    }

    fun onQueryChange(newQuery: String) {
        searchJob?.cancel()
        _uiState.update {
            it.copy(
                query = newQuery,
                isSearching = newQuery.isNotBlank(),
                errorMessage = null
            )
        }
        searchJob = scope.launch {
            delay(debounceMillis)
            performSearch(newQuery, persist = true)
        }
    }

    fun clearQuery() {
        searchJob?.cancel()
        _uiState.update {
            it.copy(
                query = "",
                committedQuery = "",
                isSearching = false,
                allResults = emptyList(),
                visibleResults = emptyList(),
                errorMessage = null
            )
        }
        scope.launch {
            runCatching { queryStore.writeLastQuery("") }
        }
    }

    fun selectFilter(filter: SearchTypeFilter) {
        _uiState.update { state ->
            state.copy(
                selectedFilter = filter,
                visibleResults = filterResults(state.allResults, filter)
            )
        }
    }

    fun refresh() {
        val query = _uiState.value.query
        searchJob?.cancel()
        searchJob = scope.launch {
            performSearch(query, persist = true)
            loadTagShortcuts()
        }
    }

    private suspend fun performSearch(rawQuery: String, persist: Boolean) {
        val query = rawQuery.trim()
        if (persist) {
            runCatching { queryStore.writeLastQuery(rawQuery) }
        }
        if (query.isEmpty()) {
            _uiState.update {
                it.copy(
                    committedQuery = "",
                    isSearching = false,
                    allResults = emptyList(),
                    visibleResults = emptyList(),
                    errorMessage = null
                )
            }
            return
        }

        _uiState.update { it.copy(isSearching = true, errorMessage = null) }
        runCatching { vaultEngine.searchAll(query) }
            .onSuccess { results ->
                _uiState.update { state ->
                    state.copy(
                        committedQuery = query,
                        isSearching = false,
                        allResults = results,
                        visibleResults = filterResults(results, state.selectedFilter),
                        errorMessage = null
                    )
                }
            }
            .onFailure {
                _uiState.update { state ->
                    state.copy(
                        committedQuery = query,
                        isSearching = false,
                        allResults = emptyList(),
                        visibleResults = emptyList(),
                        errorMessage = "搜索暂时不可用，请重试"
                    )
                }
            }
    }

    private suspend fun loadTagShortcuts() {
        runCatching { vaultEngine.getTagOverview() }
            .onSuccess { tags ->
                _uiState.update { it.copy(tagShortcuts = tags.take(MAX_TAG_SHORTCUTS)) }
            }
    }

    private fun filterResults(
        results: List<SearchResultItem>,
        filter: SearchTypeFilter
    ): List<SearchResultItem> {
        val entityType = filter.entityType ?: return results
        return results.filter { it.type == entityType }
    }

    override fun onCleared() {
        searchJob?.cancel()
        scope.cancel()
        super.onCleared()
    }

    private companion object {
        const val MAX_TAG_SHORTCUTS = 8
    }
}
