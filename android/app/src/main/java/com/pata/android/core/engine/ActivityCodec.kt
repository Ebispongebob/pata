package com.pata.android.core.engine

import com.pata.android.core.model.Activity
import com.pata.android.core.model.SOURCE_AGENT
import com.pata.android.core.model.VaultException

/**
 * 内嵌 Activity 块解析与序列化（`<!-- pata:activity ... --> ... <!-- /pata:activity -->`）。
 * 严格遵循 docs/02-foundation/schema.md 与 macOS ActivityParser.swift 协议。
 */
object ActivityCodec {
    const val ACTIVITY_START_TAG = "<!-- pata:activity"
    const val ACTIVITY_END_META = "-->"
    const val ACTIVITY_END_TAG = "<!-- /pata:activity -->"

    private val knownMetaKeys = setOf("id", "at", "by", "tags", "note_refs")

    fun isActivityMarkerLine(line: String): Boolean {
        val trimmed = line.trim().trim { it == '\\' || it == '\t' || it == ' ' }
        return trimmed == ACTIVITY_START_TAG || trimmed == ACTIVITY_END_TAG
    }

    private enum class ParseState {
        OUTSIDE, META, BODY
    }

    fun parseActivities(
        raw: String,
        filePath: String = "",
        taskId: String? = null
    ): List<Activity> {
        val normalized = raw.replace("\r\n", "\n")
        if (normalized.isBlank()) return emptyList()

        val lines = normalized.split("\n")
        var state = ParseState.OUTSIDE
        val metaLines = mutableListOf<String>()
        val bodyLines = mutableListOf<String>()
        val activities = mutableListOf<Activity>()
        val seenIds = mutableSetOf<String>()

        for ((idx, line) in lines.withIndex()) {
            val lineNum = idx + 1
            val trimmed = line.trim()

            when (state) {
                ParseState.OUTSIDE -> {
                    if (trimmed.isEmpty()) continue
                    if (trimmed == ACTIVITY_START_TAG) {
                        state = ParseState.META
                        metaLines.clear()
                        bodyLines.clear()
                    } else {
                        throw VaultException.ParseError(
                            filePath,
                            "第 $lineNum 行存在 Activity 块之外的非法内容: '$trimmed'"
                        )
                    }
                }

                ParseState.META -> {
                    when (line) {
                        ACTIVITY_END_META -> state = ParseState.BODY
                        ACTIVITY_START_TAG -> throw VaultException.ParseError(
                            filePath,
                            "第 $lineNum 行不允许嵌套 Activity 开始标记"
                        )
                        ACTIVITY_END_TAG -> throw VaultException.ParseError(
                            filePath,
                            "第 $lineNum 行在元数据区遇到意外的 Activity 结束标记"
                        )
                        else -> metaLines.add(line)
                    }
                }

                ParseState.BODY -> {
                    when (trimmed) {
                        ACTIVITY_END_TAG -> {
                            val metaYaml = metaLines.joinToString("\n")
                            val loaded = YamlCodec.loadMap(metaYaml, filePath)
                            if (loaded.isEmpty()) {
                                throw VaultException.ParseError(
                                    filePath,
                                    "第 $lineNum 行结束的 Activity 元数据为空或无效"
                                )
                            }

                            val rawId = loaded["id"] as? String
                                ?: throw VaultException.ParseError(
                                    filePath,
                                    "Activity 缺少必填字段 'id'"
                                )
                            val id = rawId.trim()
                            if (!id.startsWith("a-") || id.length <= 2) {
                                throw VaultException.ParseError(
                                    filePath,
                                    "Activity id 必须以 'a-' 开头，实际为 '$id'"
                                )
                            }
                            if (!seenIds.add(id)) {
                                throw VaultException.ParseError(
                                    filePath,
                                    "同一文件内存在重复的 Activity id '$id'"
                                )
                            }

                            val at = YamlCodec.parseRfc3339(loaded["at"])
                                ?: throw VaultException.ParseError(
                                    filePath,
                                    "Activity '$id' 缺少合法的带时区 RFC 3339 时间戳 'at'"
                                )

                            val by = parseSourceField(loaded["by"], "activities.by", filePath)
                            val tags = parseStringList(loaded["tags"], "activities.tags", filePath)
                            tags.forEach { tag ->
                                if (tag.contains('#')) {
                                    throw VaultException.ParseError(
                                        filePath,
                                        "Activity '$id' 标签不能包含 '#': '$tag'"
                                    )
                                }
                            }

                            val noteRefs = parseStringMap(loaded["note_refs"], "activities.note_refs", filePath)

                            val unescapedBody = bodyLines.map { bl ->
                                if (bl.startsWith("\\") && isActivityMarkerLine(bl.substring(1))) {
                                    bl.substring(1)
                                } else {
                                    bl
                                }
                            }.joinToString("\n")

                            val extra = linkedMapOf<String, String>()
                            for ((k, v) in loaded) {
                                if (k !in knownMetaKeys) {
                                    extra[k] = YamlCodec.dumpFragment(v)
                                }
                            }

                            activities.add(
                                Activity(
                                    id = id,
                                    at = at,
                                    by = by,
                                    tags = tags,
                                    noteRefs = noteRefs,
                                    body = unescapedBody,
                                    taskId = taskId,
                                    extra = extra
                                )
                            )
                            state = ParseState.OUTSIDE
                        }

                        ACTIVITY_START_TAG -> throw VaultException.ParseError(
                            filePath,
                            "第 $lineNum 行存在未闭合的嵌套 Activity 开始标记"
                        )

                        else -> bodyLines.add(line)
                    }
                }
            }
        }

        if (state != ParseState.OUTSIDE) {
            throw VaultException.ParseError(
                filePath,
                "存在未闭合的 Activity 块，缺少结束标记 $ACTIVITY_END_TAG"
            )
        }

        return activities
    }

