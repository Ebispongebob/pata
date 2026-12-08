package com.pata.android.feature.today

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pata.android.core.contract.VaultEngine
import com.pata.android.core.model.Activity
import com.pata.android.core.model.DayPlan
import com.pata.android.core.model.QuickTaskParser
import com.pata.android.core.model.Task
import com.pata.android.core.model.TaskStatus
import com.pata.android.core.model.TimelineItem
import com.pata.android.feature.tasks.parseActivityComposerInput
import com.pata.android.feature.tasks.consistsOnlyOfQuickTagTokens
import com.pata.android.feature.tasks.pruneNoteRefs
import com.pata.android.feature.tasks.vaultErrorMessage
import com.pata.android.feature.tasks.vaultOperation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.LocalDate

data class TodayUiState(
    val selectedDate: LocalDate = LocalDate.now(),
    val dayPlan: DayPlan = DayPlan(date = LocalDate.now()),
    val planTasks: List<Task> = emptyList(),
    val missingPlanTaskIds: List<String> = emptyList(),
    val allTasks: List<Task> = emptyList(),
    val timeline: List<TimelineItem> = emptyList(),
    val isLoading: Boolean = true,
    val isWriting: Boolean = false,
    val errorMessage: String? = null,
    val noticeMessage: String? = null,
    val pendingUnplannedTaskId: String? = null
) {
    val completedPlanCount: Int get() = planTasks.count { it.status == TaskStatus.DONE }
    val isToday: Boolean get() = selectedDate == LocalDate.now()
}

