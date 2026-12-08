package com.pata.android.core.contract

import com.pata.android.core.model.Activity
import com.pata.android.core.model.AppSettings
import com.pata.android.core.model.AsrTaskState
import com.pata.android.core.model.AsrTaskStatus
import com.pata.android.core.model.AudioPlaybackState
import com.pata.android.core.model.DayPlan
import com.pata.android.core.model.DeleteTaskResult
import com.pata.android.core.model.EntityType
import com.pata.android.core.model.FileResource
import com.pata.android.core.model.LinkCandidate
import com.pata.android.core.model.LinkSource
import com.pata.android.core.model.Note
import com.pata.android.core.model.SearchResultItem
import com.pata.android.core.model.StatusEvent
import com.pata.android.core.model.StatusEventAction
import com.pata.android.core.model.TagAggregateResult
import com.pata.android.core.model.TagSummary
import com.pata.android.core.model.Task
import com.pata.android.core.model.TaskStatus
import com.pata.android.core.model.ThemeMode
import com.pata.android.core.model.TimelineItem
import com.pata.android.core.model.VaultException
import com.pata.android.core.model.VaultHealth
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.InputStream
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.UUID

/**
 * 内存 Fake/Stub 实现：用于骨架启动验证、UI 预览及 Feature 模块独立单测。
 * 真实文件系统与网络实现由 `com.pata.android.core.engine` 替换注入。
 */
class FakeVaultEngine(seedSampleData: Boolean = true) : VaultEngine {
    private val _health = MutableStateFlow(
        VaultHealth(vaultPath = "memory://demo-vault", isConfigured = true)
    )
    override val health: StateFlow<VaultHealth> = _health.asStateFlow()

    private val taskMap = linkedMapOf<String, Task>()
    private val noteMap = linkedMapOf<String, Note>()
    private val dayPlanMap = linkedMapOf<LocalDate, DayPlan>()
    private val notebookSet = linkedSetOf<String>()
    private val fileMap = linkedMapOf<String, FileResource>()

    private val _tasks = MutableStateFlow<List<Task>>(emptyList())
    override val tasks: StateFlow<List<Task>> = _tasks.asStateFlow()

    private val _notes = MutableStateFlow<List<Note>>(emptyList())
    override val notes: StateFlow<List<Note>> = _notes.asStateFlow()

    private val _notebooks = MutableStateFlow<List<String>>(emptyList())
    override val notebooks: StateFlow<List<String>> = _notebooks.asStateFlow()

    private val _files = MutableStateFlow<List<FileResource>>(emptyList())
    override val files: StateFlow<List<FileResource>> = _files.asStateFlow()

    init {
        if (seedSampleData) {
            seed()
        }
    }

    private fun seed() {
        val now = OffsetDateTime.now()
        val today = LocalDate.now()

        val note1 = Note(
            id = "n-01demo00000000000000000001",
            draft = false,
            title = "Pata Android 架构设计",
            tags = listOf("Pata", "Android"),
            notebook = "工作",
            createdAt = now.minusHours(3),
            updatedAt = now.minusHours(1),
            body = "纯原生 Kotlin + Jetpack Compose 实现，与 macOS Vault 100% 互通。"
        )
        val draft1 = Note(
            id = "n-01demo00000000000000000002",
            draft = true,
            title = "",
            tags = emptyList(),
            createdAt = now.minusMinutes(40),
            updatedAt = now.minusMinutes(15),
            body = "草稿：随手记下语音转写时间戳跳转的交互细节，稍后再转为正式笔记。"
        )
        noteMap[note1.id] = note1
        noteMap[draft1.id] = draft1
        notebookSet.add("工作")

        val task1 = Task(
            id = "t-01demo00000000000000000001",
            title = "完成 Android 工程骨架与契约设计",
            description = "对齐 schema.md，参考 [[Pata Android 架构设计]]。",
            status = TaskStatus.TODO,
            tags = listOf("Pata"),
            noteRefs = mapOf("Pata Android 架构设计" to note1.id),
            createdAt = now.minusHours(2),
            updatedAt = now.minusMinutes(30),
            activities = listOf(
                Activity(
                    id = "a-01demo00000000000000000001",
                    at = now.minusMinutes(30),
                    tags = listOf("设计"),
                    noteRefs = mapOf("Pata Android 架构设计" to note1.id),
                    body = "已确认 3 个主导航与全局 Task Inspector Sheet 交互，详见 [[Pata Android 架构设计]]。",
                    taskId = "t-01demo00000000000000000001"
                )
            )
        )
        taskMap[task1.id] = task1

        dayPlanMap[today] = DayPlan(
            date = today,
            taskIds = listOf(task1.id),
            activities = listOf(
                Activity(
                    id = "a-01demo00000000000000000002",
                    at = now.minusMinutes(10),
                    tags = listOf("随记"),
                    body = "独立 Today Activity：确认 Vault 目录仅扫描 tasks/、notes/、plans/、files/。"
                )
            )
        )

        publishState()
    }

