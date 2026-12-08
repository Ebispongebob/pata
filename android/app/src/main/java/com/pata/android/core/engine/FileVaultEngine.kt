package com.pata.android.core.engine

import com.pata.android.core.contract.VaultEngine
import com.pata.android.core.model.Activity
import com.pata.android.core.model.DanglingRef
import com.pata.android.core.model.DayPlan
import com.pata.android.core.model.DeleteTaskResult
import com.pata.android.core.model.EntityType
import com.pata.android.core.model.FileBaseline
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
import com.pata.android.core.model.TimelineItem
import com.pata.android.core.model.VaultException
import com.pata.android.core.model.VaultHealth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId

/**
 * 与 macOS Pata Core 100% 互通的纯文件系统 VaultEngine 实现。
 * - 数据源唯一：tasks/、notes/、plans/YYYY-MM-DD.md、files/、.pata/notebooks.json
 * - 单文件串行锁 + 临时文件 + fsync + 原子替换 + FileBaseline 乐观并发冲突保护
 * - 损坏文件单文件隔离拒写，绝不自动覆盖或删改原文件
 */
class FileVaultEngine : VaultEngine {

    private sealed interface ActivityOwner {
        data class TaskOwner(val taskId: String) : ActivityOwner
        data class DayPlanOwner(val date: LocalDate) : ActivityOwner
    }

    private val mutex = Mutex()

    @Volatile
    private var vaultRoot: File? = null

    private val tasksById = linkedMapOf<String, Task>()
    private val taskPathsById = linkedMapOf<String, File>()

    private val notesById = linkedMapOf<String, Note>()
    private val notePathsById = linkedMapOf<String, File>()
    private val noteIdByRelPath = linkedMapOf<String, String>()

    private val dayPlansByDate = linkedMapOf<LocalDate, DayPlan>()
    private val dayPlanPathsByDate = linkedMapOf<LocalDate, File>()

    private val activityOwnerById = linkedMapOf<String, ActivityOwner>()
    private val filesByRelPath = linkedMapOf<String, FileResource>()
    private val catalogNotebooks = linkedSetOf<String>()
    private var notebookCatalogBaseline: FileBaseline? = null

    /** relPath -> 错误详情：被隔离的损坏文件禁止结构化写入 */
    private val corruptedFiles = linkedMapOf<String, String>()

    private val _health = MutableStateFlow(VaultHealth(vaultPath = null, isConfigured = false))
    override val health: StateFlow<VaultHealth> = _health.asStateFlow()

    private val _tasks = MutableStateFlow<List<Task>>(emptyList())
    override val tasks: StateFlow<List<Task>> = _tasks.asStateFlow()

    private val _notes = MutableStateFlow<List<Note>>(emptyList())
    override val notes: StateFlow<List<Note>> = _notes.asStateFlow()

    private val _notebooks = MutableStateFlow<List<String>>(emptyList())
    override val notebooks: StateFlow<List<String>> = _notebooks.asStateFlow()

    private val _files = MutableStateFlow<List<FileResource>>(emptyList())
    override val files: StateFlow<List<FileResource>> = _files.asStateFlow()

    private val reservedNotebookNames = setOf("全部笔记", "未分类", "草稿")

    /** 仅供引擎内部（如 ASR 引擎）安全解析 Vault 内绝对路径。 */
    fun resolveVaultFile(relativePath: String): Result<File> = runCatching {
        val root = vaultRoot ?: throw VaultException.VaultNotConfigured()
        FileSafety.safeResolveVaultPath(root, relativePath).first
    }

    override suspend fun openVault(vaultPath: String): Result<VaultHealth> = withContext(Dispatchers.IO) {
        mutex.withLock {
            runCatching {
                val trimmed = vaultPath.trim()
                if (trimmed.isEmpty()) {
                    throw VaultException.VaultNotConfigured("Vault 路径不能为空")
                }
                val rootDir = File(trimmed).toPath().toAbsolutePath().normalize().toFile()
                ensureVaultDirectories(rootDir)
                vaultRoot = rootDir
                rescanLocked()
            }
        }
    }

    override suspend fun rescan(): Result<VaultHealth> = withContext(Dispatchers.IO) {
        mutex.withLock {
            runCatching {
                requireVaultRoot()
                rescanLocked()
            }
        }
    }

    override suspend fun repairDanglingDayPlanRefs(): Result<Int> = withContext(Dispatchers.IO) {
        mutex.withLock {
            runCatching {
                val root = requireVaultRoot()
                var cleanedCount = 0
                val dates = dayPlansByDate.keys.toList()
                for (date in dates) {
                    val plan = dayPlansByDate[date] ?: continue
                    val relPath = "plans/${UlidGenerator.formatDayPlanFilename(date)}"
                    if (corruptedFiles.containsKey(relPath)) continue

                    val validIds = plan.taskIds.filter { tasksById.containsKey(it) }
                    val removed = plan.taskIds.size - validIds.size
                    if (removed > 0) {
                        val updated = plan.copy(taskIds = validIds)
                        val file = dayPlanPathsByDate[date] ?: File(root, relPath)
                        val saved = writeDayPlanLocked(file, updated)
                        dayPlansByDate[date] = saved
                        dayPlanPathsByDate[date] = file
                        cleanedCount += removed
                    }
                }
                publishStateLocked()
                cleanedCount
            }
        }
    }

    // ---------- Task ----------

    override suspend fun getTask(taskId: String): Task? = mutex.withLock {
        tasksById[taskId]
    }

    override suspend fun createTask(
        title: String,
        description: String,
        due: LocalDate?,
        tags: List<String>,
        noteIds: List<String>,
        noteRefs: Map<String, String>,
        planDate: LocalDate?
    ): Result<Task> = withContext(Dispatchers.IO) {
        mutex.withLock {
            runCatching {
                val root = requireVaultRoot()
                val trimmedTitle = title.trim()
                if (trimmedTitle.isEmpty()) {
                    throw VaultException.ValidationError("title", "任务标题不能为空")
                }
                val cleanTags = sanitizeTags(tags)
                val now = OffsetDateTime.now()
                val newTask = Task(
                    id = UlidGenerator.generateTaskId(),
                    title = trimmedTitle,
                    description = description,
                    status = TaskStatus.TODO,
                    completedAt = null,
                    due = due,
                    tags = cleanTags,
                    noteIds = noteIds.distinct(),
                    noteRefs = noteRefs,
                    createdAt = now,
                    createdBy = null,
                    updatedAt = now,
                    statusEvents = emptyList(),
                    extra = emptyMap(),
                    activities = emptyList(),
                    baseline = null
                )

                val relPath = "tasks/${UlidGenerator.formatTaskFilename(newTask)}"
                val (file, _) = FileSafety.safeResolveVaultPath(root, relPath)
                val savedTask = writeTaskLocked(file, newTask)
                tasksById[savedTask.id] = savedTask
                taskPathsById[savedTask.id] = file

                if (planDate != null) {
                    addTaskToDayPlanLocked(root, planDate, savedTask.id)
                }

                publishStateLocked()
                savedTask
            }
        }
    }

    override suspend fun updateTask(
        taskId: String,
        title: String,
        description: String,
        due: LocalDate?,
        tags: List<String>,
        noteIds: List<String>,
        noteRefs: Map<String, String>
    ): Result<Task> = withContext(Dispatchers.IO) {
        mutex.withLock {
            runCatching {
                requireVaultRoot()
                val existing = tasksById[taskId]
                    ?: throw VaultException.EntityNotFound(EntityType.TASK, taskId)
                val file = taskPathsById[taskId]
                    ?: throw VaultException.EntityNotFound(EntityType.TASK, taskId)
                assertNotCorrupted(file)

                val trimmedTitle = title.trim()
                if (trimmedTitle.isEmpty()) {
                    throw VaultException.ValidationError("title", "任务标题不能为空")
                }
                val cleanTags = sanitizeTags(tags)

                val updated = existing.copy(
                    title = trimmedTitle,
                    description = description,
                    due = due,
                    tags = cleanTags,
                    noteIds = noteIds.distinct(),
                    noteRefs = noteRefs,
                    updatedAt = OffsetDateTime.now()
                )
                val saved = writeTaskLocked(file, updated)
                tasksById[taskId] = saved
                publishStateLocked()
                saved
            }
        }
    }

