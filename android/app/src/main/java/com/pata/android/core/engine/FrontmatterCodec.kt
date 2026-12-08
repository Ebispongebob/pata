package com.pata.android.core.engine

import com.pata.android.core.model.DayPlan
import com.pata.android.core.model.EntityType
import com.pata.android.core.model.FileBaseline
import com.pata.android.core.model.Note
import com.pata.android.core.model.SOURCE_AGENT
import com.pata.android.core.model.StatusEvent
import com.pata.android.core.model.StatusEventAction
import com.pata.android.core.model.Task
import com.pata.android.core.model.TaskStatus
import com.pata.android.core.model.VaultException
import java.io.File
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId

/**
 * 顶层实体（Task / Note / DayPlan）的 Markdown + YAML Frontmatter 编解码器。
 * 严格遵循 docs/02-foundation/schema.md，保留所有合法未知 YAML 字段与 Note 末尾空白。
 */
object FrontmatterCodec {
    sealed interface ParsedEntity {
        data class TaskEntity(val task: Task) : ParsedEntity
        data class NoteEntity(val note: Note) : ParsedEntity
        data class DayPlanEntity(val dayPlan: DayPlan) : ParsedEntity
    }

    data class SplitResult(
        val yaml: String?,
        val body: String,
        val hasFrontmatter: Boolean
    )

    private val taskKnownKeys = setOf(
        "type", "id", "title", "description", "status", "completed_at", "due",
        "tags", "note_ids", "note_refs", "created_at", "created_by", "updated_at", "status_events"
    )

    private val noteKnownKeys = setOf(
        "type", "id", "draft", "title", "tags", "notebook", "audio_file", "audio_transcript",
        "created_at", "created_by", "updated_at"
    )

    private val dayPlanKnownKeys = setOf("type", "date", "task_ids")

    fun splitFrontmatter(content: String, filePath: String = ""): SplitResult {
        val stripped = if (content.startsWith("\uFEFF")) content.substring(1) else content
        if (!stripped.trimStart().startsWith("---")) {
            return SplitResult(yaml = null, body = stripped, hasFrontmatter = false)
        }

        val normalized = stripped.replace("\r\n", "\n")
        val lines = normalized.split("\n")
        if (lines.isEmpty() || lines[0].trim() != "---") {
            return SplitResult(yaml = null, body = stripped, hasFrontmatter = false)
        }

        val yamlLines = mutableListOf<String>()
        var closingFound = false
        var bodyStartIdx = lines.size

        for (i in 1 until lines.size) {
            val line = lines[i]
            if (line == "---") {
                closingFound = true
                bodyStartIdx = i + 1
                break
            }
            yamlLines.add(line)
        }

        if (!closingFound) {
            throw VaultException.ParseError(filePath, "未闭合的 Frontmatter，缺少结束分隔行 '---'")
        }

        val yamlStr = yamlLines.joinToString("\n")
        var bodyStr = if (bodyStartIdx < lines.size) {
            lines.subList(bodyStartIdx, lines.size).joinToString("\n")
        } else {
            ""
        }
        // Frontmatter 与正文之间的单个分隔空行不属于正文
        if (bodyStr.startsWith("\n")) {
            bodyStr = bodyStr.substring(1)
        }
        return SplitResult(yaml = yamlStr, body = bodyStr, hasFrontmatter = true)
    }