    fun formatActivities(activities: List<Activity>): String {
        if (activities.isEmpty()) return ""

        val blocks = activities.map { act ->
            val meta = linkedMapOf<String, Any?>()
            meta["id"] = act.id
            meta["at"] = YamlCodec.formatRfc3339(act.at)
            if (!act.by.isNullOrBlank()) {
                meta["by"] = act.by
            }
            if (act.tags.isNotEmpty()) {
                meta["tags"] = act.tags
            }
            if (act.noteRefs.isNotEmpty()) {
                meta["note_refs"] = act.noteRefs
            }
            for ((k, v) in act.extra) {
                if (!meta.containsKey(k)) {
                    meta[k] = YamlCodec.loadFragment(v)
                }
            }

            val metaYaml = YamlCodec.dumpMap(meta)
            val sb = StringBuilder()
            sb.append(ACTIVITY_START_TAG).append('\n')
            sb.append(metaYaml)
            sb.append(ACTIVITY_END_META).append('\n')

            if (act.body.isNotEmpty()) {
                val normalized = act.body.replace("\r\n", "\n")
                val lines = normalized.split("\n")
                for (line in lines) {
                    if (isActivityMarkerLine(line)) {
                        sb.append('\\').append(line).append('\n')
                    } else {
                        sb.append(line).append('\n')
                    }
                }
            }

            sb.append(ACTIVITY_END_TAG)
            sb.toString()
        }

        return blocks.joinToString("\n\n") + "\n"
    }

    internal fun parseSourceField(raw: Any?, field: String, filePath: String): String? {
        if (raw == null) return null
        val str = raw as? String
            ?: throw VaultException.ParseError(filePath, "字段 '$field' 必须为字符串 'agent' 或省略")
        val trimmed = str.trim()
        if (trimmed.isEmpty()) return null
        if (trimmed != SOURCE_AGENT) {
            throw VaultException.ParseError(
                filePath,
                "字段 '$field' 仅允许 'agent' 或省略，实际为 '$trimmed'"
            )
        }
        return trimmed
    }

    internal fun parseStringList(raw: Any?, field: String, filePath: String): List<String> {
        if (raw == null) return emptyList()
        val list = raw as? List<*>
            ?: throw VaultException.ParseError(filePath, "字段 '$field' 必须为列表")
        return list.mapNotNull { it?.toString() }
    }

    internal fun parseStringMap(raw: Any?, field: String, filePath: String): Map<String, String> {
        if (raw == null) return emptyMap()
        val map = raw as? Map<*, *>
            ?: throw VaultException.ParseError(filePath, "字段 '$field' 必须为映射对象")
        val out = linkedMapOf<String, String>()
        for ((k, v) in map) {
            if (k != null && v != null) {
                out[k.toString()] = v.toString()
            }
        }
        return out
    }
}
