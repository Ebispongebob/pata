package com.pata.android.core.model

import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter

/**
 * 阶段 14 操作来源常量：仅允许 "agent" 或 null（省略表示「我」）。
 */
const val SOURCE_AGENT: String = "agent"

/**
 * 顶层实体与索引类型，严格对齐 docs/02-foundation/schema.md。
 */
enum class EntityType(val rawValue: String) {
    TASK("task"),
    NOTE("note"),
    DAY_PLAN("day_plan"),
    ACTIVITY("activity"),
    FILE("file");

    companion object {
        fun fromRaw(raw: String): EntityType? = entries.firstOrNull { it.rawValue == raw }
    }
}

/**
 * 极简两态任务状态（D29）：仅 todo / done。
 * 历史存量 doing 读取时平滑规整为 TODO。
 */
enum class TaskStatus(val rawValue: String) {
    TODO("todo"),
    DONE("done");

    companion object {
        fun fromRaw(raw: String): TaskStatus? = when (raw.trim().lowercase()) {
            "todo", "doing" -> TODO
            "done" -> DONE
            else -> null
        }
    }
}

enum class StatusEventAction(val rawValue: String) {
    COMPLETED("completed"),
    REOPENED("reopened");

    companion object {
        fun fromRaw(raw: String): StatusEventAction? = entries.firstOrNull { it.rawValue == raw }
    }
}

data class StatusEvent(
    val action: StatusEventAction,
    val at: OffsetDateTime,
    val by: String? = null
)

/**
 * 文件乐观并发基线，不落盘、不对外暴露。
 */
data class FileBaseline(
    val path: String,
    val hash: String,
    val modTimeMillis: Long
)

/**
 * 内嵌 Activity 子记录，归属于 Task 或 DayPlan 文件的 Body。
 * - id: 全局唯一稳定的 `a-` + 小写 ULID
 * - at: 带时区 RFC 3339 时间戳
 * - by: 仅 "agent" 或 null
 * - tags: 本 Activity 自有标签（不带 `#`）
 * - noteRefs: 本 Activity 局部的 `[[名称]] -> Note ID` 绑定
 * - taskId: 当归属于 Task 时由索引填充所属 Task ID；独立 Today Activity 为 null
 * - extra: 保留合法未知 YAML 元数据（键 -> YAML 片段）
 */
data class Activity(
    val id: String,
    val at: OffsetDateTime,
    val by: String? = null,
    val tags: List<String> = emptyList(),
    val noteRefs: Map<String, String> = emptyMap(),
    val body: String = "",
    val taskId: String? = null,
    val extra: Map<String, String> = emptyMap()
)

/**
 * 顶层 Task 实体（存储于 vault/tasks/ 下的 Markdown 文件）。
 * - description 位于 Frontmatter，纯文本（仅识别 [[名称]] 与文件链接）
 * - body / activities 仅存内嵌 Activity 块
 */
data class Task(
    val id: String,
    val title: String,
    val description: String = "",
    val status: TaskStatus = TaskStatus.TODO,
    val completedAt: OffsetDateTime? = null,
    val due: LocalDate? = null,
    val tags: List<String> = emptyList(),
    val noteIds: List<String> = emptyList(),
    val noteRefs: Map<String, String> = emptyMap(),
    val createdAt: OffsetDateTime,
    val createdBy: String? = null,
    val updatedAt: OffsetDateTime,
    val statusEvents: List<StatusEvent> = emptyList(),
    val extra: Map<String, String> = emptyMap(),
    val body: String = "",
    val activities: List<Activity> = emptyList(),
    val baseline: FileBaseline? = null
)

/**
 * 顶层 Note 实体（存储于 vault/notes/ 下的 Markdown 文件），同时承载正式笔记、草稿与只读逐字稿。
 * - 仅显式 draft == true 为草稿；缺省/false 均为正式笔记
 * - 当且仅当 audioTranscript == true 且 audioFile 非空时为自动生成的只读逐字稿 Note
 */
data class Note(
    val id: String,
    val draft: Boolean = false,
    val title: String = "",
    val tags: List<String> = emptyList(),
    val notebook: String? = null,
    val audioFile: String? = null,
    val audioTranscript: Boolean = false,
    val createdAt: OffsetDateTime,
    val createdBy: String? = null,
    val updatedAt: OffsetDateTime,
    val extra: Map<String, String> = emptyMap(),
    val body: String = "",
    val baseline: FileBaseline? = null
) {
    /**
     * 阶段 11 只读边界：仅自动生成的逐字稿 Note 正文只读；普通 Note 即使含 MP3 仍可编辑。
     */
    val isReadOnlyTranscript: Boolean
        get() = audioTranscript && !audioFile.isNullOrBlank()
}

/**
 * 顶层 DayPlan 实体（存储于 vault/plans/YYYY-MM-DD.md）。
 * - taskIds 为当日有序计划任务 ID（去重），与 Task.due 严格独立
 * - activities 为本日期拥有的独立 Today Activity
 */