    fun parseMarkdown(
        filePath: String,
        content: String,
        baseline: FileBaseline? = null,
        allowPlainNote: Boolean = true
    ): ParsedEntity {
        val split = splitFrontmatter(content, filePath)
        if (!split.hasFrontmatter || split.yaml == null) {
            if (!allowPlainNote) {
                throw VaultException.ParseError(filePath, "缺少必填 YAML Frontmatter")
            }
            val hashPrefix = FileSafety.computeSha256(filePath.toByteArray(Charsets.UTF_8)).take(16)
            val placeholderId = "plain-$hashPrefix"
            val title = derivePlainMarkdownTitle(split.body, filePath)
            val fallbackTime = baseline?.modTimeMillis?.let {
                OffsetDateTime.ofInstant(Instant.ofEpochMilli(it), ZoneId.systemDefault())
            } ?: OffsetDateTime.now()
            return ParsedEntity.NoteEntity(
                Note(
                    id = placeholderId,
                    draft = false,
                    title = title,
                    tags = emptyList(),
                    createdAt = fallbackTime,
                    updatedAt = fallbackTime,
                    body = split.body,
                    baseline = baseline
                )
            )
        }

        val dict = YamlCodec.loadMap(split.yaml, filePath)
        val rawType = (dict["type"] as? String)?.trim()
            ?: throw VaultException.ParseError(filePath, "Frontmatter 缺少必填字段 'type'")
        val entityType = EntityType.fromRaw(rawType)
            ?: throw VaultException.ParseError(filePath, "不支持的实体类型 '$rawType'")

        return when (entityType) {
            EntityType.TASK -> ParsedEntity.TaskEntity(parseTask(dict, split.body, filePath, baseline))
            EntityType.NOTE -> ParsedEntity.NoteEntity(parseNote(dict, split.body, filePath, baseline))
            EntityType.DAY_PLAN -> ParsedEntity.DayPlanEntity(parseDayPlan(dict, split.body, filePath, baseline))
            else -> throw VaultException.ParseError(filePath, "顶层文件不支持实体类型 '$rawType'")
        }
    }

    private fun parseTask(
        dict: Map<String, Any?>,
        body: String,
        filePath: String,
        baseline: FileBaseline?
    ): Task {
        val id = (dict["id"] as? String)?.trim().orEmpty()
        if (id.isEmpty()) {
            throw VaultException.ParseError(filePath, "Task 缺少必填字段 'id'")
        }
        val title = (dict["title"] as? String).orEmpty()
        if (title.isBlank()) {
            throw VaultException.ParseError(filePath, "Task 缺少必填字段 'title'")
        }

        val rawDescription = when (val d = dict["description"]) {
            null -> ""
            is String -> d
            else -> d.toString()
        }

        val rawStatus = (dict["status"] as? String)?.trim() ?: "todo"
        val status = TaskStatus.fromRaw(rawStatus)
            ?: throw VaultException.ParseError(filePath, "Task status 非法: '$rawStatus'")

        val completedAtRaw = dict["completed_at"]
        var completedAt = if (completedAtRaw == null) {
            null
        } else {
            YamlCodec.parseRfc3339(completedAtRaw)
                ?: throw VaultException.ParseError(filePath, "Task completed_at 时间格式非法")
        }

        val dueRaw = dict["due"]
        val due = if (dueRaw == null || (dueRaw is String && dueRaw.isBlank())) {
            null
        } else {
            YamlCodec.parseLocalDate(dueRaw)
                ?: throw VaultException.ParseError(filePath, "Task due 日期格式非法，须为 YYYY-MM-DD: '$dueRaw'")
        }

        val tags = ActivityCodec.parseStringList(dict["tags"], "tags", filePath)
        tags.forEach { tag ->
            if (tag.contains('#')) {
                throw VaultException.ParseError(filePath, "Task 标签不能包含 '#': '$tag'")
            }
        }

        val noteIds = ActivityCodec.parseStringList(dict["note_ids"], "note_ids", filePath)
        val noteRefs = ActivityCodec.parseStringMap(dict["note_refs"], "note_refs", filePath)

        val now = OffsetDateTime.now()
        val createdAt = if (dict["created_at"] != null) {
            YamlCodec.parseRfc3339(dict["created_at"])
                ?: throw VaultException.ParseError(filePath, "Task created_at 时间格式非法")
        } else {
            now
        }
        val createdBy = ActivityCodec.parseSourceField(dict["created_by"], "created_by", filePath)
        val updatedAt = if (dict["updated_at"] != null) {
            YamlCodec.parseRfc3339(dict["updated_at"])
                ?: throw VaultException.ParseError(filePath, "Task updated_at 时间格式非法")
        } else {
            createdAt
        }

        val statusEvents = mutableListOf<StatusEvent>()
        val rawEvents = dict["status_events"]
        if (rawEvents != null) {
            val eventsList = rawEvents as? List<*>
                ?: throw VaultException.ParseError(filePath, "Task status_events 必须为列表")
            for ((idx, item) in eventsList.withIndex()) {
                val evMap = item as? Map<*, *>
                    ?: throw VaultException.ParseError(filePath, "status_events[$idx] 必须为映射对象")
                val actionRaw = (evMap["action"] as? String)?.trim().orEmpty()
                val action = StatusEventAction.fromRaw(actionRaw)
                    ?: throw VaultException.ParseError(filePath, "status_events[$idx].action 非法: '$actionRaw'")
                val at = YamlCodec.parseRfc3339(evMap["at"])
                    ?: throw VaultException.ParseError(filePath, "status_events[$idx].at 时间格式非法")
                val by = ActivityCodec.parseSourceField(evMap["by"], "status_events[$idx].by", filePath)
                statusEvents.add(StatusEvent(action = action, at = at, by = by))
            }
        }

        if (status == TaskStatus.DONE && completedAt == null) {
            completedAt = statusEvents.lastOrNull { it.action == StatusEventAction.COMPLETED }?.at ?: updatedAt
        }

        val extra = linkedMapOf<String, String>()
        for ((k, v) in dict) {
            if (k !in taskKnownKeys) {
                extra[k] = YamlCodec.dumpFragment(v)
            }
        }

        val finalDesc: String
        val activities = if (body.contains(ActivityCodec.ACTIVITY_START_TAG)) {
            finalDesc = rawDescription
            ActivityCodec.parseActivities(body, filePath = filePath, taskId = id)
        } else if (rawDescription.isEmpty() && body.isNotBlank()) {
            // 兼容旧版正文存放描述的 Task
            finalDesc = body.trim()
            emptyList()
        } else {
            finalDesc = rawDescription
            ActivityCodec.parseActivities(body, filePath = filePath, taskId = id)
        }

        return Task(
            id = id,
            title = title,
            description = finalDesc,
            status = status,
            completedAt = completedAt,
            due = due,
            tags = tags,
            noteIds = noteIds,
            noteRefs = noteRefs,
            createdAt = createdAt,
            createdBy = createdBy,
            updatedAt = updatedAt,
            statusEvents = statusEvents,
            extra = extra,
            body = body,
            activities = activities,
            baseline = baseline
        )
    }