    private fun publishState() {
        _tasks.value = taskMap.values.sortedWith(
            compareByDescending<Task> { it.createdAt }.thenBy { it.id }
        )
        _notes.value = noteMap.values.sortedWith(
            compareByDescending<Note> { it.updatedAt }
                .thenByDescending { it.createdAt }
                .thenBy { it.id }
        )
        _notebooks.value = notebookSet.toList()
        _files.value = fileMap.values.sortedBy { it.path }
    }

    private fun nextId(prefix: String): String {
        val raw = UUID.randomUUID().toString().replace("-", "").lowercase().take(26)
        return "$prefix-$raw"
    }

    override suspend fun openVault(vaultPath: String): Result<VaultHealth> {
        val health = VaultHealth(vaultPath = vaultPath, isConfigured = vaultPath.isNotBlank())
        _health.value = health
        return Result.success(health)
    }

    override suspend fun rescan(): Result<VaultHealth> = Result.success(_health.value)

    override suspend fun repairDanglingDayPlanRefs(): Result<Int> {
        var cleaned = 0
        dayPlanMap.entries.forEach { (date, plan) ->
            val valid = plan.taskIds.filter { taskMap.containsKey(it) }
            cleaned += (plan.taskIds.size - valid.size)
            dayPlanMap[date] = plan.copy(taskIds = valid)
        }
        return Result.success(cleaned)
    }

    override suspend fun getTask(taskId: String): Task? = taskMap[taskId]

    override suspend fun createTask(
        title: String,
        description: String,
        due: LocalDate?,
        tags: List<String>,
        noteIds: List<String>,
        noteRefs: Map<String, String>,
        planDate: LocalDate?
    ): Result<Task> {
        val trimmedTitle = title.trim()
        if (trimmedTitle.isEmpty()) {
            return Result.failure(VaultException.ValidationError("title", "任务标题不能为空"))
        }
        val now = OffsetDateTime.now()
        val task = Task(
            id = nextId("t"),
            title = trimmedTitle,
            description = description,
            status = TaskStatus.TODO,
            due = due,
            tags = tags.filter { it.isNotBlank() && !it.contains("#") },
            noteIds = noteIds,
            noteRefs = noteRefs,
            createdAt = now,
            updatedAt = now
        )
        taskMap[task.id] = task
        if (planDate != null) {
            val plan = dayPlanMap[planDate] ?: DayPlan(date = planDate)
            if (!plan.taskIds.contains(task.id)) {
                dayPlanMap[planDate] = plan.copy(taskIds = plan.taskIds + task.id)
            }
        }
        publishState()
        return Result.success(task)
    }

    override suspend fun updateTask(
        taskId: String,
        title: String,
        description: String,
        due: LocalDate?,
        tags: List<String>,
        noteIds: List<String>,
        noteRefs: Map<String, String>
    ): Result<Task> {
        val existing = taskMap[taskId]
            ?: return Result.failure(VaultException.EntityNotFound(EntityType.TASK, taskId))
        val trimmedTitle = title.trim()
        if (trimmedTitle.isEmpty()) {
            return Result.failure(VaultException.ValidationError("title", "任务标题不能为空"))
        }
        val updated = existing.copy(
            title = trimmedTitle,
            description = description,
            due = due,
            tags = tags.filter { it.isNotBlank() && !it.contains("#") },
            noteIds = noteIds,
            noteRefs = noteRefs,
            updatedAt = OffsetDateTime.now()
        )
        taskMap[taskId] = updated
        publishState()
        return Result.success(updated)
    }