    override suspend fun setTaskStatus(taskId: String, status: TaskStatus): Result<Task> = withContext(Dispatchers.IO) {
        mutex.withLock {
            runCatching {
                requireVaultRoot()
                val existing = tasksById[taskId]
                    ?: throw VaultException.EntityNotFound(EntityType.TASK, taskId)
                if (existing.status == status) {
                    return@runCatching existing
                }
                val file = taskPathsById[taskId]
                    ?: throw VaultException.EntityNotFound(EntityType.TASK, taskId)
                assertNotCorrupted(file)

                val now = OffsetDateTime.now()
                val action = if (status == TaskStatus.DONE) {
                    StatusEventAction.COMPLETED
                } else {
                    StatusEventAction.REOPENED
                }
                val updated = existing.copy(
                    status = status,
                    completedAt = if (status == TaskStatus.DONE) now else null,
                    updatedAt = now,
                    statusEvents = existing.statusEvents + StatusEvent(action = action, at = now, by = null)
                )
                val saved = writeTaskLocked(file, updated)
                tasksById[taskId] = saved
                publishStateLocked()
                saved
            }
        }
    }

    override suspend fun deleteTask(taskId: String): Result<DeleteTaskResult> = withContext(Dispatchers.IO) {
        mutex.withLock {
            runCatching {
                val root = requireVaultRoot()
                val existing = tasksById[taskId]
                    ?: throw VaultException.EntityNotFound(EntityType.TASK, taskId)
                val file = taskPathsById[taskId]
                    ?: throw VaultException.EntityNotFound(EntityType.TASK, taskId)

                FileSafety.withFileLock(file) {
                    if (file.exists() && !file.delete()) {
                        throw java.io.IOException("无法删除任务文件: ${file.name}")
                    }
                }

                tasksById.remove(taskId)
                taskPathsById.remove(taskId)
                existing.activities.forEach { activityOwnerById.remove(it.id) }

                val cleanedDates = mutableListOf<LocalDate>()
                val failedCleanups = linkedMapOf<LocalDate, String>()

                val planDates = dayPlansByDate.keys.toList()
                for (date in planDates) {
                    val plan = dayPlansByDate[date] ?: continue
                    if (!plan.taskIds.contains(taskId)) continue
                    val planFile = dayPlanPathsByDate[date]
                        ?: File(root, "plans/${UlidGenerator.formatDayPlanFilename(date)}")
                    try {
                        assertNotCorrupted(planFile)
                        val updatedPlan = plan.copy(taskIds = plan.taskIds.filterNot { it == taskId })
                        val savedPlan = writeDayPlanLocked(planFile, updatedPlan)
                        dayPlansByDate[date] = savedPlan
                        dayPlanPathsByDate[date] = planFile
                        cleanedDates.add(date)
                    } catch (e: Exception) {
                        failedCleanups[date] = e.message ?: "清理 DayPlan 失败"
                    }
                }

                publishStateLocked()
                DeleteTaskResult(
                    deletedTaskId = taskId,
                    cleanedPlanDates = cleanedDates,
                    failedPlanCleanups = failedCleanups
                )
            }
        }
    }

    // ---------- DayPlan & Today Timeline ----------

    override suspend fun getDayPlan(date: LocalDate): DayPlan = mutex.withLock {
        dayPlansByDate[date] ?: DayPlan(date = date)
    }