    private fun parseNote(
        dict: Map<String, Any?>,
        body: String,
        filePath: String,
        baseline: FileBaseline?
    ): Note {
        val id = (dict["id"] as? String)?.trim().orEmpty()
        if (id.isEmpty()) {
            throw VaultException.ParseError(filePath, "Note 缺少必填字段 'id'")
        }

        val draft = when (val rawDraft = dict["draft"]) {
            null -> false
            is Boolean -> rawDraft
            else -> throw VaultException.ParseError(filePath, "Note draft 字段必须为布尔值")
        }

        val title = when (val rawTitle = dict["title"]) {
            null -> ""
            is String -> rawTitle
            else -> rawTitle.toString()
        }
        if (!draft && title.isBlank()) {
            throw VaultException.ParseError(filePath, "正式 Note 缺少必填字段 'title'")
        }

        val rawNotebook = dict["notebook"]
        val notebook = when (rawNotebook) {
            null -> null
            is String -> rawNotebook.trim().ifEmpty { null }
            else -> throw VaultException.ParseError(filePath, "Note notebook 必须为字符串")
        }

        val tags = ActivityCodec.parseStringList(dict["tags"], "tags", filePath)
        tags.forEach { tag ->
            if (tag.contains('#')) {
                throw VaultException.ParseError(filePath, "Note 标签不能包含 '#': '$tag'")
            }
        }

        val audioFile = when (val rawAudio = dict["audio_file"]) {
            null -> null
            is String -> rawAudio.trim().ifEmpty { null }
            else -> throw VaultException.ParseError(filePath, "Note audio_file 必须为字符串")
        }

        val audioTranscript = when (val rawTrans = dict["audio_transcript"]) {
            null -> false
            is Boolean -> rawTrans
            else -> throw VaultException.ParseError(filePath, "Note audio_transcript 必须为布尔值")
        }

        if (audioTranscript && audioFile.isNullOrBlank()) {
            throw VaultException.ParseError(filePath, "audio_transcript 为 true 时必须指定有效的 audio_file")
        }
        if (audioFile != null) {
            val normalizedAudio = audioFile.replace('\\', '/')
            if (normalizedAudio.startsWith("/") || normalizedAudio.startsWith("../") || normalizedAudio == "..") {
                throw VaultException.ParseError(filePath, "audio_file 必须为合法 Vault 相对路径: '$audioFile'")
            }
        }

        val now = OffsetDateTime.now()
        val createdAt = if (dict["created_at"] != null) {
            YamlCodec.parseRfc3339(dict["created_at"])
                ?: throw VaultException.ParseError(filePath, "Note created_at 时间格式非法")
        } else {
            now
        }
        val createdBy = ActivityCodec.parseSourceField(dict["created_by"], "created_by", filePath)
        val updatedAt = if (dict["updated_at"] != null) {
            YamlCodec.parseRfc3339(dict["updated_at"])
                ?: throw VaultException.ParseError(filePath, "Note updated_at 时间格式非法")
        } else {
            createdAt
        }

        val extra = linkedMapOf<String, String>()
        for ((k, v) in dict) {
            if (k !in noteKnownKeys) {
                extra[k] = YamlCodec.dumpFragment(v)
            }
        }

        return Note(
            id = id,
            draft = draft,
            title = title,
            tags = tags,
            notebook = notebook,
            audioFile = audioFile,
            audioTranscript = audioTranscript,
            createdAt = createdAt,
            createdBy = createdBy,
            updatedAt = updatedAt,
            extra = extra,
            body = body,
            baseline = baseline
        )
    }