    override suspend fun setTaskStatus(taskId: String, status: TaskStatus): Result<Task> {
        val existing = taskMap[taskId]
            ?: return Result.failure(VaultException.EntityNotFound(EntityType.TASK, taskId))
        if (existing.status == status) {
            return Result.success(existing)
        }
        val now = OffsetDateTime.now()
        val action = if (status == TaskStatus.DONE) StatusEventAction.COMPLETED else StatusEventAction.REOPENED
        val updated = existing.copy(
            status = status,
            completedAt = if (status == TaskStatus.DONE) now else null,
            updatedAt = now,
            statusEvents = existing.statusEvents + StatusEvent(action = action, at = now)
        )
        taskMap[taskId] = updated
        publishState()
        return Result.success(updated)
    }

    override suspend fun deleteTask(taskId: String): Result<DeleteTaskResult> {
        taskMap.remove(taskId)
            ?: return Result.failure(VaultException.EntityNotFound(EntityType.TASK, taskId))
        val cleanedDates = mutableListOf<LocalDate>()
        dayPlanMap.entries.forEach { (date, plan) ->
            if (plan.taskIds.contains(taskId)) {
                dayPlanMap[date] = plan.copy(taskIds = plan.taskIds.filterNot { it == taskId })
                cleanedDates.add(date)
            }
        }
        publishState()
        return Result.success(DeleteTaskResult(deletedTaskId = taskId, cleanedPlanDates = cleanedDates))
    }

    override suspend fun getDayPlan(date: LocalDate): DayPlan {
        return dayPlanMap[date] ?: DayPlan(date = date)
    }

    override suspend fun updateDayPlanTaskIds(date: LocalDate, taskIds: List<String>): Result<DayPlan> {
        val existing = dayPlanMap[date] ?: DayPlan(date = date)
        val deduped = taskIds.distinct()
        val updated = existing.copy(taskIds = deduped)
        dayPlanMap[date] = updated
        return Result.success(updated)
    }

    override suspend fun getDayTimeline(date: LocalDate): List<TimelineItem> {
        val items = mutableListOf<TimelineItem>()
        taskMap.values.forEach { task ->
            if (task.createdAt.toLocalDate() == date) {
                items.add(
                    TimelineItem.TaskCreated(
                        id = "created-${task.id}",
                        taskId = task.id,
                        taskTitle = task.title,
                        at = task.createdAt,
                        by = task.createdBy
                    )
                )
            }
            task.statusEvents.forEachIndexed { idx, ev ->
                if (ev.at.toLocalDate() == date) {
                    items.add(
                        TimelineItem.TaskStatusChanged(
                            id = "status-${task.id}-$idx",
                            taskId = task.id,
                            taskTitle = task.title,
                            action = ev.action,
                            at = ev.at,
                            by = ev.by
                        )
                    )
                }
            }
            task.activities.forEach { act ->
                if (act.at.toLocalDate() == date) {
                    val effective = (act.tags + task.tags).distinctBy { it.lowercase() }
                    items.add(
                        TimelineItem.TaskActivityItem(
                            id = act.id,
                            taskId = task.id,
                            taskTitle = task.title,
                            activity = act,
                            effectiveTags = effective
                        )
                    )
                }
            }
        }
        dayPlanMap.values.forEach { plan ->
            plan.activities.forEach { act ->
                if (act.at.toLocalDate() == date) {
                    items.add(
                        TimelineItem.DayActivityItem(
                            id = act.id,
                            date = plan.date,
                            activity = act
                        )
                    )
                }
            }
        }
        return items.sortedWith(compareByDescending<TimelineItem> { it.at }.thenBy { it.id })
    }

    override suspend fun appendTaskActivity(
        taskId: String,
        body: String,
        tags: List<String>,
        noteRefs: Map<String, String>
    ): Result<Activity> {
        val task = taskMap[taskId]
            ?: return Result.failure(VaultException.EntityNotFound(EntityType.TASK, taskId))
        val now = OffsetDateTime.now()
        val activity = Activity(
            id = nextId("a"),
            at = now,
            tags = tags,
            noteRefs = noteRefs,
            body = body,
            taskId = taskId
        )
        taskMap[taskId] = task.copy(
            activities = task.activities + activity,
            updatedAt = now
        )
        publishState()
        return Result.success(activity)
    }