data class DayPlan(
    val date: LocalDate,
    val taskIds: List<String> = emptyList(),
    val extra: Map<String, String> = emptyMap(),
    val body: String = "",
    val activities: List<Activity> = emptyList(),
    val baseline: FileBaseline? = null
) {
    val dateKey: String
        get() = date.format(DateTimeFormatter.ISO_LOCAL_DATE)
}

/**
 * Vault files/ 下的普通二进制/文档资源，无 Frontmatter、无 File ID。
 */
data class FileResource(
    val path: String,
    val name: String,
    val ext: String,
    val size: Long,
    val modTimeMillis: Long
)

/**
 * Today 时间线聚合条目：按 Activity/事件本地日期聚合，支持倒序（Today）或正序（Task 详情）。
 */
sealed interface TimelineItem {
    val id: String
    val at: OffsetDateTime
    val by: String?

    data class TaskCreated(
        override val id: String,
        val taskId: String,
        val taskTitle: String,
        override val at: OffsetDateTime,
        override val by: String? = null
    ) : TimelineItem

    data class TaskStatusChanged(
        override val id: String,
        val taskId: String,
        val taskTitle: String,
        val action: StatusEventAction,
        override val at: OffsetDateTime,
        override val by: String? = null
    ) : TimelineItem

    data class TaskActivityItem(
        override val id: String,
        val taskId: String,
        val taskTitle: String,
        val activity: Activity,
        val effectiveTags: List<String>
    ) : TimelineItem {
        override val at: OffsetDateTime get() = activity.at
        override val by: String? get() = activity.by
    }

    data class DayActivityItem(
        override val id: String,
        val date: LocalDate,
        val activity: Activity
    ) : TimelineItem {
        override val at: OffsetDateTime get() = activity.at
        override val by: String? get() = activity.by
    }
}

/**
 * 全局标签概览项（大小写不敏感聚合，保留首次出现的原始写法）。
 */
data class TagSummary(
    val name: String,
    val taskCount: Int,
    val noteCount: Int,
    val activityCount: Int
) {
    val key: String get() = name.lowercase()
    val totalCount: Int get() = taskCount + noteCount + activityCount
}

/**
 * 按标签过滤得到的全局聚合结果。
 */
data class TagAggregateResult(
    val tagName: String,
    val tasks: List<Task>,
    val notes: List<Note>,
    val activities: List<TimelineItem>
)

/**
 * 全局混合搜索命中项（覆盖 Task / Note / 草稿 / Activity / File 文件名）。
 */
data class SearchResultItem(
    val type: EntityType,
    val id: String,
    val title: String,
    val path: String,
    val time: OffsetDateTime,
    val status: TaskStatus? = null,
    val snippet: String? = null,
    val taskId: String? = null,
    val planDate: LocalDate? = null,
    val isDraft: Boolean = false
)

/**
 * `[[` 统一选择候选：同时支持已有正式 Note（不含草稿）与 files/ 下已有文件。
 */
sealed interface LinkCandidate {
    val displayName: String
    val relativePath: String

    data class NoteCandidate(
        val noteId: String,
        override val displayName: String,
        override val relativePath: String,
        val isDuplicateTitle: Boolean = false
    ) : LinkCandidate

    data class FileCandidate(
        override val displayName: String,
        override val relativePath: String,
        val ext: String
    ) : LinkCandidate
}

/**
 * Note 底部「被引用」来源，按 Note / Task 稳定 ID 去重。
 */
data class LinkSource(
    val type: EntityType,
    val id: String,
    val title: String,
    val path: String
)

data class DanglingRef(
    val sourceType: EntityType,
    val sourceId: String,
    val sourcePath: String,
    val targetType: EntityType,
    val targetId: String,
    val reason: String
)

data class VaultHealth(
    val vaultPath: String?,
    val isConfigured: Boolean,
    val parseErrors: List<String> = emptyList(),
    val danglingRefs: List<DanglingRef> = emptyList()
) {
    val hasIssues: Boolean
        get() = parseErrors.isNotEmpty() || danglingRefs.isNotEmpty()
}

/**
 * 删除 Task 的结果：遵循阶段 8 轻量最终一致性，记录是否有 DayPlan 清理失败项以便幂等修复。
 */
data class DeleteTaskResult(
    val deletedTaskId: String,
    val cleanedPlanDates: List<LocalDate> = emptyList(),
    val failedPlanCleanups: Map<LocalDate, String> = emptyMap()
)

sealed class VaultException(message: String, cause: Throwable? = null) : Exception(message, cause) {
    class VaultNotConfigured(message: String = "尚未配置 Vault 目录") : VaultException(message)
    class FileConflict(val path: String, message: String = "文件已被外部修改，请刷新后重试") : VaultException(message)
    class ParseError(val path: String, message: String) : VaultException(message)
    class ValidationError(val field: String, message: String) : VaultException(message)
    class PathEscape(val targetPath: String, message: String = "路径越界，禁止访问 Vault 外部路径") : VaultException(message)
    class ReadOnlyTranscript(val noteId: String, message: String = "自动生成的逐字稿正文为只读，仅可修改标题与标签") : VaultException(message)
    class EntityNotFound(val entityType: EntityType, val id: String) : VaultException("未找到 ${entityType.rawValue}: $id")
}