    private fun parseDayPlan(
        dict: Map<String, Any?>,
        body: String,
        filePath: String,
        baseline: FileBaseline?
    ): DayPlan {
        val date = YamlCodec.parseLocalDate(dict["date"])
            ?: throw VaultException.ParseError(filePath, "DayPlan 缺少合法日期 'date' (YYYY-MM-DD)")

        val taskIds = ActivityCodec.parseStringList(dict["task_ids"], "task_ids", filePath)
        val seen = mutableSetOf<String>()
        for ((idx, tid) in taskIds.withIndex()) {
            val trimmed = tid.trim()
            if (trimmed.isEmpty()) {
                throw VaultException.ParseError(filePath, "DayPlan task_ids[$idx] 不能为空")
            }
            if (!seen.add(trimmed)) {
                throw VaultException.ParseError(filePath, "DayPlan task_ids 存在重复 Task ID '$trimmed'")
            }
        }

        val extra = linkedMapOf<String, String>()
        for ((k, v) in dict) {
            if (k !in dayPlanKnownKeys) {
                extra[k] = YamlCodec.dumpFragment(v)
            }
        }

        val activities = ActivityCodec.parseActivities(body, filePath = filePath, taskId = null)

        return DayPlan(
            date = date,
            taskIds = taskIds,
            extra = extra,
            body = body,
            activities = activities,
            baseline = baseline
        )
    }

    fun serializeTask(task: Task): String {
        validateSource(task.createdBy, "created_by")
        if (task.id.isBlank()) throw VaultException.ValidationError("id", "Task id 不能为空")
        if (task.title.isBlank()) throw VaultException.ValidationError("title", "任务标题不能为空")
        task.tags.forEach { tag ->
            if (tag.contains('#')) throw VaultException.ValidationError("tags", "标签不能包含 '#': '$tag'")
        }
        task.statusEvents.forEachIndexed { idx, ev ->
            validateSource(ev.by, "status_events[$idx].by")
        }

        val map = linkedMapOf<String, Any?>()
        map["type"] = EntityType.TASK.rawValue
        map["id"] = task.id
        map["title"] = task.title
        if (task.description.isNotEmpty()) {
            map["description"] = task.description
        }
        map["status"] = task.status.rawValue
        map["completed_at"] = task.completedAt?.let { YamlCodec.formatRfc3339(it) }
        map["due"] = task.due?.let { YamlCodec.formatLocalDate(it) }
        if (task.tags.isNotEmpty()) {
            map["tags"] = task.tags
        }
        if (task.noteIds.isNotEmpty()) {
            map["note_ids"] = task.noteIds
        }
        if (task.noteRefs.isNotEmpty()) {
            map["note_refs"] = task.noteRefs
        }
        map["created_at"] = YamlCodec.formatRfc3339(task.createdAt)
        if (!task.createdBy.isNullOrBlank()) {
            map["created_by"] = task.createdBy
        }
        map["updated_at"] = YamlCodec.formatRfc3339(task.updatedAt)
        if (task.statusEvents.isNotEmpty()) {
            map["status_events"] = task.statusEvents.map { ev ->
                val evMap = linkedMapOf<String, Any?>()
                evMap["action"] = ev.action.rawValue
                evMap["at"] = YamlCodec.formatRfc3339(ev.at)
                if (!ev.by.isNullOrBlank()) {
                    evMap["by"] = ev.by
                }
                evMap
            }
        }
        appendExtra(map, task.extra)

        val body = ActivityCodec.formatActivities(task.activities)
        return assembleDocument(map, body, preserveBodyTrailingWhitespace = false)
    }