    override suspend fun appendDayActivity(
        date: LocalDate,
        body: String,
        tags: List<String>,
        noteRefs: Map<String, String>
    ): Result<Activity> {
        val plan = dayPlanMap[date] ?: DayPlan(date = date)
        val now = OffsetDateTime.now()
        val eventTime = now.withYear(date.year).withMonth(date.monthValue).withDayOfMonth(date.dayOfMonth)
        val activity = Activity(
            id = nextId("a"),
            at = eventTime,
            tags = tags,
            noteRefs = noteRefs,
            body = body
        )
        dayPlanMap[date] = plan.copy(activities = plan.activities + activity)
        return Result.success(activity)
    }

    override suspend fun updateActivity(
        activityId: String,
        body: String,
        tags: List<String>,
        noteRefs: Map<String, String>
    ): Result<Activity> {
        taskMap.values.forEach { task ->
            val idx = task.activities.indexOfFirst { it.id == activityId }
            if (idx >= 0) {
                val updatedAct = task.activities[idx].copy(body = body, tags = tags, noteRefs = noteRefs)
                val updatedList = task.activities.toMutableList().apply { set(idx, updatedAct) }
                taskMap[task.id] = task.copy(activities = updatedList, updatedAt = OffsetDateTime.now())
                publishState()
                return Result.success(updatedAct)
            }
        }
        dayPlanMap.values.forEach { plan ->
            val idx = plan.activities.indexOfFirst { it.id == activityId }
            if (idx >= 0) {
                val updatedAct = plan.activities[idx].copy(body = body, tags = tags, noteRefs = noteRefs)
                val updatedList = plan.activities.toMutableList().apply { set(idx, updatedAct) }
                dayPlanMap[plan.date] = plan.copy(activities = updatedList)
                return Result.success(updatedAct)
            }
        }
        return Result.failure(VaultException.EntityNotFound(EntityType.ACTIVITY, activityId))
    }

    override suspend fun deleteActivity(activityId: String): Result<Unit> {
        taskMap.values.forEach { task ->
            if (task.activities.any { it.id == activityId }) {
                taskMap[task.id] = task.copy(
                    activities = task.activities.filterNot { it.id == activityId },
                    updatedAt = OffsetDateTime.now()
                )
                publishState()
                return Result.success(Unit)
            }
        }
        dayPlanMap.values.forEach { plan ->
            if (plan.activities.any { it.id == activityId }) {
                dayPlanMap[plan.date] = plan.copy(
                    activities = plan.activities.filterNot { it.id == activityId }
                )
                return Result.success(Unit)
            }
        }
        return Result.failure(VaultException.EntityNotFound(EntityType.ACTIVITY, activityId))
    }

    override suspend fun getNote(noteId: String): Note? = noteMap[noteId]

    override suspend fun createDraft(body: String): Result<Note> {
        val now = OffsetDateTime.now()
        val draft = Note(
            id = nextId("n"),
            draft = true,
            title = "",
            tags = emptyList(),
            createdAt = now,
            updatedAt = now,
            body = body
        )
        noteMap[draft.id] = draft
        publishState()
        return Result.success(draft)
    }

    override suspend fun createNote(
        title: String,
        body: String,
        tags: List<String>,
        notebook: String?
    ): Result<Note> {
        val trimmedTitle = title.trim()
        if (trimmedTitle.isEmpty()) {
            return Result.failure(VaultException.ValidationError("title", "正式笔记标题不能为空"))
        }
        val now = OffsetDateTime.now()
        val note = Note(
            id = nextId("n"),
            draft = false,
            title = trimmedTitle,
            tags = tags.filter { it.isNotBlank() && !it.contains("#") },
            notebook = notebook?.trim()?.ifEmpty { null },
            createdAt = now,
            updatedAt = now,
            body = body
        )
        note.notebook?.let { notebookSet.add(it) }
        noteMap[note.id] = note
        publishState()
        return Result.success(note)
    }

    override suspend fun createAudioTranscriptNote(
        title: String,
        audioVaultRelativePath: String,
        notebook: String?
    ): Result<Note> {
        val now = OffsetDateTime.now()
        val note = Note(
            id = nextId("n"),
            draft = false,
            title = title.trim().ifEmpty { "语音逐字稿" },
            tags = emptyList(),
            notebook = notebook?.trim()?.ifEmpty { null },
            audioFile = audioVaultRelativePath,
            audioTranscript = true,
            createdAt = now,
            updatedAt = now,
            body = ""
        )
        note.notebook?.let { notebookSet.add(it) }
        noteMap[note.id] = note
        publishState()
        return Result.success(note)
    }

