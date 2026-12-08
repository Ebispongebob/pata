package com.pata.android.core.contract

import com.pata.android.core.model.Activity
import com.pata.android.core.model.DayPlan
import com.pata.android.core.model.DeleteTaskResult
import com.pata.android.core.model.FileResource
import com.pata.android.core.model.LinkCandidate
import com.pata.android.core.model.LinkSource
import com.pata.android.core.model.Note
import com.pata.android.core.model.SearchResultItem
import com.pata.android.core.model.TagAggregateResult
import com.pata.android.core.model.TagSummary
import com.pata.android.core.model.Task
import com.pata.android.core.model.TaskStatus
import com.pata.android.core.model.TimelineItem
import com.pata.android.core.model.VaultHealth
import kotlinx.coroutines.flow.StateFlow
import java.io.InputStream
import java.time.LocalDate

/**
 * Pata Core Vault 引擎唯一稳定契约。
 * 真实实现由 `com.pata.android.core.engine` 独占提供，必须保证与 macOS Vault 100% 互通。
 */
interface VaultEngine {
    val health: StateFlow<VaultHealth>
    val tasks: StateFlow<List<Task>>
    val notes: StateFlow<List<Note>>
    val notebooks: StateFlow<List<String>>
    val files: StateFlow<List<FileResource>>

    /** 打开/切换单个 Vault 并执行全量扫描。 */
    suspend fun openVault(vaultPath: String): Result<VaultHealth>

    /** 重新扫描当前 Vault，从磁盘重建内存索引。 */
    suspend fun rescan(): Result<VaultHealth>

    /** 幂等清理 DayPlan 中的悬空任务引用。 */
    suspend fun repairDanglingDayPlanRefs(): Result<Int>

    // ---------- Task ----------

    suspend fun getTask(taskId: String): Task?

    suspend fun createTask(
        title: String,
        description: String = "",
        due: LocalDate? = null,
        tags: List<String> = emptyList(),
        noteIds: List<String> = emptyList(),
        noteRefs: Map<String, String> = emptyMap(),
        planDate: LocalDate? = null
    ): Result<Task>

    suspend fun updateTask(
        taskId: String,
        title: String,
        description: String,
        due: LocalDate?,
        tags: List<String>,
        noteIds: List<String>,
        noteRefs: Map<String, String>
    ): Result<Task>

    suspend fun setTaskStatus(taskId: String, status: TaskStatus): Result<Task>

    /**
     * 删除 Task（连同其文件内所有 Activity 一起删除），并清理所有 DayPlan 的 task_ids。
     */
    suspend fun deleteTask(taskId: String): Result<DeleteTaskResult>

    // ---------- DayPlan & Today Timeline ----------

    suspend fun getDayPlan(date: LocalDate): DayPlan

    /** 更新当日有序计划任务 ID（不触碰该日期文件内的独立 Activity）。 */
    suspend fun updateDayPlanTaskIds(date: LocalDate, taskIds: List<String>): Result<DayPlan>

    /** 聚合指定日期的 Today 时间线（Task 创建/状态变化 + Task Activity + 独立 Today Activity，按倒序）。 */
    suspend fun getDayTimeline(date: LocalDate): List<TimelineItem>

    // ---------- Activity（内嵌于 Task 或 DayPlan） ----------

    suspend fun appendTaskActivity(
        taskId: String,
        body: String,
        tags: List<String> = emptyList(),
        noteRefs: Map<String, String> = emptyMap()
    ): Result<Activity>

    suspend fun appendDayActivity(
        date: LocalDate,
        body: String,
        tags: List<String> = emptyList(),
        noteRefs: Map<String, String> = emptyMap()
    ): Result<Activity>

    suspend fun updateActivity(
        activityId: String,
        body: String,
        tags: List<String>,
        noteRefs: Map<String, String>
    ): Result<Activity>

    suspend fun deleteActivity(activityId: String): Result<Unit>

    // ---------- Note / Draft / Transcript ----------

    suspend fun getNote(noteId: String): Note?

    suspend fun createDraft(body: String): Result<Note>

    suspend fun createNote(
        title: String,
        body: String = "",
        tags: List<String> = emptyList(),
        notebook: String? = null
    ): Result<Note>

    /**
     * 阶段 11：导入 MP3 后立即创建关联该音频的只读逐字稿 Note（正文初始为空）。
     */
    suspend fun createAudioTranscriptNote(
        title: String,
        audioVaultRelativePath: String,
        notebook: String? = null
    ): Result<Note>

    suspend fun updateNote(
        noteId: String,
        title: String,
        body: String,
        tags: List<String>,
        notebook: String? = null
    ): Result<Note>

    /**
     * 阶段 11：仅允许 ASR 引擎在用户确认或首次写入时替换逐字稿只读正文，保留最新标题/标签/音频关联。
     */
    suspend fun writeTranscriptBody(noteId: String, transcriptBody: String): Result<Note>

    /**
     * 阶段 16：草稿原地单向转为正式笔记（不改变 ID、文件路径、createdAt、createdBy、正文）。
     */
    suspend fun promoteDraftToNote(
        noteId: String,
        title: String,
        tags: List<String> = emptyList(),
        notebook: String? = null
    ): Result<Note>

    suspend fun deleteNote(noteId: String): Result<Unit>

    // ---------- 单层笔记本（阶段 16 补充） ----------

    suspend fun createNotebook(name: String): Result<List<String>>
    suspend fun renameNotebook(oldName: String, newName: String): Result<List<String>>
    suspend fun deleteNotebook(name: String): Result<List<String>>
    suspend fun moveNoteToNotebook(noteId: String, notebook: String?): Result<Note>

    // ---------- Files / Links / Search / Tags ----------

    /** 复制外部文件到 vault/files/（不覆盖同名文件），返回新文件资源。 */
    suspend fun importFile(fileName: String, inputStream: InputStream): Result<FileResource>

    /** 计算从宿主（Note / Task / DayPlan）指向 vault/files/ 资源的标准 Markdown 相对链接。 */
    suspend fun buildRelativeFileMarkdownLink(
        hostType: com.pata.android.core.model.EntityType,
        hostId: String,
        fileResource: FileResource
    ): Result<String>

    /** 统一 `[[` 候选查询（返回正式 Note 与 FileResource，不包含草稿）。 */
    suspend fun queryLinkCandidates(query: String): List<LinkCandidate>

    /** 查询指向某篇 Note 的去重被引用来源（按 Note/Task 稳定 ID 去重）。 */
    suspend fun getNoteBacklinks(noteId: String): List<LinkSource>

    /**
     * 解析纯文本中的 `[[name]]` 引用：
     * 已绑定 noteRefs 时仅认绑定 ID，目标缺失返回 null（绝不按标题回退）。
     */
    suspend fun resolveNoteRef(name: String, noteRefs: Map<String, String>): Note?

    /** 全局混合搜索（Task / Note / 草稿 / Activity / File 文件名）。 */
    suspend fun searchAll(query: String): List<SearchResultItem>

    /** 全局标签概览（大小写不敏感聚合）。 */
    suspend fun getTagOverview(): List<TagSummary>

    /** 按标签查询全部关联 Task / Note / Activity（Task Activity 动态继承父 Task 标签）。 */
    suspend fun listByTag(tagName: String): TagAggregateResult
}
