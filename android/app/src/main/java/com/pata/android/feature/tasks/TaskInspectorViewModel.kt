package com.pata.android.feature.tasks

import androidx.lifecycle.ViewModel
import com.pata.android.core.contract.VaultEngine
import com.pata.android.core.model.Activity
import com.pata.android.core.model.EntityType
import com.pata.android.core.model.LinkCandidate
import com.pata.android.core.model.StatusEventAction
import com.pata.android.core.model.Task
import com.pata.android.core.model.TaskStatus
import com.pata.android.core.model.TimelineItem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.ByteArrayInputStream
import java.time.LocalDate
import java.time.format.DateTimeParseException


private data class TaskDraftSnapshot(
    val title: String,
    val description: String,
    val noteRefs: Map<String, String>,
    val due: String,
    val tags: List<String>,
    val noteIds: List<String>
)

data class TaskInspectorUiState(
    val isLoading: Boolean = true,
    val task: Task? = null,
    val taskMissing: Boolean = false,
    val titleDraft: String = "",
    val descriptionDraft: String = "",
    val descriptionNoteRefsDraft: Map<String, String> = emptyMap(),
    val dueDraft: String = "",
    val tagsDraft: List<String> = emptyList(),
    val noteIdsDraft: List<String> = emptyList(),
    val isDirty: Boolean = false,
    val isSaving: Boolean = false,
    val isWriting: Boolean = false,
    val inToday: Boolean = false,
    val timeline: List<TimelineItem> = emptyList(),
    val conflictError: String? = null,
    val errorMessage: String? = null,
    val noticeMessage: String? = null,
    val deleted: Boolean = false,
    val failedPlanCleanups: Map<LocalDate, String> = emptyMap()
)

