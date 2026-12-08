package com.pata.android.feature.search

import androidx.lifecycle.ViewModel
import com.pata.android.core.contract.VaultEngine
import com.pata.android.core.model.TagAggregateResult
import com.pata.android.core.model.TagSummary
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class TagSortMode(val label: String) {
    COUNT("按数量"),
    NAME("按名称")
}

data class TagsUiState(
    val isLoadingTags: Boolean = true,
    val tags: List<TagSummary> = emptyList(),
    val sortMode: TagSortMode = TagSortMode.COUNT,
    val selectedTagName: String? = null,
    val isLoadingAggregate: Boolean = false,
    val aggregate: TagAggregateResult? = null,
    val errorMessage: String? = null
)

class TagsViewModel(
    private val vaultEngine: VaultEngine,
    initialTagName: String? = null,
    dispatcher: CoroutineDispatcher = Dispatchers.Default
) : ViewModel() {
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val _uiState = MutableStateFlow(TagsUiState())
    val uiState: StateFlow<TagsUiState> = _uiState.asStateFlow()

    init {
        scope.launch {
            loadTags()
            initialTagName?.takeIf { it.isNotBlank() }?.let { selectTag(it) }
        }
    }

    fun refresh() {
        scope.launch {
            loadTags()
            _uiState.value.selectedTagName?.let { selectTag(it) }
        }
    }

    fun setSortMode(sortMode: TagSortMode) {
        _uiState.update { state ->
            state.copy(
                sortMode = sortMode,
                tags = sortTags(state.tags, sortMode)
            )
        }
    }

    fun selectTag(tagName: String) {
        scope.launch {
            _uiState.update {
                it.copy(
                    selectedTagName = tagName,
                    isLoadingAggregate = true,
                    aggregate = null,
                    errorMessage = null
                )
            }
            runCatching { vaultEngine.listByTag(tagName) }
                .onSuccess { aggregate ->
                    _uiState.update {
                        it.copy(
                            isLoadingAggregate = false,
                            aggregate = aggregate,
                            errorMessage = null
                        )
                    }
                }
                .onFailure {
                    _uiState.update {
                        it.copy(
                            isLoadingAggregate = false,
                            aggregate = null,
                            errorMessage = "标签内容暂时不可用，请重试"
                        )
                    }
                }
        }
    }

    private suspend fun loadTags() {
        _uiState.update { it.copy(isLoadingTags = true, errorMessage = null) }
        runCatching { vaultEngine.getTagOverview() }
            .onSuccess { tags ->
                _uiState.update { state ->
                    state.copy(
                        isLoadingTags = false,
                        tags = sortTags(tags, state.sortMode),
                        errorMessage = null
                    )
                }
            }
            .onFailure {
                _uiState.update {
                    it.copy(
                        isLoadingTags = false,
                        tags = emptyList(),
                        errorMessage = "标签列表暂时不可用，请重试"
                    )
                }
            }
    }

    private fun sortTags(tags: List<TagSummary>, sortMode: TagSortMode): List<TagSummary> {
        return when (sortMode) {
            TagSortMode.COUNT -> tags.sortedWith(
                compareByDescending<TagSummary> { it.totalCount }
                    .thenBy { it.name.lowercase() }
            )
            TagSortMode.NAME -> tags.sortedBy { it.name.lowercase() }
        }
    }

    override fun onCleared() {
        scope.cancel()
        super.onCleared()
    }
}