    override suspend fun updateDayPlanTaskIds(date: LocalDate, taskIds: List<String>): Result<DayPlan> =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                runCatching {
                    val root = requireVaultRoot()
                    val relPath = "plans/${UlidGenerator.formatDayPlanFilename(date)}"
                    val (file, _) = FileSafety.safeResolveVaultPath(root, relPath)
                    assertNotCorrupted(file)

                    val existing = dayPlansByDate[date] ?: DayPlan(date = date)
                    val deduped = taskIds.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
                    val updated = existing.copy(taskIds = deduped)
                    val saved = writeDayPlanLocked(file, updated)
                    dayPlansByDate[date] = saved
                    dayPlanPathsByDate[date] = file
                    publishStateLocked()
                    saved
                }
            }
        }

    override suspend fun getDayTimeline(date: LocalDate): List<TimelineItem> = mutex.withLock {
        val items = mutableListOf<Pair<TimelineItem, Int>>()

        for (task in tasksById.values) {
            if (task.createdAt.toLocalDate() == date) {
                items.add(
                    TimelineItem.TaskCreated(
                        id = "created-${task.id}",
                        taskId = task.id,
                        taskTitle = task.title,
                        at = task.createdAt,
                        by = task.createdBy
                    ) to 0
                )
            }

            var hasCompletedEvent = false
            task.statusEvents.forEachIndexed { idx, ev ->
                if (ev.action == StatusEventAction.COMPLETED) hasCompletedEvent = true
                if (ev.at.toLocalDate() == date) {
                    items.add(
                        TimelineItem.TaskStatusChanged(
                            id = "status-${task.id}-$idx",
                            taskId = task.id,
                            taskTitle = task.title,
                            action = ev.action,
                            at = ev.at,
                            by = ev.by
                        ) to (idx + 1)
                    )
                }
            }

            // 阶段 14：旧数据只有 completed_at 而无完成事件时，只读兜底展示（来源为我）
            if (task.status == TaskStatus.DONE && !hasCompletedEvent && task.completedAt?.toLocalDate() == date) {
                items.add(
                    TimelineItem.TaskStatusChanged(
                        id = "status-${task.id}-fallback",
                        taskId = task.id,
                        taskTitle = task.title,
                        action = StatusEventAction.COMPLETED,
                        at = task.completedAt,
                        by = null
                    ) to 1
                )
            }

            for (act in task.activities) {
                if (act.at.toLocalDate() == date) {
                    val effectiveTags = (act.tags + task.tags).distinctBy { it.lowercase() }
                    items.add(
                        TimelineItem.TaskActivityItem(
                            id = act.id,
                            taskId = task.id,
                            taskTitle = task.title,
                            activity = act,
                            effectiveTags = effectiveTags
                        ) to 10_000
                    )
                }
            }
        }

        for (plan in dayPlansByDate.values) {
            for (act in plan.activities) {
                if (act.at.toLocalDate() == date) {
                    items.add(
                        TimelineItem.DayActivityItem(
                            id = act.id,
                            date = plan.date,
                            activity = act
                        ) to 10_000
                    )
                }
            }
        }

        // Today 沿用倒序；同时间戳下状态事件在创建事件之后（倒序时排前），Activity 按 ID 稳定排序
        items.sortedWith(
            compareByDescending<Pair<TimelineItem, Int>> { it.first.at }
                .thenByDescending { it.second }
                .thenBy { it.first.id }
        ).map { it.first }
    }

    // ---------- Activity ----------

    override suspend fun appendTaskActivity(
        taskId: String,
        body: String,
        tags: List<String>,
        noteRefs: Map<String, String>
    ): Result<Activity> = withContext(Dispatchers.IO) {
        mutex.withLock {
            runCatching {
                requireVaultRoot()
                val existing = tasksById[taskId]
                    ?: throw VaultException.EntityNotFound(EntityType.TASK, taskId)
                val file = taskPathsById[taskId]
                    ?: throw VaultException.EntityNotFound(EntityType.TASK, taskId)
                assertNotCorrupted(file)

                val cleanTags = sanitizeTags(tags)
                val now = OffsetDateTime.now()
                val activity = Activity(
                    id = UlidGenerator.generateActivityId(),
                    at = now,
                    by = null,
                    tags = cleanTags,
                    noteRefs = noteRefs,
                    body = body,
                    taskId = taskId
                )
                val updated = existing.copy(
                    activities = existing.activities + activity,
                    updatedAt = now
                )
                val saved = writeTaskLocked(file, updated)
                tasksById[taskId] = saved
                activityOwnerById[activity.id] = ActivityOwner.TaskOwner(taskId)
                publishStateLocked()
                activity
            }
        }
    }

    override suspend fun appendDayActivity(
        date: LocalDate,
        body: String,
        tags: List<String>,
        noteRefs: Map<String, String>
    ): Result<Activity> = withContext(Dispatchers.IO) {
        mutex.withLock {
            runCatching {
                val root = requireVaultRoot()
                val relPath = "plans/${UlidGenerator.formatDayPlanFilename(date)}"
                val (file, _) = FileSafety.safeResolveVaultPath(root, relPath)
                assertNotCorrupted(file)

                val cleanTags = sanitizeTags(tags)
                val now = OffsetDateTime.now()
                // 在历史日期创建独立 Activity 时，at 的工作日应对应用户所选日期
                val eventTime = now
                    .withYear(date.year)
                    .withMonth(date.monthValue)
                    .withDayOfMonth(date.dayOfMonth)
                val activity = Activity(
                    id = UlidGenerator.generateActivityId(),
                    at = eventTime,
                    by = null,
                    tags = cleanTags,
                    noteRefs = noteRefs,
                    body = body,
                    taskId = null
                )
                val existing = dayPlansByDate[date] ?: DayPlan(date = date)
                val updated = existing.copy(activities = existing.activities + activity)
                val saved = writeDayPlanLocked(file, updated)
                dayPlansByDate[date] = saved
                dayPlanPathsByDate[date] = file
                activityOwnerById[activity.id] = ActivityOwner.DayPlanOwner(date)
                publishStateLocked()
                activity
            }
        }
    }

    override suspend fun updateActivity(
        activityId: String,
        body: String,
        tags: List<String>,
        noteRefs: Map<String, String>
    ): Result<Activity> = withContext(Dispatchers.IO) {
        mutex.withLock {
            runCatching {
                requireVaultRoot()
                val owner = activityOwnerById[activityId]
                    ?: throw VaultException.EntityNotFound(EntityType.ACTIVITY, activityId)
                val cleanTags = sanitizeTags(tags)

                when (owner) {
                    is ActivityOwner.TaskOwner -> {
                        val task = tasksById[owner.taskId]
                            ?: throw VaultException.EntityNotFound(EntityType.TASK, owner.taskId)
                        val file = taskPathsById[owner.taskId]
                            ?: throw VaultException.EntityNotFound(EntityType.TASK, owner.taskId)
                        assertNotCorrupted(file)

                        val idx = task.activities.indexOfFirst { it.id == activityId }
                        if (idx < 0) throw VaultException.EntityNotFound(EntityType.ACTIVITY, activityId)

                        val updatedAct = task.activities[idx].copy(
                            body = body,
                            tags = cleanTags,
                            noteRefs = noteRefs
                        )
                        val newActivities = task.activities.toMutableList().apply { set(idx, updatedAct) }
                        val saved = writeTaskLocked(
                            file,
                            task.copy(activities = newActivities, updatedAt = OffsetDateTime.now())
                        )
                        tasksById[owner.taskId] = saved
                        publishStateLocked()
                        updatedAct
                    }

                    is ActivityOwner.DayPlanOwner -> {
                        val plan = dayPlansByDate[owner.date]
                            ?: throw VaultException.EntityNotFound(EntityType.DAY_PLAN, owner.date.toString())
                        val file = dayPlanPathsByDate[owner.date]
                            ?: throw VaultException.EntityNotFound(EntityType.DAY_PLAN, owner.date.toString())
                        assertNotCorrupted(file)

                        val idx = plan.activities.indexOfFirst { it.id == activityId }
                        if (idx < 0) throw VaultException.EntityNotFound(EntityType.ACTIVITY, activityId)

                        val updatedAct = plan.activities[idx].copy(
                            body = body,
                            tags = cleanTags,
                            noteRefs = noteRefs
                        )
                        val newActivities = plan.activities.toMutableList().apply { set(idx, updatedAct) }
                        val saved = writeDayPlanLocked(file, plan.copy(activities = newActivities))
                        dayPlansByDate[owner.date] = saved
                        publishStateLocked()
                        updatedAct
                    }
                }
            }
        }
    }

    override suspend fun deleteActivity(activityId: String): Result<Unit> = withContext(Dispatchers.IO) {
        mutex.withLock {
            runCatching {
                requireVaultRoot()
                val owner = activityOwnerById[activityId]
                    ?: throw VaultException.EntityNotFound(EntityType.ACTIVITY, activityId)

                when (owner) {
                    is ActivityOwner.TaskOwner -> {
                        val task = tasksById[owner.taskId]
                            ?: throw VaultException.EntityNotFound(EntityType.TASK, owner.taskId)
                        val file = taskPathsById[owner.taskId]
                            ?: throw VaultException.EntityNotFound(EntityType.TASK, owner.taskId)
                        assertNotCorrupted(file)

                        val saved = writeTaskLocked(
                            file,
                            task.copy(
                                activities = task.activities.filterNot { it.id == activityId },
                                updatedAt = OffsetDateTime.now()
                            )
                        )
                        tasksById[owner.taskId] = saved
                        activityOwnerById.remove(activityId)
                        publishStateLocked()
                        Unit
                    }

                    is ActivityOwner.DayPlanOwner -> {
                        val plan = dayPlansByDate[owner.date]
                            ?: throw VaultException.EntityNotFound(EntityType.DAY_PLAN, owner.date.toString())
                        val file = dayPlanPathsByDate[owner.date]
                            ?: throw VaultException.EntityNotFound(EntityType.DAY_PLAN, owner.date.toString())
                        assertNotCorrupted(file)

                        val saved = writeDayPlanLocked(
                            file,
                            plan.copy(activities = plan.activities.filterNot { it.id == activityId })
                        )
                        dayPlansByDate[owner.date] = saved
                        activityOwnerById.remove(activityId)
                        publishStateLocked()
                        Unit
                    }
                }
            }
        }
    }

    // ---------- Note / Draft / Transcript ----------

    override suspend fun getNote(noteId: String): Note? = mutex.withLock {
        notesById[noteId]
    }

    override suspend fun createDraft(body: String): Result<Note> = withContext(Dispatchers.IO) {
        mutex.withLock {
            runCatching {
                val root = requireVaultRoot()
                val now = OffsetDateTime.now()
                val draft = Note(
                    id = UlidGenerator.generateNoteId(),
                    draft = true,
                    title = "",
                    tags = emptyList(),
                    notebook = null,
                    createdAt = now,
                    createdBy = null,
                    updatedAt = now,
                    body = body,
                    baseline = null
                )
                val relPath = "notes/${UlidGenerator.formatNoteFilename(draft)}"
                val (file, normRel) = FileSafety.safeResolveVaultPath(root, relPath)
                val saved = writeNoteLocked(file, draft)
                notesById[saved.id] = saved
                notePathsById[saved.id] = file
                noteIdByRelPath[normRel] = saved.id
                publishStateLocked()
                saved
            }
        }
    }

    override suspend fun createNote(
        title: String,
        body: String,
        tags: List<String>,
        notebook: String?
    ): Result<Note> = withContext(Dispatchers.IO) {
        mutex.withLock {
            runCatching {
                val root = requireVaultRoot()
                val trimmedTitle = title.trim()
                if (trimmedTitle.isEmpty()) {
                    throw VaultException.ValidationError("title", "正式笔记标题不能为空")
                }
                val cleanTags = sanitizeTags(tags)
                val cleanNotebook = notebook?.trim()?.ifEmpty { null }?.let { validateNotebookName(it) }
                val now = OffsetDateTime.now()
                val note = Note(
                    id = UlidGenerator.generateNoteId(),
                    draft = false,
                    title = trimmedTitle,
                    tags = cleanTags,
                    notebook = cleanNotebook,
                    createdAt = now,
                    createdBy = null,
                    updatedAt = now,
                    body = body,
                    baseline = null
                )
                val relPath = "notes/${UlidGenerator.formatNoteFilename(note)}"
                val (file, normRel) = FileSafety.safeResolveVaultPath(root, relPath)
                val saved = writeNoteLocked(file, note)
                notesById[saved.id] = saved
                notePathsById[saved.id] = file
                noteIdByRelPath[normRel] = saved.id
                if (cleanNotebook != null && catalogNotebooks.none { it.equals(cleanNotebook, ignoreCase = true) }) {
                    catalogNotebooks.add(cleanNotebook)
                    writeNotebookCatalogLocked(root)
                }
                publishStateLocked()
                saved
            }
        }
    }

    override suspend fun createAudioTranscriptNote(
        title: String,
        audioVaultRelativePath: String,
        notebook: String?
    ): Result<Note> = withContext(Dispatchers.IO) {
        mutex.withLock {
            runCatching {
                val root = requireVaultRoot()
                val (_, normAudioRel) = FileSafety.safeResolveVaultPath(root, audioVaultRelativePath)
                if (normAudioRel.isEmpty()) {
                    throw VaultException.ValidationError("audio_file", "音频文件路径不能为空")
                }
                val cleanNotebook = notebook?.trim()?.ifEmpty { null }?.let { validateNotebookName(it) }
                val now = OffsetDateTime.now()
                val note = Note(
                    id = UlidGenerator.generateNoteId(),
                    draft = false,
                    title = title.trim().ifEmpty { "语音逐字稿" },
                    tags = emptyList(),
                    notebook = cleanNotebook,
                    audioFile = normAudioRel,
                    audioTranscript = true,
                    createdAt = now,
                    createdBy = null,
                    updatedAt = now,
                    body = "",
                    baseline = null
                )
                val relPath = "notes/${UlidGenerator.formatNoteFilename(note)}"
                val (file, normRel) = FileSafety.safeResolveVaultPath(root, relPath)
                val saved = writeNoteLocked(file, note)
                notesById[saved.id] = saved
                notePathsById[saved.id] = file
                noteIdByRelPath[normRel] = saved.id
                if (cleanNotebook != null && catalogNotebooks.none { it.equals(cleanNotebook, ignoreCase = true) }) {
                    catalogNotebooks.add(cleanNotebook)
                    writeNotebookCatalogLocked(root)
                }
                publishStateLocked()
                saved
            }
        }
    }

    override suspend fun updateNote(
        noteId: String,
        title: String,
        body: String,
        tags: List<String>,
        notebook: String?
    ): Result<Note> = withContext(Dispatchers.IO) {
        mutex.withLock {
            runCatching {
                val root = requireVaultRoot()
                val existing = notesById[noteId]
                    ?: throw VaultException.EntityNotFound(EntityType.NOTE, noteId)
                val file = notePathsById[noteId]
                    ?: throw VaultException.EntityNotFound(EntityType.NOTE, noteId)
                assertNotCorrupted(file)

                if (existing.isReadOnlyTranscript && body != existing.body) {
                    throw VaultException.ReadOnlyTranscript(noteId)
                }

                val updated = if (existing.draft) {
                    existing.copy(
                        title = "",
                        body = body,
                        tags = emptyList(),
                        notebook = null,
                        updatedAt = OffsetDateTime.now()
                    )
                } else {
                    val trimmedTitle = title.trim()
                    if (trimmedTitle.isEmpty()) {
                        throw VaultException.ValidationError("title", "正式笔记标题不能为空")
                    }
                    val cleanTags = sanitizeTags(tags)
                    val cleanNotebook = notebook?.trim()?.ifEmpty { null }?.let { validateNotebookName(it) }
                    if (cleanNotebook != null && catalogNotebooks.none { it.equals(cleanNotebook, ignoreCase = true) }) {
                        catalogNotebooks.add(cleanNotebook)
                        writeNotebookCatalogLocked(root)
                    }
                    existing.copy(
                        title = trimmedTitle,
                        body = if (existing.isReadOnlyTranscript) existing.body else body,
                        tags = cleanTags,
                        notebook = cleanNotebook,
                        updatedAt = OffsetDateTime.now()
                    )
                }

                val saved = writeNoteLocked(file, updated)
                notesById[noteId] = saved
                publishStateLocked()
                saved
            }
        }
    }

    override suspend fun writeTranscriptBody(noteId: String, transcriptBody: String): Result<Note> =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                runCatching {
                    requireVaultRoot()
                    val existing = notesById[noteId]
                        ?: throw VaultException.EntityNotFound(EntityType.NOTE, noteId)
                    val file = notePathsById[noteId]
                        ?: throw VaultException.EntityNotFound(EntityType.NOTE, noteId)
                    assertNotCorrupted(file)

                    val updated = existing.copy(
                        body = transcriptBody,
                        updatedAt = OffsetDateTime.now()
                    )
                    val saved = writeNoteLocked(file, updated)
                    notesById[noteId] = saved
                    publishStateLocked()
                    saved
                }
            }
        }

    override suspend fun promoteDraftToNote(
        noteId: String,
        title: String,
        tags: List<String>,
        notebook: String?
    ): Result<Note> = withContext(Dispatchers.IO) {
        mutex.withLock {
            runCatching {
                val root = requireVaultRoot()
                val existing = notesById[noteId]
                    ?: throw VaultException.EntityNotFound(EntityType.NOTE, noteId)
                val file = notePathsById[noteId]
                    ?: throw VaultException.EntityNotFound(EntityType.NOTE, noteId)
                assertNotCorrupted(file)

                if (!existing.draft) {
                    throw VaultException.ValidationError("draft", "该笔记已是正式笔记，不支持重复转换")
                }
                val trimmedTitle = title.trim()
                if (trimmedTitle.isEmpty()) {
                    throw VaultException.ValidationError("title", "转为正式笔记需要非空标题")
                }
                val cleanTags = sanitizeTags(tags)
                val cleanNotebook = notebook?.trim()?.ifEmpty { null }?.let { validateNotebookName(it) }

                // 原地单向转换：不改 ID、文件路径、createdAt、createdBy 与 body
                val promoted = existing.copy(
                    draft = false,
                    title = trimmedTitle,
                    tags = cleanTags,
                    notebook = cleanNotebook,
                    updatedAt = OffsetDateTime.now()
                )
                val saved = writeNoteLocked(file, promoted)
                notesById[noteId] = saved
                if (cleanNotebook != null && catalogNotebooks.none { it.equals(cleanNotebook, ignoreCase = true) }) {
                    catalogNotebooks.add(cleanNotebook)
                    writeNotebookCatalogLocked(root)
                }
                publishStateLocked()
                saved
            }
        }
    }

    override suspend fun deleteNote(noteId: String): Result<Unit> = withContext(Dispatchers.IO) {
        mutex.withLock {
            runCatching {
                val root = requireVaultRoot()
                val file = notePathsById[noteId]
                    ?: throw VaultException.EntityNotFound(EntityType.NOTE, noteId)
                FileSafety.withFileLock(file) {
                    if (file.exists() && !file.delete()) {
                        throw java.io.IOException("无法删除笔记文件: ${file.name}")
                    }
                }
                val (_, relPath) = FileSafety.safeResolveVaultPath(root, file.absolutePath)
                notesById.remove(noteId)
                notePathsById.remove(noteId)
                noteIdByRelPath.remove(relPath)
                publishStateLocked()
                Unit
            }
        }
    }

    // ---------- 单层笔记本 ----------

    override suspend fun createNotebook(name: String): Result<List<String>> = withContext(Dispatchers.IO) {
        mutex.withLock {
            runCatching {
                val root = requireVaultRoot()
                val valid = validateNotebookName(name)
                val allNames = computeAllNotebookNamesLocked()
                if (allNames.any { it.equals(valid, ignoreCase = true) }) {
                    throw VaultException.ValidationError("notebook", "已存在同名笔记本")
                }
                catalogNotebooks.addAll(allNames)
                catalogNotebooks.add(valid)
                writeNotebookCatalogLocked(root)
                publishStateLocked()
                _notebooks.value
            }
        }
    }

    override suspend fun renameNotebook(oldName: String, newName: String): Result<List<String>> =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                runCatching {
                    val root = requireVaultRoot()
                    val validNew = validateNotebookName(newName)
                    val allNames = computeAllNotebookNamesLocked()
                    if (allNames.none { it.equals(oldName, ignoreCase = true) }) {
                        throw VaultException.ValidationError("notebook", "笔记本不存在")
                    }
                    if (allNames.any { !it.equals(oldName, ignoreCase = true) && it.equals(validNew, ignoreCase = true) }) {
                        throw VaultException.ValidationError("notebook", "已存在同名笔记本")
                    }

                    val members = notesById.values.filter { !it.draft && it.notebook.equals(oldName, ignoreCase = true) }
                    for (note in members) {
                        val file = notePathsById[note.id] ?: continue
                        val updated = note.copy(notebook = validNew, updatedAt = OffsetDateTime.now())
                        val saved = writeNoteLocked(file, updated)
                        notesById[note.id] = saved
                    }

                    val nextNames = allNames.map { if (it.equals(oldName, ignoreCase = true)) validNew else it }
                    catalogNotebooks.clear()
                    catalogNotebooks.addAll(nextNames)
                    writeNotebookCatalogLocked(root)
                    publishStateLocked()
                    _notebooks.value
                }
            }
        }

    override suspend fun deleteNotebook(name: String): Result<List<String>> = withContext(Dispatchers.IO) {
        mutex.withLock {
            runCatching {
                val root = requireVaultRoot()
                val members = notesById.values.filter { !it.draft && it.notebook.equals(name, ignoreCase = true) }
                for (note in members) {
                    val file = notePathsById[note.id] ?: continue
                    val updated = note.copy(notebook = null, updatedAt = OffsetDateTime.now())
                    val saved = writeNoteLocked(file, updated)
                    notesById[note.id] = saved
                }

                val remaining = computeAllNotebookNamesLocked().filterNot { it.equals(name, ignoreCase = true) }
                catalogNotebooks.clear()
                catalogNotebooks.addAll(remaining)
                writeNotebookCatalogLocked(root)
                publishStateLocked()
                _notebooks.value
            }
        }
    }

    override suspend fun moveNoteToNotebook(noteId: String, notebook: String?): Result<Note> =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                runCatching {
                    val root = requireVaultRoot()
                    val existing = notesById[noteId]
                        ?: throw VaultException.EntityNotFound(EntityType.NOTE, noteId)
                    if (existing.draft) {
                        throw VaultException.ValidationError("id", "草稿不支持归类到笔记本，请先转为正式笔记")
                    }
                    val file = notePathsById[noteId]
                        ?: throw VaultException.EntityNotFound(EntityType.NOTE, noteId)
                    assertNotCorrupted(file)

                    val targetNotebook = notebook?.trim()?.ifEmpty { null }?.let { raw ->
                        val valid = validateNotebookName(raw)
                        val existingName = computeAllNotebookNamesLocked()
                            .firstOrNull { it.equals(valid, ignoreCase = true) }
                        if (existingName != null) {
                            existingName
                        } else {
                            catalogNotebooks.add(valid)
                            writeNotebookCatalogLocked(root)
                            valid
                        }
                    }

                    val updated = existing.copy(notebook = targetNotebook, updatedAt = OffsetDateTime.now())
                    val saved = writeNoteLocked(file, updated)
                    notesById[noteId] = saved
                    publishStateLocked()
                    saved
                }
            }
        }

    // ---------- Files / Links / Search / Tags ----------

    override suspend fun importFile(fileName: String, inputStream: InputStream): Result<FileResource> =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                runCatching {
                    val root = requireVaultRoot()
                    val cleanName = sanitizeImportFileName(fileName)
                    val dotIdx = cleanName.lastIndexOf('.')
                    val base = if (dotIdx > 0) cleanName.substring(0, dotIdx) else cleanName
                    val ext = if (dotIdx > 0) cleanName.substring(dotIdx) else ""

                    var candidateRel = "files/$cleanName"
                    var (candidateFile, normRel) = FileSafety.safeResolveVaultPath(root, candidateRel)
                    var counter = 1
                    while (candidateFile.exists()) {
                        candidateRel = "files/$base-$counter$ext"
                        val resolved = FileSafety.safeResolveVaultPath(root, candidateRel)
                        candidateFile = resolved.first
                        normRel = resolved.second
                        counter++
                    }

                    // 确保最终路径严格位于 files/ 目录内
                    if (!normRel.startsWith("files/")) {
                        throw VaultException.PathEscape(fileName, "导入文件必须位于 files/ 目录内")
                    }

                    val bytes = inputStream.readBytes()
                    FileSafety.safeWrite(candidateFile, bytes, baseline = null)

                    val resource = FileResource(
                        path = normRel,
                        name = candidateFile.name,
                        ext = ext.lowercase(),
                        size = bytes.size.toLong(),
                        modTimeMillis = candidateFile.lastModified()
                    )
                    filesByRelPath[normRel] = resource
                    publishStateLocked()
                    resource
                }
            }
        }

    override suspend fun buildRelativeFileMarkdownLink(
        hostType: EntityType,
        hostId: String,
        fileResource: FileResource
    ): Result<String> = withContext(Dispatchers.IO) {
        mutex.withLock {
            runCatching {
                val root = requireVaultRoot()
                val (targetFile, _) = FileSafety.safeResolveVaultPath(root, fileResource.path)

                val hostFile: File = when (hostType) {
                    EntityType.NOTE -> notePathsById[hostId]
                        ?: FileSafety.safeResolveVaultPath(root, "notes/$hostId.md").first
                    EntityType.TASK -> taskPathsById[hostId]
                        ?: FileSafety.safeResolveVaultPath(root, "tasks/$hostId.md").first
                    EntityType.DAY_PLAN -> FileSafety.safeResolveVaultPath(root, "plans/$hostId.md").first
                    else -> throw VaultException.ValidationError("hostType", "不支持的文件链接宿主类型: ${hostType.rawValue}")
                }
                val hostDir = hostFile.parentFile?.toPath()
                    ?: root.toPath()

                val relPath = LinkResolver.computeRelativePath(hostDir, targetFile.toPath())
                val encoded = LinkResolver.encodeMarkdownUrlPath(relPath)
                "[${fileResource.name}]($encoded)"
            }
        }
    }

    override suspend fun queryLinkCandidates(query: String): List<LinkCandidate> = mutex.withLock {
        val q = query.trim().lowercase()
        val formalNotes = notesById.values.filter { !it.draft }
        val titleCounts = formalNotes.groupingBy { it.title }.eachCount()

        val noteCandidates = formalNotes
            .filter { q.isEmpty() || it.title.lowercase().contains(q) }
            .sortedWith(compareByDescending<Note> { it.updatedAt }.thenBy { it.title })
            .map { note ->
                val relPath = noteRelPathLocked(note.id)
                LinkCandidate.NoteCandidate(
                    noteId = note.id,
                    displayName = note.title,
                    relativePath = relPath,
                    isDuplicateTitle = (titleCounts[note.title] ?: 0) > 1
                )
            }

        val fileCandidates = filesByRelPath.values
            .filter { q.isEmpty() || it.name.lowercase().contains(q) || it.path.lowercase().contains(q) }
            .sortedBy { it.path }
            .map { file ->
                LinkCandidate.FileCandidate(
                    displayName = file.name,
                    relativePath = file.path,
                    ext = file.ext
                )
            }

        noteCandidates + fileCandidates
    }

    override suspend fun getNoteBacklinks(noteId: String): List<LinkSource> = mutex.withLock {
        val root = vaultRoot ?: return emptyList()
        val targetRelPath = noteRelPathLocked(noteId)
        val sources = linkedMapOf<String, LinkSource>()

        // 1. 其他 Note 正文中的标准 Markdown 相对链接
        for (sourceNote in notesById.values) {
            if (sourceNote.id == noteId) continue
            val sourceFile = notePathsById[sourceNote.id] ?: continue
            val sourceDir = sourceFile.parentFile ?: continue
            val dests = LinkResolver.extractNoteLinkDests(sourceNote.body)
            val pointsToTarget = dests.any { dest ->
                try {
                    val candidate = File(sourceDir, dest)
                    val (_, resolvedRel) = FileSafety.safeResolveVaultPath(root, candidate.path)
                    resolvedRel == targetRelPath
                } catch (_: Exception) {
                    false
                }
            }
            if (pointsToTarget) {
                sources["note:${sourceNote.id}"] = LinkSource(
                    type = EntityType.NOTE,
                    id = sourceNote.id,
                    title = if (sourceNote.draft) {
                        sourceNote.body.lineSequence().firstOrNull().orEmpty().take(40).ifBlank { "草稿" }
                    } else {
                        sourceNote.title
                    },
                    path = noteRelPathLocked(sourceNote.id)
                )
            }
        }

        // 2. Task（note_ids + description 作用域 note_refs/[[名称]] + 各 Activity 作用域）按 Task ID 去重
        for (task in tasksById.values) {
            val linkedByExplicitId = task.noteIds.contains(noteId)
            val linkedByDesc = task.noteRefs.values.contains(noteId) ||
                LinkResolver.extractTextRefKeys(task.description).any { key ->
                    LinkResolver.resolveTextRef(key, task.noteRefs, notesById)?.id == noteId
                }
            val linkedByActivity = task.activities.any { act ->
                act.noteRefs.values.contains(noteId) ||
                    LinkResolver.extractTextRefKeys(act.body).any { key ->
                        LinkResolver.resolveTextRef(key, act.noteRefs, notesById)?.id == noteId
                    }
            }
            if (linkedByExplicitId || linkedByDesc || linkedByActivity) {
                sources["task:${task.id}"] = LinkSource(
                    type = EntityType.TASK,
                    id = task.id,
                    title = task.title,
                    path = taskRelPathLocked(task.id)
                )
            }
        }

        sources.values.sortedWith(compareBy<LinkSource> { it.type.rawValue }.thenBy { it.title })
    }

    override suspend fun resolveNoteRef(name: String, noteRefs: Map<String, String>): Note? = mutex.withLock {
        LinkResolver.resolveTextRef(name, noteRefs, notesById)
    }

    override suspend fun searchAll(query: String): List<SearchResultItem> = mutex.withLock {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return emptyList()
        val results = mutableListOf<SearchResultItem>()

        for (task in tasksById.values) {
            val taskRel = taskRelPathLocked(task.id)
            if (task.title.lowercase().contains(q) ||
                task.description.lowercase().contains(q) ||
                task.tags.any { it.lowercase().contains(q) }
            ) {
                results.add(
                    SearchResultItem(
                        type = EntityType.TASK,
                        id = task.id,
                        title = task.title,
                        path = taskRel,
                        time = task.updatedAt,
                        status = task.status,
                        snippet = task.description.take(120)
                    )
                )
            }
            for (act in task.activities) {
                if (act.body.lowercase().contains(q) || act.tags.any { it.lowercase().contains(q) }) {
                    results.add(
                        SearchResultItem(
                            type = EntityType.ACTIVITY,
                            id = act.id,
                            title = task.title,
                            path = taskRel,
                            time = act.at,
                            snippet = act.body.take(120),
                            taskId = task.id
                        )
                    )
                }
            }
        }

        for (note in notesById.values) {
            if (note.title.lowercase().contains(q) ||
                note.body.lowercase().contains(q) ||
                note.tags.any { it.lowercase().contains(q) }
            ) {
                val displayTitle = if (note.draft) {
                    note.body.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty().trim().take(40)
                } else {
                    note.title
                }
                results.add(
                    SearchResultItem(
                        type = EntityType.NOTE,
                        id = note.id,
                        title = displayTitle,
                        path = noteRelPathLocked(note.id),
                        time = note.updatedAt,
                        snippet = note.body.take(120),
                        isDraft = note.draft
                    )
                )
            }
        }

        for (plan in dayPlansByDate.values) {
            val planRel = "plans/${UlidGenerator.formatDayPlanFilename(plan.date)}"
            for (act in plan.activities) {
                if (act.body.lowercase().contains(q) || act.tags.any { it.lowercase().contains(q) }) {
                    results.add(
                        SearchResultItem(
                            type = EntityType.ACTIVITY,
                            id = act.id,
                            title = plan.dateKey,
                            path = planRel,
                            time = act.at,
                            snippet = act.body.take(120),
                            planDate = plan.date
                        )
                    )
                }
            }
        }

        for (file in filesByRelPath.values) {
            if (file.name.lowercase().contains(q) || file.path.lowercase().contains(q)) {
                val modTime = OffsetDateTime.ofInstant(
                    Instant.ofEpochMilli(file.modTimeMillis.coerceAtLeast(0L)),
                    ZoneId.systemDefault()
                )
                results.add(
                    SearchResultItem(
                        type = EntityType.FILE,
                        id = file.path,
                        title = file.name,
                        path = file.path,
                        time = modTime
                    )
                )
            }
        }

        results.sortedByDescending { it.time }
    }

    override suspend fun getTagOverview(): List<TagSummary> = mutex.withLock {
        val displayNames = linkedMapOf<String, String>()
        val taskIdsByTag = mutableMapOf<String, MutableSet<String>>()
        val noteIdsByTag = mutableMapOf<String, MutableSet<String>>()
        val actIdsByTag = mutableMapOf<String, MutableSet<String>>()

        fun register(raw: String): String {
            val key = raw.lowercase()
            displayNames.putIfAbsent(key, raw)
            return key
        }

        for (task in tasksById.values) {
            for (tag in task.tags) {
                val key = register(tag)
                taskIdsByTag.getOrPut(key) { mutableSetOf() }.add(task.id)
            }
            for (act in task.activities) {
                val effective = (act.tags + task.tags).distinctBy { it.lowercase() }
                for (tag in effective) {
                    val key = register(tag)
                    actIdsByTag.getOrPut(key) { mutableSetOf() }.add(act.id)
                }
            }
        }

        for (note in notesById.values) {
            if (note.draft) continue
            for (tag in note.tags) {
                val key = register(tag)
                noteIdsByTag.getOrPut(key) { mutableSetOf() }.add(note.id)
            }
        }

        for (plan in dayPlansByDate.values) {
            for (act in plan.activities) {
                for (tag in act.tags.distinctBy { it.lowercase() }) {
                    val key = register(tag)
                    actIdsByTag.getOrPut(key) { mutableSetOf() }.add(act.id)
                }
            }
        }

        displayNames.map { (key, display) ->
            TagSummary(
                name = display,
                taskCount = taskIdsByTag[key]?.size ?: 0,
                noteCount = noteIdsByTag[key]?.size ?: 0,
                activityCount = actIdsByTag[key]?.size ?: 0
            )
        }.sortedWith(compareByDescending<TagSummary> { it.totalCount }.thenBy { it.name.lowercase() })
    }

    override suspend fun listByTag(tagName: String): TagAggregateResult = mutex.withLock {
        val targetKey = tagName.trim().lowercase()
        val matchedTasks = mutableListOf<Task>()
        val matchedNotes = mutableListOf<Note>()
        val matchedActivities = mutableListOf<TimelineItem>()

        for (task in tasksById.values) {
            if (task.tags.any { it.lowercase() == targetKey }) {
                matchedTasks.add(task)
            }
            for (act in task.activities) {
                val effective = (act.tags + task.tags).distinctBy { it.lowercase() }
                if (effective.any { it.lowercase() == targetKey }) {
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

        for (note in notesById.values) {
            if (!note.draft && note.tags.any { it.lowercase() == targetKey }) {
                matchedNotes.add(note)
            }
        }

        for (plan in dayPlansByDate.values) {
            for (act in plan.activities) {
                if (act.tags.any { it.lowercase() == targetKey }) {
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

        TagAggregateResult(
            tagName = tagName,
            tasks = matchedTasks.sortedByDescending { it.updatedAt },
            notes = matchedNotes.sortedByDescending { it.updatedAt },
            activities = matchedActivities.sortedByDescending { it.at }
        )
    }

    // ---------- 内部扫描、持久化与校验 ----------

    private fun requireVaultRoot(): File =
        vaultRoot ?: throw VaultException.VaultNotConfigured()

    private fun ensureVaultDirectories(root: File) {
        val dirs = listOf(
            root,
            File(root, "tasks"),
            File(root, "notes"),
            File(root, "plans"),
            File(root, "files"),
            File(root, ".pata")
        )
        for (dir in dirs) {
            if (!dir.exists() && !dir.mkdirs() && !dir.exists()) {
                throw java.io.IOException("无法创建 Vault 目录: ${dir.path}")
            }
        }
    }

    private fun rescanLocked(): VaultHealth {
        val root = requireVaultRoot()
        ensureVaultDirectories(root)

        tasksById.clear()
        taskPathsById.clear()
        notesById.clear()
        notePathsById.clear()
        noteIdByRelPath.clear()
        dayPlansByDate.clear()
        dayPlanPathsByDate.clear()
        activityOwnerById.clear()
        filesByRelPath.clear()
        catalogNotebooks.clear()
        notebookCatalogBaseline = null
        corruptedFiles.clear()

        // 1. 读取 .pata/notebooks.json
        readNotebookCatalogLocked(root)

        // 2. 扫描 tasks/**.md
        scanMarkdownDir(root, File(root, "tasks"), recursive = true) { file, relPath ->
            try {
                val (baseline, bytes) = FileSafety.readBaseline(file)
                val parsed = FrontmatterCodec.parseMarkdown(
                    filePath = relPath,
                    content = bytes.toString(Charsets.UTF_8),
                    baseline = baseline,
                    allowPlainNote = false
                )
                val task = (parsed as? FrontmatterCodec.ParsedEntity.TaskEntity)?.task
                    ?: throw VaultException.ParseError(relPath, "tasks/ 目录仅允许存放 type: task 文件")
                if (tasksById.containsKey(task.id)) {
                    throw VaultException.ParseError(relPath, "重复的 Task ID '${task.id}'")
                }
                for (act in task.activities) {
                    if (activityOwnerById.containsKey(act.id)) {
                        throw VaultException.ParseError(relPath, "跨文件重复的 Activity ID '${act.id}'")
                    }
                }
                tasksById[task.id] = task
                taskPathsById[task.id] = file
                task.activities.forEach { activityOwnerById[it.id] = ActivityOwner.TaskOwner(task.id) }
            } catch (e: Exception) {
                corruptedFiles[relPath] = "$relPath: ${e.message ?: "解析失败"}"
            }
        }

        // 3. 扫描 notes/**.md
        scanMarkdownDir(root, File(root, "notes"), recursive = true) { file, relPath ->
            try {
                val (baseline, bytes) = FileSafety.readBaseline(file)
                val parsed = FrontmatterCodec.parseMarkdown(
                    filePath = relPath,
                    content = bytes.toString(Charsets.UTF_8),
                    baseline = baseline,
                    allowPlainNote = true
                )
                val note = (parsed as? FrontmatterCodec.ParsedEntity.NoteEntity)?.note
                    ?: throw VaultException.ParseError(relPath, "notes/ 目录仅允许存放 type: note 文件")
                if (notesById.containsKey(note.id)) {
                    throw VaultException.ParseError(relPath, "重复的 Note ID '${note.id}'")
                }
                notesById[note.id] = note
                notePathsById[note.id] = file
                noteIdByRelPath[relPath] = note.id
            } catch (e: Exception) {
                corruptedFiles[relPath] = "$relPath: ${e.message ?: "解析失败"}"
            }
        }

        // 4. 扫描 plans/*.md
        scanMarkdownDir(root, File(root, "plans"), recursive = false) { file, relPath ->
            try {
                val (baseline, bytes) = FileSafety.readBaseline(file)
                val parsed = FrontmatterCodec.parseMarkdown(
                    filePath = relPath,
                    content = bytes.toString(Charsets.UTF_8),
                    baseline = baseline,
                    allowPlainNote = false
                )
                val plan = (parsed as? FrontmatterCodec.ParsedEntity.DayPlanEntity)?.dayPlan
                    ?: throw VaultException.ParseError(relPath, "plans/ 目录仅允许存放 type: day_plan 文件")
                if (dayPlansByDate.containsKey(plan.date)) {
                    throw VaultException.ParseError(relPath, "重复的 DayPlan 日期 '${plan.dateKey}'")
                }
                for (act in plan.activities) {
                    if (activityOwnerById.containsKey(act.id)) {
                        throw VaultException.ParseError(relPath, "跨文件重复的 Activity ID '${act.id}'")
                    }
                }
                dayPlansByDate[plan.date] = plan
                dayPlanPathsByDate[plan.date] = file
                plan.activities.forEach { activityOwnerById[it.id] = ActivityOwner.DayPlanOwner(plan.date) }
            } catch (e: Exception) {
                corruptedFiles[relPath] = "$relPath: ${e.message ?: "解析失败"}"
            }
        }

        // 5. 扫描 files/**
        val filesDir = File(root, "files")
        if (filesDir.exists() && filesDir.isDirectory) {
            filesDir.walkTopDown()
                .filter { it.isFile && !it.name.startsWith(".pata_tmp_") && !it.name.startsWith(".") }
                .sortedBy { it.path }
                .forEach { file ->
                    try {
                        val (_, relPath) = FileSafety.safeResolveVaultPath(root, file.path)
                        val ext = file.extension.let { if (it.isEmpty()) "" else ".${it.lowercase()}" }
                        filesByRelPath[relPath] = FileResource(
                            path = relPath,
                            name = file.name,
                            ext = ext,
                            size = file.length(),
                            modTimeMillis = file.lastModified()
                        )
                    } catch (e: Exception) {
                        corruptedFiles[file.path] = "${file.name}: ${e.message ?: "路径越界"}"
                    }
                }
        }

        return publishStateLocked()
    }

    private fun scanMarkdownDir(
        root: File,
        dir: File,
        recursive: Boolean,
        handler: (File, String) -> Unit
    ) {
        if (!dir.exists() || !dir.isDirectory) return
        val files = if (recursive) {
            dir.walkTopDown()
                .filter { it.isFile && it.extension.equals("md", ignoreCase = true) && !it.name.startsWith(".pata_tmp_") }
                .sortedBy { it.path }
                .toList()
        } else {
            dir.listFiles()
                ?.filter { it.isFile && it.extension.equals("md", ignoreCase = true) && !it.name.startsWith(".pata_tmp_") }
                ?.sortedBy { it.path }
                .orEmpty()
        }

        for (file in files) {
            val relPath = try {
                FileSafety.safeResolveVaultPath(root, file.path).second
            } catch (e: Exception) {
                corruptedFiles[file.path] = "${file.name}: ${e.message ?: "路径越界"}"
                continue
            }
            handler(file, relPath)
        }
    }

    private fun publishStateLocked(): VaultHealth {
        _tasks.value = tasksById.values.sortedWith(
            compareByDescending<Task> { it.createdAt }.thenBy { it.id }
        )
        _notes.value = notesById.values.sortedWith(
            compareByDescending<Note> { it.updatedAt }
                .thenByDescending { it.createdAt }
                .thenBy { it.id }
        )
        _notebooks.value = computeAllNotebookNamesLocked()
        _files.value = filesByRelPath.values.sortedBy { it.path }

        val danglingRefs = computeDanglingRefsLocked()
        val health = VaultHealth(
            vaultPath = vaultRoot?.absolutePath,
            isConfigured = vaultRoot != null,
            parseErrors = corruptedFiles.values.toList(),
            danglingRefs = danglingRefs
        )
        _health.value = health
        return health
    }

    private fun computeDanglingRefsLocked(): List<DanglingRef> {
        val dangling = mutableListOf<DanglingRef>()

        for (plan in dayPlansByDate.values) {
            val planRel = "plans/${UlidGenerator.formatDayPlanFilename(plan.date)}"
            for (tid in plan.taskIds) {
                if (!tasksById.containsKey(tid)) {
                    dangling.add(
                        DanglingRef(
                            sourceType = EntityType.DAY_PLAN,
                            sourceId = plan.dateKey,
                            sourcePath = planRel,
                            targetType = EntityType.TASK,
                            targetId = tid,
                            reason = "DayPlan 引用的任务不存在"
                        )
                    )
                }
            }
            for (act in plan.activities) {
                for ((name, nid) in act.noteRefs) {
                    if (!notesById.containsKey(nid)) {
                        dangling.add(
                            DanglingRef(
                                sourceType = EntityType.ACTIVITY,
                                sourceId = act.id,
                                sourcePath = planRel,
                                targetType = EntityType.NOTE,
                                targetId = nid,
                                reason = "Activity 引用 [[$name]] 绑定的笔记已删除"
                            )
                        )
                    }
                }
            }
        }

        for (task in tasksById.values) {
            val taskRel = taskRelPathLocked(task.id)
            for (nid in task.noteIds) {
                if (!notesById.containsKey(nid)) {
                    dangling.add(
                        DanglingRef(
                            sourceType = EntityType.TASK,
                            sourceId = task.id,
                            sourcePath = taskRel,
                            targetType = EntityType.NOTE,
                            targetId = nid,
                            reason = "Task 显式关联的笔记不存在"
                        )
                    )
                }
            }
            for ((name, nid) in task.noteRefs) {
                if (!notesById.containsKey(nid)) {
                    dangling.add(
                        DanglingRef(
                            sourceType = EntityType.TASK,
                            sourceId = task.id,
                            sourcePath = taskRel,
                            targetType = EntityType.NOTE,
                            targetId = nid,
                            reason = "Task 描述引用 [[$name]] 绑定的笔记已删除"
                        )
                    )
                }
            }
            for (act in task.activities) {
                for ((name, nid) in act.noteRefs) {
                    if (!notesById.containsKey(nid)) {
                        dangling.add(
                            DanglingRef(
                                sourceType = EntityType.ACTIVITY,
                                sourceId = act.id,
                                sourcePath = taskRel,
                                targetType = EntityType.NOTE,
                                targetId = nid,
                                reason = "Task Activity 引用 [[$name]] 绑定的笔记已删除"
                            )
                        )
                    }
                }
            }
        }

        return dangling
    }

    private fun writeTaskLocked(file: File, task: Task): Task {
        val markdown = FrontmatterCodec.serializeTask(task)
        val newBaseline = FileSafety.safeWrite(
            targetFile = file,
            bytes = markdown.toByteArray(Charsets.UTF_8),
            baseline = task.baseline
        )
        return task.copy(
            body = ActivityCodec.formatActivities(task.activities),
            baseline = newBaseline
        )
    }

    private fun writeNoteLocked(file: File, note: Note): Note {
        val markdown = FrontmatterCodec.serializeNote(note)
        val newBaseline = FileSafety.safeWrite(
            targetFile = file,
            bytes = markdown.toByteArray(Charsets.UTF_8),
            baseline = note.baseline
        )
        return note.copy(baseline = newBaseline)
    }

    private fun writeDayPlanLocked(file: File, plan: DayPlan): DayPlan {
        val markdown = FrontmatterCodec.serializeDayPlan(plan)
        val newBaseline = FileSafety.safeWrite(
            targetFile = file,
            bytes = markdown.toByteArray(Charsets.UTF_8),
            baseline = plan.baseline
        )
        return plan.copy(
            body = ActivityCodec.formatActivities(plan.activities),
            baseline = newBaseline
        )
    }

    private fun addTaskToDayPlanLocked(root: File, date: LocalDate, taskId: String) {
        val relPath = "plans/${UlidGenerator.formatDayPlanFilename(date)}"
        val (file, _) = FileSafety.safeResolveVaultPath(root, relPath)
        assertNotCorrupted(file)

        val existing = dayPlansByDate[date] ?: DayPlan(date = date)
        if (existing.taskIds.contains(taskId)) return
        val updated = existing.copy(taskIds = existing.taskIds + taskId)
        val saved = writeDayPlanLocked(file, updated)
        dayPlansByDate[date] = saved
        dayPlanPathsByDate[date] = file
    }

    private fun assertNotCorrupted(file: File) {
        val root = vaultRoot ?: return
        val relPath = try {
            FileSafety.safeResolveVaultPath(root, file.path).second
        } catch (_: Exception) {
            file.path
        }
        val err = corruptedFiles[relPath]
        if (err != null) {
            throw VaultException.ParseError(relPath, "文件已损坏隔离，禁止结构化写入: $err")
        }
    }

    private fun readNotebookCatalogLocked(root: File) {
        val (file, relPath) = FileSafety.safeResolveVaultPath(root, ".pata/notebooks.json")
        if (!file.exists()) return
        try {
            val (baseline, bytes) = FileSafety.readBaseline(file)
            val json = JsonUtil.parseObject(bytes.toString(Charsets.UTF_8))
            val arr = json["notebooks"] as? List<*> ?: emptyList<Any?>()
            for (item in arr) {
                val name = item?.toString()?.trim().orEmpty()
                if (name.isNotEmpty()) {
                    catalogNotebooks.add(name)
                }
            }
            notebookCatalogBaseline = baseline
        } catch (e: Exception) {
            corruptedFiles[relPath] = "$relPath: 笔记本目录文件解析失败: ${e.message}"
        }
    }

    private fun writeNotebookCatalogLocked(root: File) {
        val (file, _) = FileSafety.safeResolveVaultPath(root, ".pata/notebooks.json")
        val names = computeAllNotebookNamesLocked()
        val json = JsonUtil.toJson(mapOf("notebooks" to names), pretty = true) + "\n"
        val bytes = json.toByteArray(Charsets.UTF_8)
        notebookCatalogBaseline = FileSafety.safeWrite(file, bytes, baseline = notebookCatalogBaseline)
    }

    private fun computeAllNotebookNamesLocked(): List<String> {
        val seen = linkedMapOf<String, String>()
        for (name in catalogNotebooks) {
            val trimmed = name.trim()
            if (trimmed.isNotEmpty()) {
                seen.putIfAbsent(trimmed.lowercase(), trimmed)
            }
        }
        for (note in notesById.values) {
            if (!note.draft) {
                val nb = note.notebook?.trim().orEmpty()
                if (nb.isNotEmpty()) {
                    seen.putIfAbsent(nb.lowercase(), nb)
                }
            }
        }
        return seen.values.sortedWith(String.CASE_INSENSITIVE_ORDER)
    }

    private fun validateNotebookName(raw: String): String {
        val name = raw.trim()
        if (name.isEmpty() ||
            name.length > 80 ||
            name.contains('\n') ||
            name.contains('\r') ||
            name.contains('\u0000') ||
            name.contains('/') ||
            name.contains('\\') ||
            name in reservedNotebookNames
        ) {
            throw VaultException.ValidationError(
                "notebook",
                "请输入 1–80 字的单层笔记本名称，不能使用保留名称或路径分隔符"
            )
        }
        return name
    }

    private fun sanitizeTags(tags: List<String>): List<String> {
        val out = mutableListOf<String>()
        val seen = mutableSetOf<String>()
        for (raw in tags) {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) continue
            if (trimmed.contains('#')) {
                throw VaultException.ValidationError("tags", "标签不能包含 '#': '$trimmed'")
            }
            if (seen.add(trimmed.lowercase())) {
                out.add(trimmed)
            }
        }
        return out
    }

    private fun sanitizeImportFileName(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() ||
            trimmed.contains('\u0000') ||
            trimmed.contains('/') ||
            trimmed.contains('\\') ||
            trimmed == "." ||
            trimmed == ".."
        ) {
            throw VaultException.PathEscape(raw, "非法文件名，禁止包含路径分隔符或相对路径")
        }
        return trimmed
    }

    private fun noteRelPathLocked(noteId: String): String {
        val root = vaultRoot ?: return "notes/$noteId.md"
        val file = notePathsById[noteId] ?: return "notes/$noteId.md"
        return try {
            FileSafety.safeResolveVaultPath(root, file.path).second
        } catch (_: Exception) {
            "notes/${file.name}"
        }
    }

    private fun taskRelPathLocked(taskId: String): String {
        val root = vaultRoot ?: return "tasks/$taskId.md"
        val file = taskPathsById[taskId] ?: return "tasks/$taskId.md"
        return try {
            FileSafety.safeResolveVaultPath(root, file.path).second
        } catch (_: Exception) {
            "tasks/${file.name}"
        }
    }
}