class TaskInspectorViewModel(
    private val taskId: String,
    private val vaultEngine: VaultEngine,
    private val todayProvider: () -> LocalDate = { LocalDate.now() }
) : ViewModel() {
    private val _uiState = MutableStateFlow(TaskInspectorUiState())
    val uiState: StateFlow<TaskInspectorUiState> = _uiState.asStateFlow()

    private val saveMutex = Mutex()
    private var draftsInitialized = false

    suspend fun loadTask() {
        _uiState.update { it.copy(isLoading = true, errorMessage = null, conflictError = null) }
        val task = try {
            vaultEngine.getTask(taskId)
        } catch (throwable: Throwable) {
            _uiState.update {
                it.copy(isLoading = false, errorMessage = vaultErrorMessage(throwable))
            }
            return
        }
        if (task == null) {
            _uiState.update { it.copy(isLoading = false, task = null, taskMissing = true) }
        } else {
            adoptTask(task, resetDrafts = true)
            _uiState.update { it.copy(isLoading = false, taskMissing = false) }
        }
        refreshTodayMembership()
    }

    fun clearMessages() {
        _uiState.update { it.copy(errorMessage = null, noticeMessage = null) }
    }

    fun updateTitleDraft(value: String) = markDirty { it.copy(titleDraft = value) }

    fun updateDescriptionDraft(value: String, noteRefs: Map<String, String>? = null) = markDirty {
        val refs = pruneNoteRefs(value, noteRefs ?: it.descriptionNoteRefsDraft)
        it.copy(descriptionDraft = value, descriptionNoteRefsDraft = refs)
    }

    fun updateDueDraft(value: String) = markDirty { it.copy(dueDraft = value.trim()) }

    fun clearDueDraft() = updateDueDraft("")

    fun addTag(rawTag: String) {
        val cleaned = rawTag.trim().removePrefix("#").trim()
        if (cleaned.isEmpty() || cleaned.any { it.isWhitespace() } || cleaned.contains('#')) {
            _uiState.update { it.copy(errorMessage = "标签不能包含空白或 #") }
            return
        }
        markDirty {
            if (it.tagsDraft.any { tag -> tag.equals(cleaned, ignoreCase = true) }) {
                it
            } else {
                it.copy(tagsDraft = it.tagsDraft + cleaned)
            }
        }
    }

    fun removeTag(tag: String) = markDirty {
        it.copy(tagsDraft = it.tagsDraft.filterNot { item -> item.equals(tag, ignoreCase = true) })
    }

    fun linkNote(noteId: String) = markDirty {
        if (it.noteIdsDraft.contains(noteId)) it else it.copy(noteIdsDraft = it.noteIdsDraft + noteId)
    }

    fun unlinkNote(noteId: String) = markDirty {
        it.copy(noteIdsDraft = it.noteIdsDraft.filterNot { id -> id == noteId })
    }

    private fun markDirty(transform: (TaskInspectorUiState) -> TaskInspectorUiState) {
        _uiState.update {
            transform(it).copy(isDirty = true, errorMessage = null)
        }
    }

    suspend fun saveTask(): Boolean {
        return saveMutex.withLock {
            val initialState = _uiState.value
            if (initialState.deleted || initialState.taskMissing) return@withLock false
            if (!initialState.isDirty && draftsInitialized) return@withLock true

            val title = initialState.titleDraft.trim()
            if (title.isEmpty()) {
                setError("任务标题不能为空")
                return@withLock false
            }
            val due = try {
                initialState.dueDraft.takeIf { it.isNotBlank() }?.let { LocalDate.parse(it) }
            } catch (_: DateTimeParseException) {
                setError("截止日期需为 YYYY-MM-DD")
                return@withLock false
            }
            val refs = pruneNoteRefs(initialState.descriptionDraft, initialState.descriptionNoteRefsDraft)
            val submittedSnapshot = TaskDraftSnapshot(
                title = title,
                description = initialState.descriptionDraft,
                noteRefs = refs,
                due = initialState.dueDraft,
                tags = initialState.tagsDraft,
                noteIds = initialState.noteIdsDraft
            )

            _uiState.update { it.copy(isSaving = true, errorMessage = null, conflictError = null) }
            val result = vaultOperation {
                vaultEngine.updateTask(
                    taskId = taskId,
                    title = title,
                    description = initialState.descriptionDraft,
                    due = due,
                    tags = initialState.tagsDraft,
                    noteIds = initialState.noteIdsDraft,
                    noteRefs = refs
                )
            }
            val continuedEditingState = _uiState.value
            _uiState.update { it.copy(isSaving = false) }
            val saved = result.value
            if (result.isSuccess && saved != null) {
                adoptTaskPreservingContinuedEdits(
                    saved = saved,
                    submitted = submittedSnapshot,
                    continued = continuedEditingState
                )
                true
            } else {
                if (result.isConflict) {
                    _uiState.update {
                        it.copy(conflictError = result.message, isDirty = true)
                    }
                } else {
                    setError(result.message)
                }
                false
            }
        }
    }

    private fun adoptTaskPreservingContinuedEdits(
        saved: Task,
        submitted: TaskDraftSnapshot,
        continued: TaskInspectorUiState
    ) {
        val continuedSnapshot = TaskDraftSnapshot(
            title = continued.titleDraft.trim(),
            description = continued.descriptionDraft,
            noteRefs = continued.descriptionNoteRefsDraft,
            due = continued.dueDraft,
            tags = continued.tagsDraft,
            noteIds = continued.noteIdsDraft
        )
        val mergedTitle = if (continuedSnapshot.title != submitted.title) continued.titleDraft else saved.title
        val mergedDescription = if (continuedSnapshot.description != submitted.description) continued.descriptionDraft else saved.description
        val mergedRefs = if (continuedSnapshot.noteRefs != submitted.noteRefs) continued.descriptionNoteRefsDraft else saved.noteRefs
        val mergedDue = if (continuedSnapshot.due != submitted.due) continued.dueDraft else saved.due?.toString().orEmpty()
        val mergedTags = if (continuedSnapshot.tags != submitted.tags) continued.tagsDraft else saved.tags
        val mergedNoteIds = if (continuedSnapshot.noteIds != submitted.noteIds) continued.noteIdsDraft else saved.noteIds

        val hasContinuedEdits = mergedTitle.trim() != saved.title ||
            mergedDescription != saved.description ||
            mergedRefs != saved.noteRefs ||
            mergedDue != saved.due?.toString().orEmpty() ||
            mergedTags != saved.tags ||
            mergedNoteIds != saved.noteIds

        adoptTask(saved, resetDrafts = true)
        if (hasContinuedEdits) {
            _uiState.update {
                it.copy(
                    titleDraft = mergedTitle,
                    descriptionDraft = mergedDescription,
                    descriptionNoteRefsDraft = mergedRefs,
                    dueDraft = mergedDue,
                    tagsDraft = mergedTags,
                    noteIdsDraft = mergedNoteIds,
                    isDirty = true,
                    noticeMessage = null
                )
            }
        } else {
            _uiState.update { it.copy(isDirty = false, noticeMessage = "已保存") }
        }
    }

    /** 冲突后明确放弃本地草稿并重新加载磁盘版本。 */
    suspend fun reloadAfterConflict() {
        draftsInitialized = false
        _uiState.update { it.copy(conflictError = null, isDirty = false) }
        loadTask()
    }

    suspend fun toggleStatus(): Boolean {
        val task = _uiState.value.task ?: return fail("任务不存在或已被删除")
        val next = if (task.status == TaskStatus.DONE) TaskStatus.TODO else TaskStatus.DONE
        return writeOperation {
            val result = vaultOperation { vaultEngine.setTaskStatus(taskId, next) }
            val updated = result.value
            if (!result.isSuccess || updated == null) return@writeOperation fail(result.message)
            adoptTask(updated, resetDrafts = false)
            true
        }
    }

    suspend fun toggleTodayMembership(): Boolean {
        return writeOperation {
            val today = todayProvider()
            val ids = vaultEngine.getDayPlan(today).taskIds
            val nextIds = if (ids.contains(taskId)) ids.filterNot { it == taskId } else ids + taskId
            val result = vaultOperation { vaultEngine.updateDayPlanTaskIds(today, nextIds) }
            if (!result.isSuccess) return@writeOperation fail(result.message)
            refreshTodayMembership()
            true
        }
    }

    suspend fun importAttachment(fileName: String, bytes: ByteArray): Boolean {
        if (fileName.isBlank()) return fail("无法读取附件文件名")
        return writeOperation {
            val imported = vaultOperation {
                vaultEngine.importFile(fileName, ByteArrayInputStream(bytes))
            }
            val file = imported.value
            if (!imported.isSuccess || file == null) return@writeOperation fail(imported.message)
            val linkResult = vaultOperation {
                vaultEngine.buildRelativeFileMarkdownLink(
                    hostType = EntityType.TASK,
                    hostId = taskId,
                    fileResource = file
                )
            }
            val markdownLink = linkResult.value
            if (!linkResult.isSuccess || markdownLink.isNullOrBlank()) {
                return@writeOperation fail(linkResult.message)
            }
            markDirty {
                val current = it.descriptionDraft
                val separator = when {
                    current.isBlank() -> ""
                    current.endsWith("\n\n") -> ""
                    current.endsWith("\n") -> "\n"
                    else -> "\n\n"
                }
                it.copy(descriptionDraft = current + separator + markdownLink)
            }
            true
        }
    }

    suspend fun submitTaskActivity(rawInput: String, noteRefs: Map<String, String>): Boolean {
        val parsed = parseActivityComposerInput(rawInput)
        if (parsed.body.isBlank()) return fail("记录内容不能为空")
        val refs = pruneNoteRefs(parsed.body, noteRefs)
        return writeOperation {
            val result = vaultOperation {
                vaultEngine.appendTaskActivity(
                    taskId = taskId,
                    body = parsed.body,
                    tags = parsed.tags,
                    noteRefs = refs
                )
            }
            if (!result.isSuccess) return@writeOperation fail(result.message)
            refreshTaskPreservingDrafts()
            true
        }
    }

    suspend fun updateTaskActivity(activity: Activity, rawInput: String, noteRefs: Map<String, String>): Boolean {
        val parsed = parseActivityComposerInput(rawInput)
        if (parsed.body.isBlank()) return fail("记录内容不能为空")
        val refs = pruneNoteRefs(parsed.body, noteRefs)
        return writeOperation {
            val result = vaultOperation {
                vaultEngine.updateActivity(
                    activityId = activity.id,
                    body = parsed.body,
                    tags = parsed.tags,
                    noteRefs = refs
                )
            }
            if (!result.isSuccess) return@writeOperation fail(result.message)
            refreshTaskPreservingDrafts()
            true
        }
    }

    suspend fun deleteActivity(activityId: String): Boolean {
        return writeOperation {
            val result = vaultOperation { vaultEngine.deleteActivity(activityId) }
            if (!result.isSuccess) return@writeOperation fail(result.message)
            refreshTaskPreservingDrafts()
            true
        }
    }

    suspend fun deleteTask(): Boolean {
        return writeOperation {
            val result = vaultOperation { vaultEngine.deleteTask(taskId) }
            val deleted = result.value
            if (!result.isSuccess || deleted == null) return@writeOperation fail(result.message)
            _uiState.update {
                it.copy(
                    task = null,
                    taskMissing = true,
                    deleted = true,
                    failedPlanCleanups = deleted.failedPlanCleanups,
                    noticeMessage = if (deleted.failedPlanCleanups.isEmpty()) "任务已删除" else null,
                    errorMessage = if (deleted.failedPlanCleanups.isNotEmpty()) {
                        "任务已删除，但 ${deleted.failedPlanCleanups.size} 个日期的计划引用尚未清理。可重试清理。"
                    } else {
                        null
                    }
                )
            }
            true
        }
    }

    suspend fun retryFailedPlanCleanup(): Boolean {
        return writeOperation {
            val result = vaultOperation { vaultEngine.repairDanglingDayPlanRefs() }
            if (!result.isSuccess) return@writeOperation fail(result.message)
            _uiState.update {
                it.copy(
                    failedPlanCleanups = emptyMap(),
                    errorMessage = null,
                    noticeMessage = "残留计划引用已清理"
                )
            }
            true
        }
    }

    suspend fun resolveWikiRef(name: String, noteRefs: Map<String, String>) = try {
        vaultEngine.resolveNoteRef(name, noteRefs)
    } catch (_: Throwable) {
        null
    }

    suspend fun queryLinkCandidates(query: String): List<LinkCandidate> = try {
        vaultEngine.queryLinkCandidates(query)
    } catch (_: Throwable) {
        emptyList()
    }

    private suspend fun refreshTaskPreservingDrafts() {
        val latest = vaultEngine.getTask(taskId)
        if (latest != null) {
            adoptTask(latest, resetDrafts = false)
        }
    }

    private suspend fun refreshTodayMembership() {
        try {
            val inToday = vaultEngine.getDayPlan(todayProvider()).taskIds.contains(taskId)
            _uiState.update { it.copy(inToday = inToday) }
        } catch (_: Throwable) {
            // 今日计划成员徽标不阻断任务详情主流程
        }
    }

    private fun adoptTask(task: Task, resetDrafts: Boolean) {
        val shouldSyncDrafts = resetDrafts || !draftsInitialized || !_uiState.value.isDirty
        _uiState.update { state ->
            val synced = if (shouldSyncDrafts) {
                state.copy(
                    titleDraft = task.title,
                    descriptionDraft = task.description,
                    descriptionNoteRefsDraft = task.noteRefs,
                    dueDraft = task.due?.toString().orEmpty(),
                    tagsDraft = task.tags,
                    noteIdsDraft = task.noteIds,
                    isDirty = false
                )
            } else {
                state
            }
            synced.copy(
                task = task,
                taskMissing = false,
                timeline = buildTaskTimeline(task)
            )
        }
        draftsInitialized = true
    }

    private fun buildTaskTimeline(task: Task): List<TimelineItem> {
        val items = mutableListOf<TimelineItem>()
        items.add(
            TimelineItem.TaskCreated(
                id = "created-${task.id}",
                taskId = task.id,
                taskTitle = task.title,
                at = task.createdAt,
                by = task.createdBy
            )
        )
        val events = task.statusEvents.toMutableList()
        if (task.status == TaskStatus.DONE) {
            val completedAt = task.completedAt
            if (completedAt != null && events.none { it.action == StatusEventAction.COMPLETED && it.at == completedAt }) {
                events.add(com.pata.android.core.model.StatusEvent(StatusEventAction.COMPLETED, completedAt))
            }
        }
        events.forEachIndexed { index, event ->
            items.add(
                TimelineItem.TaskStatusChanged(
                    id = "status-${task.id}-${index.toString().padStart(4, '0')}-${event.at.toEpochSecond()}",
                    taskId = task.id,
                    taskTitle = task.title,
                    action = event.action,
                    at = event.at,
                    by = event.by
                )
            )
        }
        task.activities.forEach { activity ->
            items.add(
                TimelineItem.TaskActivityItem(
                    id = activity.id,
                    taskId = task.id,
                    taskTitle = task.title,
                    activity = activity,
                    effectiveTags = (activity.tags + task.tags).distinctBy { it.lowercase() }
                )
            )
        }
        return items.sortedWith(
            compareBy<TimelineItem> { it.at }
                .thenBy {
                    when (it) {
                        is TimelineItem.TaskCreated -> 0
                        is TimelineItem.TaskStatusChanged -> 1
                        is TimelineItem.TaskActivityItem -> 2
                        is TimelineItem.DayActivityItem -> 3
                    }
                }
                .thenBy { it.id }
        )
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

    private fun setError(message: String?) {
        _uiState.update { it.copy(errorMessage = message ?: "操作失败，请稍后重试") }
    }

    private fun fail(message: String?): Boolean {
        setError(message)
        return false
    }
}