// ---------- 设置与外观（阶段 10） ----------

enum class ThemeMode(val rawValue: String) {
    SYSTEM("system"),
    LIGHT("light"),
    DARK("dark");

    companion object {
        fun fromRaw(raw: String?): ThemeMode = entries.firstOrNull { it.rawValue == raw } ?: SYSTEM
    }
}

/**
 * 主题强调色偏好：null 或空串表示跟随系统 Accent；6 位 HEX（如 "#27836B"）表示预设或自定义色。
 */
data class AppSettings(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val accentColorHex: String? = null,
    val vaultPath: String? = null,
    val asrApiKeyConfigured: Boolean = false
)

// ---------- 语音转写与播放器（阶段 10 / 11） ----------

object AsrConstants {
    const val PROVIDER_NAME: String = "阿里云百炼"
    const val MODEL_NAME: String = "qwen-audio-3.1-asr-flash-filetrans"
    const val REGION_NAME: String = "华北2（北京）"
    const val BASE_URL: String = "https://dashscope.aliyuncs.com"
    const val API_KEY_HELP_URL: String = "https://bailian.console.aliyun.com/?apiKey=1"
    const val MAX_RECOMMENDED_DURATION_MS: Long = 2L * 60L * 60L * 1000L
}

data class AsrSentence(
    val beginTimeMs: Long,
    val endTimeMs: Long,
    val text: String,
    val speakerId: Int
)

enum class AsrTaskState(val rawValue: String) {
    IDLE("idle"),
    UPLOADING("uploading"),
    TRANSCRIBING("transcribing"),
    WRITING("writing"),
    PENDING_CONFIRMATION("pending_confirmation"),
    COMPLETED("completed"),
    FAILED("failed")
}

data class AsrTaskStatus(
    val noteId: String,
    val state: AsrTaskState,
    val stageMessage: String,
    val error: String? = null,
    val warning: String? = null,
    val candidateTranscript: String? = null,
    val updatedAt: Instant = Instant.now()
)

object AsrFormatter {
    fun formatMilliseconds(ms: Long): String {
        val safeMs = ms.coerceAtLeast(0L)
        val totalSeconds = safeMs / 1000L
        val millis = safeMs % 1000L
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L
        return String.format("%02d:%02d:%02d.%03d", hours, minutes, seconds, millis)
    }

    fun parseMilliseconds(raw: String): Long? {
        var str = raw.trim()
        if (str.startsWith("#t=")) {
            str = str.removePrefix("#t=")
        }
        val parts = str.split(":")
        if (parts.size != 3) return null
        val hours = parts[0].toLongOrNull() ?: return null
        val minutes = parts[1].toLongOrNull() ?: return null
        val secParts = parts[2].split(".")
        val seconds = secParts[0].toLongOrNull() ?: return null
        val millis = if (secParts.size > 1) {
            val frac = secParts[1].take(3)
            val parsed = frac.toLongOrNull() ?: return null
            when (frac.length) {
                1 -> parsed * 100L
                2 -> parsed * 10L
                else -> parsed
            }
        } else {
            0L
        }
        return ((hours * 3600L + minutes * 60L + seconds) * 1000L) + millis
    }

    fun formatTranscript(sentences: List<AsrSentence>): String {
        return sentences.joinToString("\n\n") { sentence ->
            val ts = formatMilliseconds(sentence.beginTimeMs)
            val speaker = if (sentence.speakerId > 0) "说话人 ${sentence.speakerId}" else "说话人"
            "[$ts](#t=$ts) $speaker\n\n${sentence.text}"
        }
    }
}

data class AudioPlaybackState(
    val audioPath: String? = null,
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val error: String? = null
)

// ---------- 共用快速创建与末尾 #标签 解析（D22） ----------

data class ParsedQuickTask(
    val title: String,
    val tags: List<String>
)

object QuickTaskParser {
    /**
     * D22 规则：仅提取末尾连续的 `#标签`，标题在前、标签在后；中间出现的 `#xxx` 保留为标题原文。
     */
    fun parse(rawInput: String): ParsedQuickTask {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) return ParsedQuickTask("", emptyList())

        val tokens = trimmed.split(Regex("\\s+")).toMutableList()
        val extractedTags = mutableListOf<String>()

        while (tokens.isNotEmpty()) {
            val last = tokens.last()
            if (last.startsWith("#") && last.length > 1 && !last.substring(1).contains("#")) {
                extractedTags.add(last.substring(1))
                tokens.removeAt(tokens.lastIndex)
            } else {
                break
            }
        }

        val title = tokens.joinToString(" ").trim()
        if (title.isEmpty()) {
            return ParsedQuickTask(trimmed, emptyList())
        }
        val deduplicatedTags = extractedTags.asReversed().distinctBy { it.lowercase() }
        return ParsedQuickTask(title = title, tags = deduplicatedTags)
    }
}