    override suspend fun updateNote(
        noteId: String,
        title: String,
        body: String,
        tags: List<String>,
        notebook: String?
    ): Result<Note> {
        val existing = noteMap[noteId]
            ?: return Result.failure(VaultException.EntityNotFound(EntityType.NOTE, noteId))
        if (!existing.draft && title.trim().isEmpty()) {
            return Result.failure(VaultException.ValidationError("title", "正式笔记标题不能为空"))
        }
        val effectiveBody = if (existing.isReadOnlyTranscript) existing.body else body
        val updated = existing.copy(
            title = if (existing.draft) "" else title.trim(),
            body = effectiveBody,
            tags = if (existing.draft) emptyList() else tags.filter { it.isNotBlank() && !it.contains("#") },
            notebook = if (existing.draft) null else notebook?.trim()?.ifEmpty { null },
            updatedAt = OffsetDateTime.now()
        )
        noteMap[noteId] = updated
        publishState()
        return Result.success(updated)
    }

    override suspend fun writeTranscriptBody(noteId: String, transcriptBody: String): Result<Note> {
        val existing = noteMap[noteId]
            ?: return Result.failure(VaultException.EntityNotFound(EntityType.NOTE, noteId))
        val updated = existing.copy(
            body = transcriptBody,
            updatedAt = OffsetDateTime.now()
        )
        noteMap[noteId] = updated
        publishState()
        return Result.success(updated)
    }

    override suspend fun promoteDraftToNote(
        noteId: String,
        title: String,
        tags: List<String>,
        notebook: String?
    ): Result<Note> {
        val existing = noteMap[noteId]
            ?: return Result.failure(VaultException.EntityNotFound(EntityType.NOTE, noteId))
        val trimmedTitle = title.trim()
        if (trimmedTitle.isEmpty()) {
            return Result.failure(VaultException.ValidationError("title", "转为正式笔记需要非空标题"))
        }
        val updated = existing.copy(
            draft = false,
            title = trimmedTitle,
            tags = tags.filter { it.isNotBlank() && !it.contains("#") },
            notebook = notebook?.trim()?.ifEmpty { null },
            updatedAt = OffsetDateTime.now()
        )
        noteMap[noteId] = updated
        publishState()
        return Result.success(updated)
    }

    override suspend fun deleteNote(noteId: String): Result<Unit> {
        noteMap.remove(noteId)
            ?: return Result.failure(VaultException.EntityNotFound(EntityType.NOTE, noteId))
        publishState()
        return Result.success(Unit)
    }

    override suspend fun createNotebook(name: String): Result<List<String>> {
        val trimmed = name.trim()
        if (trimmed.isEmpty() || trimmed.length > 80 || trimmed.contains("/") || trimmed.contains("\\")) {
            return Result.failure(VaultException.ValidationError("notebook", "笔记本名称不合法"))
        }
        notebookSet.add(trimmed)
        publishState()
        return Result.success(_notebooks.value)
    }

    override suspend fun renameNotebook(oldName: String, newName: String): Result<List<String>> {
        val trimmed = newName.trim()
        if (trimmed.isEmpty() || trimmed.length > 80 || trimmed.contains("/") || trimmed.contains("\\")) {
            return Result.failure(VaultException.ValidationError("notebook", "笔记本名称不合法"))
        }
        notebookSet.remove(oldName)
        notebookSet.add(trimmed)
        noteMap.values.filter { it.notebook.equals(oldName, ignoreCase = true) }.forEach { note ->
            noteMap[note.id] = note.copy(notebook = trimmed)
        }
        publishState()
        return Result.success(_notebooks.value)
    }

    override suspend fun deleteNotebook(name: String): Result<List<String>> {
        notebookSet.removeAll { it.equals(name, ignoreCase = true) }
        noteMap.values.filter { it.notebook.equals(name, ignoreCase = true) }.forEach { note ->
            noteMap[note.id] = note.copy(notebook = null)
        }
        publishState()
        return Result.success(_notebooks.value)
    }