class TodayViewModel(
    private val vaultEngine: VaultEngine
) : ViewModel() {
    private val _uiState = MutableStateFlow(TodayUiState())
    val uiState: StateFlow<TodayUiState> = _uiState.asStateFlow()

    private val refreshMutex = Mutex()

    init {
        viewModelScope.launch {
            vaultEngine.tasks.collect { tasks ->
                _uiState.update { it.copy(allTasks = tasks) }
                refreshQuietly()
            }
        }
    }

    suspend fun loadDate(date: LocalDate) {
        _uiState.update {
            it.copy(
                selectedDate = date,
                dayPlan = DayPlan(date = date),
                planTasks = emptyList(),
                missingPlanTaskIds = emptyList(),
                timeline = emptyList(),
                isLoading = true,
                errorMessage = null,
                noticeMessage = null,
                pendingUnplannedTaskId = null
            )
        }
        refresh()
    }

    suspend fun refresh() {
        refreshMutex.withLock {
            val date = _uiState.value.selectedDate
            try {
                val plan = vaultEngine.getDayPlan(date)
                val tasksById = vaultEngine.tasks.value.associateBy { it.id }
                val orderedTasks = plan.taskIds.mapNotNull { tasksById[it] }
                val missing = plan.taskIds.filterNot { tasksById.containsKey(it) }
                val timeline = vaultEngine.getDayTimeline(date)
                _uiState.update {
                    it.copy(
                        dayPlan = plan,
                        planTasks = orderedTasks,
                        missingPlanTaskIds = missing,
                        allTasks = vaultEngine.tasks.value,
                        timeline = timeline,
                        isLoading = false
                    )
                }
            } catch (throwable: Throwable) {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        errorMessage = vaultErrorMessage(throwable)
                    )
                }
            }
        }
    }

    private suspend fun refreshQuietly() {
        if (!_uiState.value.isLoading) {
            refresh()
        }
    }

    fun clearMessages() {
        _uiState.update { it.copy(errorMessage = null, noticeMessage = null) }
    }

    suspend fun toggleTaskCompletion(taskId: String): Boolean {
        val task = vaultEngine.getTask(taskId) ?: return fail("任务不存在或已被删除")
        val next = if (task.status == TaskStatus.DONE) TaskStatus.TODO else TaskStatus.DONE
        return writeOperation {
            val result = vaultOperation { vaultEngine.setTaskStatus(taskId, next) }
            if (!result.isSuccess) return@writeOperation fail(result.message)
            refresh()
            true
        }
    }

    suspend fun movePlanTask(taskId: String, direction: Int): Boolean {
        if (direction == 0) return false
        val date = _uiState.value.selectedDate
        return writeOperation {
            val ids = vaultEngine.getDayPlan(date).taskIds.toMutableList()
            val index = ids.indexOf(taskId)
            val target = index + direction
            if (index < 0 || target !in ids.indices) return@writeOperation false
            ids.add(target, ids.removeAt(index))
            val result = vaultOperation { vaultEngine.updateDayPlanTaskIds(date, ids) }
            if (!result.isSuccess) {
                refresh()
                return@writeOperation fail(result.message)
            }
            refresh()
            true
        }
    }

    suspend fun removeTaskFromPlan(taskId: String): Boolean {
        val date = _uiState.value.selectedDate
        return writeOperation {
            val nextIds = vaultEngine.getDayPlan(date).taskIds.filterNot { it == taskId }
            val result = vaultOperation { vaultEngine.updateDayPlanTaskIds(date, nextIds) }
            if (!result.isSuccess) return@writeOperation fail(result.message)
            refresh()
            true
        }
    }

    suspend fun addExistingTaskToPlan(taskId: String): Boolean {
        val date = _uiState.value.selectedDate
        return writeOperation {
            val ids = vaultEngine.getDayPlan(date).taskIds
            if (ids.contains(taskId)) return@writeOperation true
            val result = vaultOperation { vaultEngine.updateDayPlanTaskIds(date, ids + taskId) }
            if (!result.isSuccess) return@writeOperation fail(result.message)
            refresh()
            true
        }
    }

    /**
     * 两阶段写入：先创建 Task，再追加到当前查看日期。第二步失败时保留同一 Task ID 供重试，绝不重复建任务。
     */
    suspend fun createTaskAndAddToPlan(rawInput: String): Boolean {
        val parsed = QuickTaskParser.parse(rawInput)
        if (parsed.title.isBlank() || consistsOnlyOfQuickTagTokens(rawInput)) {
            return fail("先填写任务名称")
        }
        val date = _uiState.value.selectedDate
        return writeOperation {
            val created = vaultOperation {
                vaultEngine.createTask(title = parsed.title, tags = parsed.tags)
            }
            val task = created.value
            if (!created.isSuccess || task == null) {
                return@writeOperation fail(created.message)
            }

            val latestIds = vaultEngine.getDayPlan(date).taskIds
            val planned = vaultOperation {
                vaultEngine.updateDayPlanTaskIds(date, latestIds + task.id)
            }
            if (!planned.isSuccess) {
                _uiState.update {
                    it.copy(
                        pendingUnplannedTaskId = task.id,
                        errorMessage = "任务「${task.title}」已创建，但尚未加入当日计划。可点击重试继续加入。"
                    )
                }
                refresh()
                return@writeOperation false
            }
            _uiState.update { it.copy(pendingUnplannedTaskId = null) }
            refresh()
            true
        }
    }

    suspend fun retryAddPendingTask(): Boolean {
        val pendingId = _uiState.value.pendingUnplannedTaskId ?: return false
        val date = _uiState.value.selectedDate
        return writeOperation {
            val latestIds = vaultEngine.getDayPlan(date).taskIds
            val result = vaultOperation {
                vaultEngine.updateDayPlanTaskIds(
                    date,
                    if (latestIds.contains(pendingId)) latestIds else latestIds + pendingId
                )
            }
            if (!result.isSuccess) return@writeOperation fail(result.message)
            _uiState.update { it.copy(pendingUnplannedTaskId = null, errorMessage = null) }
            refresh()
            true
        }
    }

    suspend fun submitDayActivity(rawInput: String, noteRefs: Map<String, String>): Boolean {
        val parsed = parseActivityComposerInput(rawInput)
        if (parsed.body.isBlank()) return fail("记录内容不能为空")
        val scopedRefs = pruneNoteRefs(parsed.body, noteRefs)
        val date = _uiState.value.selectedDate
        return writeOperation {
            val result = vaultOperation {
                vaultEngine.appendDayActivity(
                    date = date,
                    body = parsed.body,
                    tags = parsed.tags,
                    noteRefs = scopedRefs
                )
            }
            if (!result.isSuccess) return@writeOperation fail(result.message)
            refresh()
            true
        }
    }

    suspend fun updateActivity(activity: Activity, rawInput: String, noteRefs: Map<String, String>): Boolean {
        val parsed = parseActivityComposerInput(rawInput)
        if (parsed.body.isBlank()) return fail("记录内容不能为空")
        val scopedRefs = pruneNoteRefs(parsed.body, noteRefs)
        return writeOperation {
            val result = vaultOperation {
                vaultEngine.updateActivity(
                    activityId = activity.id,
                    body = parsed.body,
                    tags = parsed.tags,
                    noteRefs = scopedRefs
                )
            }
            if (!result.isSuccess) return@writeOperation fail(result.message)
            refresh()
            true
        }
    }

    suspend fun deleteActivity(activityId: String): Boolean {
        return writeOperation {
            val result = vaultOperation { vaultEngine.deleteActivity(activityId) }
            if (!result.isSuccess) return@writeOperation fail(result.message)
            refresh()
            true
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
