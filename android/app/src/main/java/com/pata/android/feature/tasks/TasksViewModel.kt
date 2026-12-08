package com.pata.android.feature.tasks

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pata.android.core.contract.VaultEngine
import com.pata.android.core.model.QuickTaskParser
import com.pata.android.core.model.Task
import com.pata.android.core.model.TaskStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate

enum class TaskListStatusFilter(val label: String) {
    ALL("全部"),
    TODO("待办"),
    DONE("已完成")
}

enum class TaskDueFilter(val label: String) {
    ALL("全部到期"),
    TODAY("今日到期"),
    OVERDUE("已逾期"),
    NO_DUE("无到期日")
}

data class TasksUiState(
    val allTasks: List<Task> = emptyList(),
    val visibleTasks: List<Task> = emptyList(),
    val statusFilter: TaskListStatusFilter = TaskListStatusFilter.ALL,
    val dueFilter: TaskDueFilter = TaskDueFilter.ALL,
    val selectedTag: String? = null,
    val availableTags: List<String> = emptyList(),
    val todayPlanTaskIds: Set<String> = emptySet(),
    val isLoading: Boolean = true,
    val isWriting: Boolean = false,
    val errorMessage: String? = null,
    val noticeMessage: String? = null
)

class TasksViewModel(
    private val vaultEngine: VaultEngine,
    private val todayProvider: () -> LocalDate = { LocalDate.now() }
) : ViewModel() {
    private val _uiState = MutableStateFlow(TasksUiState())
    val uiState: StateFlow<TasksUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            vaultEngine.tasks.collect { tasks ->
                _uiState.update { it.copy(allTasks = tasks, isLoading = false) }
                refreshTodayPlan()
                recomputeVisibleTasks()
            }
        }
    }

    suspend fun refresh() {
        refreshTodayPlan()
        recomputeVisibleTasks()
        _uiState.update { it.copy(isLoading = false) }
    }

    private suspend fun refreshTodayPlan() {
        try {
            val ids = vaultEngine.getDayPlan(todayProvider()).taskIds.toSet()
            _uiState.update { it.copy(todayPlanTaskIds = ids) }
        } catch (throwable: Throwable) {
            _uiState.update { it.copy(errorMessage = vaultErrorMessage(throwable)) }
        }
    }

    fun setStatusFilter(filter: TaskListStatusFilter) {
        _uiState.update { it.copy(statusFilter = filter) }
        recomputeVisibleTasks()
    }

    fun setDueFilter(filter: TaskDueFilter) {
        _uiState.update { it.copy(dueFilter = filter) }
        recomputeVisibleTasks()
    }

    fun setSelectedTag(tag: String?) {
        _uiState.update { it.copy(selectedTag = tag) }
        recomputeVisibleTasks()
    }

    fun clearMessages() {
        _uiState.update { it.copy(errorMessage = null, noticeMessage = null) }
    }

    suspend fun createQuickTask(rawInput: String): Boolean {
        val parsed = QuickTaskParser.parse(rawInput)
        if (parsed.title.isBlank() || consistsOnlyOfQuickTagTokens(rawInput)) return fail("先填写任务名称")
        return writeOperation {
            val result = vaultOperation {
                vaultEngine.createTask(title = parsed.title, tags = parsed.tags)
            }
            if (!result.isSuccess) return@writeOperation fail(result.message)
            recomputeVisibleTasks()
            true
        }
    }

    suspend fun toggleTaskCompletion(taskId: String): Boolean {
        val task = vaultEngine.getTask(taskId) ?: return fail("任务不存在或已被删除")
        val next = if (task.status == TaskStatus.DONE) TaskStatus.TODO else TaskStatus.DONE
        return writeOperation {
            val result = vaultOperation { vaultEngine.setTaskStatus(taskId, next) }
            if (!result.isSuccess) return@writeOperation fail(result.message)
            recomputeVisibleTasks()
            true
        }
    }

    suspend fun toggleTaskInToday(taskId: String): Boolean {
        return writeOperation {
            val today = todayProvider()
            val currentIds = vaultEngine.getDayPlan(today).taskIds
            val nextIds = if (currentIds.contains(taskId)) {
                currentIds.filterNot { it == taskId }
            } else {
                currentIds + taskId
            }
            val result = vaultOperation { vaultEngine.updateDayPlanTaskIds(today, nextIds) }
            if (!result.isSuccess) return@writeOperation fail(result.message)
            refreshTodayPlan()
            true
        }
    }

    private fun recomputeVisibleTasks() {
        val state = _uiState.value
        val today = todayProvider()
        val sourceTasks = vaultEngine.tasks.value
        val filtered = sourceTasks.filter { task ->
            val statusMatches = when (state.statusFilter) {
                TaskListStatusFilter.ALL -> true
                TaskListStatusFilter.TODO -> task.status == TaskStatus.TODO
                TaskListStatusFilter.DONE -> task.status == TaskStatus.DONE
            }
            val tagMatches = state.selectedTag?.let { selected ->
                task.tags.any { it.equals(selected, ignoreCase = true) }
            } ?: true
            val dueMatches = when (state.dueFilter) {
                TaskDueFilter.ALL -> true
                TaskDueFilter.TODAY -> task.due == today
                TaskDueFilter.OVERDUE -> task.due != null && task.due < today && task.status != TaskStatus.DONE
                TaskDueFilter.NO_DUE -> task.due == null
            }
            statusMatches && tagMatches && dueMatches
        }
        val tags = sourceTasks
            .flatMap { it.tags }
            .distinctBy { it.lowercase() }
            .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it })
        _uiState.update {
            it.copy(
                allTasks = sourceTasks,
                visibleTasks = filtered,
                availableTags = tags
            )
        }
    }

    private suspend fun writeOperation(block: suspend () -> Boolean): Boolean {
        if (_uiState.value.isWriting) return false
        _uiState.update { it.copy(isWriting = true, errorMessage = null, noticeMessage = null) }
        return try {
            block()
        } catch (throwable: Throwable) {
            fail(vaultErrorMessage(throwable))
        } finally {
            _uiState.update { it.copy(isWriting = false) }
        }
    }

    private fun fail(message: String?): Boolean {
        _uiState.update { it.copy(errorMessage = message ?: "操作失败，请稍后重试") }
        return false
    }
}