    override suspend fun moveNoteToNotebook(noteId: String, notebook: String?): Result<Note> {
        val existing = noteMap[noteId]
            ?: return Result.failure(VaultException.EntityNotFound(EntityType.NOTE, noteId))
        val target = notebook?.trim()?.ifEmpty { null }
        val updated = existing.copy(notebook = target, updatedAt = OffsetDateTime.now())
        target?.let { notebookSet.add(it) }
        noteMap[noteId] = updated
        publishState()
        return Result.success(updated)
    }

    override suspend fun importFile(fileName: String, inputStream: InputStream): Result<FileResource> {
        val bytes = inputStream.readBytes()
        val ext = fileName.substringAfterLast('.', "").let { if (it.isEmpty()) "" else ".$it" }
        val relPath = "files/$fileName"
        val resource = FileResource(
            path = relPath,
            name = fileName,
            ext = ext,
            size = bytes.size.toLong(),
            modTimeMillis = System.currentTimeMillis()
        )
        fileMap[relPath] = resource
        publishState()
        return Result.success(resource)
    }

    override suspend fun buildRelativeFileMarkdownLink(
        hostType: EntityType,
        hostId: String,
        fileResource: FileResource
    ): Result<String> {
        val encodedPath = "../${fileResource.path}".replace(" ", "%20")
        return Result.success("[${fileResource.name}]($encodedPath)")
    }

    override suspend fun queryLinkCandidates(query: String): List<LinkCandidate> {
        val q = query.trim().lowercase()
        val formalNotes = noteMap.values.filter { !it.draft }
        val titleCounts = formalNotes.groupingBy { it.title }.eachCount()
        val noteCandidates = formalNotes
            .filter { q.isEmpty() || it.title.lowercase().contains(q) }
            .map {
                LinkCandidate.NoteCandidate(
                    noteId = it.id,
                    displayName = it.title,
                    relativePath = "notes/${it.id}.md",
                    isDuplicateTitle = (titleCounts[it.title] ?: 0) > 1
                )
            }
        val fileCandidates = fileMap.values
            .filter { q.isEmpty() || it.name.lowercase().contains(q) || it.path.lowercase().contains(q) }
            .map {
                LinkCandidate.FileCandidate(
                    displayName = it.name,
                    relativePath = it.path,
                    ext = it.ext
                )
            }
        return noteCandidates + fileCandidates
    }

    override suspend fun getNoteBacklinks(noteId: String): List<LinkSource> {
        val sources = linkedMapOf<String, LinkSource>()
        taskMap.values.forEach { task ->
            val linked = task.noteIds.contains(noteId) ||
                task.noteRefs.values.contains(noteId) ||
                task.activities.any { it.noteRefs.values.contains(noteId) }
            if (linked) {
                sources["task:${task.id}"] = LinkSource(
                    type = EntityType.TASK,
                    id = task.id,
                    title = task.title,
                    path = "tasks/${task.id}.md"
                )
            }
        }
        return sources.values.sortedBy { it.title }
    }

    override suspend fun resolveNoteRef(name: String, noteRefs: Map<String, String>): Note? {
        val trimmed = name.trim()
        val boundId = noteRefs[name]
            ?: noteRefs[trimmed]
            ?: noteRefs.entries.firstOrNull { it.key.trim() == trimmed }?.value
        if (boundId != null) {
            // 严守阶段 7 约束：已绑定 ID 失效时直接返回 null，绝不按标题回退
            return noteMap[boundId]
        }
        if (trimmed.isEmpty()) return null
        val matches = noteMap.values.filter { !it.draft && it.title.trim() == trimmed }
        return if (matches.size == 1) matches.first() else null
    }

    override suspend fun searchAll(query: String): List<SearchResultItem> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return emptyList()
        val results = mutableListOf<SearchResultItem>()

        taskMap.values.forEach { task ->
            if (task.title.lowercase().contains(q) || task.description.lowercase().contains(q)) {
                results.add(
                    SearchResultItem(
                        type = EntityType.TASK,
                        id = task.id,
                        title = task.title,
                        path = "tasks/${task.id}.md",
                        time = task.updatedAt,
                        status = task.status,
                        snippet = task.description.take(120)
                    )
                )
            }
            task.activities.forEach { act ->
                if (act.body.lowercase().contains(q)) {
                    results.add(
                        SearchResultItem(
                            type = EntityType.ACTIVITY,
                            id = act.id,
                            title = task.title,
                            path = "tasks/${task.id}.md",
                            time = act.at,
                            snippet = act.body.take(120),
                            taskId = task.id
                        )
                    )
                }
            }
        }