    fun serializeNote(note: Note): String {
        validateSource(note.createdBy, "created_by")
        if (note.id.isBlank()) throw VaultException.ValidationError("id", "Note id 不能为空")
        if (!note.draft && note.title.isBlank()) {
            throw VaultException.ValidationError("title", "正式笔记标题不能为空")
        }
        note.tags.forEach { tag ->
            if (tag.contains('#')) throw VaultException.ValidationError("tags", "标签不能包含 '#': '$tag'")
        }
        if (note.audioTranscript && note.audioFile.isNullOrBlank()) {
            throw VaultException.ValidationError("audio_file", "逐字稿笔记必须关联有效的音频文件")
        }

        val map = linkedMapOf<String, Any?>()
        map["type"] = EntityType.NOTE.rawValue
        map["id"] = note.id
        if (!note.notebook.isNullOrBlank()) {
            map["notebook"] = note.notebook
        }
        if (note.draft) {
            map["draft"] = true
        }
        if (note.title.isNotEmpty() || !note.draft) {
            map["title"] = note.title
        }
        if (note.tags.isNotEmpty()) {
            map["tags"] = note.tags
        }
        if (!note.audioFile.isNullOrBlank()) {
            map["audio_file"] = note.audioFile
        }
        if (note.audioTranscript) {
            map["audio_transcript"] = true
        }
        map["created_at"] = YamlCodec.formatRfc3339(note.createdAt)
        if (!note.createdBy.isNullOrBlank()) {
            map["created_by"] = note.createdBy
        }
        map["updated_at"] = YamlCodec.formatRfc3339(note.updatedAt)
        appendExtra(map, note.extra)

        // Note 严格保留正文末尾空白，不自动增删换行
        return assembleDocument(map, note.body, preserveBodyTrailingWhitespace = true)
    }

    fun serializeDayPlan(plan: DayPlan): String {
        val map = linkedMapOf<String, Any?>()
        map["type"] = EntityType.DAY_PLAN.rawValue
        map["date"] = YamlCodec.formatLocalDate(plan.date)
        map["task_ids"] = plan.taskIds.distinct()
        appendExtra(map, plan.extra)

        val body = ActivityCodec.formatActivities(plan.activities)
        return assembleDocument(map, body, preserveBodyTrailingWhitespace = false)
    }

    private fun appendExtra(target: MutableMap<String, Any?>, extra: Map<String, String>) {
        for ((k, v) in extra) {
            if (!target.containsKey(k)) {
                target[k] = YamlCodec.loadFragment(v)
            }
        }
    }

    private fun assembleDocument(
        frontmatter: Map<String, Any?>,
        body: String,
        preserveBodyTrailingWhitespace: Boolean
    ): String {
        val yamlStr = YamlCodec.dumpMap(frontmatter)
        val sb = StringBuilder()
        sb.append("---\n")
        sb.append(yamlStr)
        sb.append("---\n")
        if (body.isNotEmpty()) {
            sb.append('\n')
            sb.append(body)
            if (!preserveBodyTrailingWhitespace && !body.endsWith("\n")) {
                sb.append('\n')
            }
        }
        return sb.toString()
    }

    private fun validateSource(source: String?, field: String) {
        if (!source.isNullOrBlank() && source != SOURCE_AGENT) {
            throw VaultException.ValidationError(field, "来源仅允许 'agent' 或省略，实际为 '$source'")
        }
    }

    private fun derivePlainMarkdownTitle(body: String, filePath: String): String {
        for (line in body.lineSequence()) {
            val trimmed = line.trim()
            if (trimmed.startsWith("# ")) {
                val heading = trimmed.removePrefix("# ").trim()
                if (heading.isNotEmpty()) return heading
            }
        }
        if (filePath.isNotBlank()) {
            val name = File(filePath).nameWithoutExtension
            if (name.isNotBlank()) return name
        }
        return "untitled"
    }
}