        noteMap.values.forEach { note ->
            if (note.title.lowercase().contains(q) || note.body.lowercase().contains(q)) {
                results.add(
                    SearchResultItem(
                        type = EntityType.NOTE,
                        id = note.id,
                        title = if (note.draft) note.body.lineSequence().firstOrNull().orEmpty().take(40) else note.title,
                        path = "notes/${note.id}.md",
                        time = note.updatedAt,
                        snippet = note.body.take(120),
                        isDraft = note.draft
                    )
                )
            }
        }

        dayPlanMap.values.forEach { plan ->
            plan.activities.forEach { act ->
                if (act.body.lowercase().contains(q)) {
                    results.add(
                        SearchResultItem(
                            type = EntityType.ACTIVITY,
                            id = act.id,
                            title = plan.dateKey,
                            path = "plans/${plan.dateKey}.md",
                            time = act.at,
                            snippet = act.body.take(120),
                            planDate = plan.date
                        )
                    )
                }
            }
        }

        fileMap.values.forEach { file ->
            if (file.name.lowercase().contains(q) || file.path.lowercase().contains(q)) {
                results.add(
                    SearchResultItem(
                        type = EntityType.FILE,
                        id = file.path,
                        title = file.name,
                        path = file.path,
                        time = OffsetDateTime.now()
                    )
                )
            }
        }

        return results.sortedByDescending { it.time }
    }

    override suspend fun getTagOverview(): List<TagSummary> {
        val displayNames = linkedMapOf<String, String>()
        val taskIdsByTag = mutableMapOf<String, MutableSet<String>>()
        val noteIdsByTag = mutableMapOf<String, MutableSet<String>>()
        val actIdsByTag = mutableMapOf<String, MutableSet<String>>()

        fun register(raw: String): String {
            val key = raw.lowercase()
            displayNames.putIfAbsent(key, raw)
            return key
        }

        taskMap.values.forEach { task ->
            task.tags.forEach { tag ->
                val k = register(tag)
                taskIdsByTag.getOrPut(k) { mutableSetOf() }.add(task.id)
            }
            task.activities.forEach { act ->
                val effective = (act.tags + task.tags).distinctBy { it.lowercase() }
                effective.forEach { tag ->
                    val k = register(tag)
                    actIdsByTag.getOrPut(k) { mutableSetOf() }.add(act.id)
                }
            }
        }

        noteMap.values.filter { !it.draft }.forEach { note ->
            note.tags.forEach { tag ->
                val k = register(tag)
                noteIdsByTag.getOrPut(k) { mutableSetOf() }.add(note.id)
            }
        }

        dayPlanMap.values.forEach { plan ->
            plan.activities.forEach { act ->
                act.tags.forEach { tag ->
                    val k = register(tag)
                    actIdsByTag.getOrPut(k) { mutableSetOf() }.add(act.id)
                }
            }
        }

        return displayNames.entries.map { (k, name) ->
            TagSummary(
                name = name,
                taskCount = taskIdsByTag[k]?.size ?: 0,
                noteCount = noteIdsByTag[k]?.size ?: 0,
                activityCount = actIdsByTag[k]?.size ?: 0
            )
        }.sortedByDescending { it.totalCount }
    }

    override suspend fun listByTag(tagName: String): TagAggregateResult {
        val target = tagName.lowercase()
        val matchedTasks = taskMap.values.filter { t -> t.tags.any { it.lowercase() == target } }
        val matchedNotes = noteMap.values.filter { n -> !n.draft && n.tags.any { it.lowercase() == target } }
        val matchedActivities = mutableListOf<TimelineItem>()

        taskMap.values.forEach { task ->
            task.activities.forEach { act ->
                val effective = (act.tags + task.tags).distinctBy { it.lowercase() }
                if (effective.any { it.lowercase() == target }) {
                    matchedActivities.add(
                        TimelineItem.TaskActivityItem(
                            id = act.id,
                            taskId = task.id,
                            taskTitle = task.title,
                            activity = act,
                            effectiveTags = effective
                        )
                    )
                }
            }
        }

        dayPlanMap.values.forEach { plan ->
            plan.activities.forEach { act ->
                if (act.tags.any { it.lowercase() == target }) {
                    matchedActivities.add(
                        TimelineItem.DayActivityItem(
                            id = act.id,
                            date = plan.date,
                            activity = act
                        )
                    )
                }
            }
        }

        return TagAggregateResult(
            tagName = tagName,
            tasks = matchedTasks.sortedByDescending { it.createdAt },
            notes = matchedNotes.sortedByDescending { it.updatedAt },
            activities = matchedActivities.sortedByDescending { it.at }
        )
    }
}

class FakeSettingsStore : SettingsStore {
    private val _settings = MutableStateFlow(
        AppSettings(
            themeMode = ThemeMode.SYSTEM,
            accentColorHex = null,
            vaultPath = "memory://demo-vault",
            asrApiKeyConfigured = false
        )
    )
    override val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    private var storedApiKey: String? = null

    override suspend fun setThemeMode(mode: ThemeMode): Result<Unit> {
        _settings.value = _settings.value.copy(themeMode = mode)
        return Result.success(Unit)
    }

    override suspend fun setAccentColorHex(hex: String?): Result<Unit> {
        val normalized = hex?.trim()?.ifEmpty { null }
        _settings.value = _settings.value.copy(accentColorHex = normalized)
        return Result.success(Unit)
    }

    override suspend fun setVaultPath(path: String?): Result<Unit> {
        _settings.value = _settings.value.copy(vaultPath = path?.trim()?.ifEmpty { null })
        return Result.success(Unit)
    }

    override suspend fun saveAsrApiKey(apiKey: String): Result<Unit> {
        val trimmed = apiKey.trim()
        if (trimmed.isEmpty()) {
            return Result.failure(IllegalArgumentException("API Key 不能为空"))
        }
        storedApiKey = trimmed
        _settings.value = _settings.value.copy(asrApiKeyConfigured = true)
        return Result.success(Unit)
    }

    override suspend fun readAsrApiKeyInternal(): Result<String?> = Result.success(storedApiKey)
}

class FakeAsrEngine : AsrEngine {
    private val _taskStatuses = MutableStateFlow<Map<String, AsrTaskStatus>>(emptyMap())
    override val taskStatuses: StateFlow<Map<String, AsrTaskStatus>> = _taskStatuses.asStateFlow()

    override suspend fun startTranscription(noteId: String, isRetranscribe: Boolean): Result<Unit> {
        _taskStatuses.value = _taskStatuses.value + (
            noteId to AsrTaskStatus(
                noteId = noteId,
                state = AsrTaskState.IDLE,
                stageMessage = "占位实现：待 core-engine 接入阿里云百炼 ASR"
            )
        )
        return Result.success(Unit)
    }

    override suspend fun confirmReplaceTranscript(noteId: String): Result<Unit> = Result.success(Unit)

    override suspend fun dismissPendingReplacement(noteId: String) {
        _taskStatuses.value = _taskStatuses.value - noteId
    }

    override suspend fun cancelTranscription(noteId: String) {
        _taskStatuses.value = _taskStatuses.value - noteId
    }
}

class FakeAudioPlayer : AudioPlayer {
    private val _playbackState = MutableStateFlow(AudioPlaybackState())
    override val playbackState: StateFlow<AudioPlaybackState> = _playbackState.asStateFlow()

    override fun load(audioAbsolutePath: String) {
        _playbackState.value = AudioPlaybackState(
            audioPath = audioAbsolutePath,
            isPlaying = false,
            positionMs = 0L,
            durationMs = 0L
        )
    }

    override fun togglePlayPause() {
        val current = _playbackState.value
        _playbackState.value = current.copy(isPlaying = !current.isPlaying)
    }

    override fun play() {
        _playbackState.value = _playbackState.value.copy(isPlaying = true)
    }

    override fun pause() {
        _playbackState.value = _playbackState.value.copy(isPlaying = false)
    }

    override fun seekTo(positionMs: Long, autoPlay: Boolean) {
        _playbackState.value = _playbackState.value.copy(
            positionMs = positionMs.coerceAtLeast(0L),
            isPlaying = if (autoPlay) true else _playbackState.value.isPlaying
        )
    }

    override fun release() {
        _playbackState.value = AudioPlaybackState()
    }
}
