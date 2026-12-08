package com.pata.android.feature.notes

import com.pata.android.core.model.AsrFormatter
import com.pata.android.core.model.LinkCandidate
import com.pata.android.core.model.Note
import java.io.File

/**
 * 逐字稿只读渲染段落。
 * 对非法或缺失时间戳的行按普通文本保留（timestampMs == null），不丢弃外部编辑内容。
 */
data class TranscriptSegment(
    val index: Int,
    val timestampMs: Long?,
    val timestampLabel: String?,
    val speaker: String?,
    val text: String
)

/**
 * 编辑区中检测到的 `[[` 触发上下文。
 */
data class WikiLinkTrigger(
    val startIndex: Int,
    val endIndex: Int,
    val query: String
)

object NotesTextUtils {

    // 匹配 [00:01:05.230](#t=00:01:05.230) 说话人 1  或  [00:01:05.230] 说话人 1
    private val TIMESTAMP_HEADER_REGEX = Regex(
        """^\[(\d{2}:\d{2}:\d{2}(?:\.\d{1,3})?)\](?:\(#t=[^)]+\))?(?:\s+(.*))?$"""
    )

    private val MARKDOWN_LINK_REGEX = Regex("""\[([^\]]+)\]\([^)]+\)""")
    private val MARKDOWN_PREFIX_REGEX = Regex("""^\s*(?:#{1,6}\s+|[-*+]\s+|\d+\.\s+|>\s+)+""")

    /**
     * 解析逐字稿 Markdown 为结构化段落列表，支持点击时间戳跳播与拖动松开定位。
     */
    fun parseTranscriptSegments(markdown: String): List<TranscriptSegment> {
        if (markdown.isBlank()) return emptyList()

        val lines = markdown.replace("\r\n", "\n").split("\n")
        val result = mutableListOf<TranscriptSegment>()

        var currentTimestampMs: Long? = null
        var currentTimestampLabel: String? = null
        var currentSpeaker: String? = null
        val currentBodyLines = mutableListOf<String>()
        var hasOpenSegment = false

        fun flushCurrent() {
            val bodyText = currentBodyLines.joinToString("\n").trim()
            if (hasOpenSegment || bodyText.isNotEmpty()) {
                result.add(
                    TranscriptSegment(
                        index = result.size,
                        timestampMs = currentTimestampMs,
                        timestampLabel = currentTimestampLabel,
                        speaker = currentSpeaker,
                        text = bodyText
                    )
                )
            }
            currentTimestampMs = null
            currentTimestampLabel = null
            currentSpeaker = null
            currentBodyLines.clear()
            hasOpenSegment = false
        }

        for (line in lines) {
            val match = TIMESTAMP_HEADER_REGEX.matchEntire(line.trim())
            if (match != null) {
                val rawTime = match.groupValues[1]
                val parsedMs = AsrFormatter.parseMilliseconds(rawTime)
                if (parsedMs != null) {
                    flushCurrent()
                    currentTimestampMs = parsedMs
                    currentTimestampLabel = AsrFormatter.formatMilliseconds(parsedMs)
                    currentSpeaker = match.groupValues[2].trim().ifEmpty { null }
                    hasOpenSegment = true
                    continue
                }
            }
            currentBodyLines.add(line)
        }
        flushCurrent()

        return result
    }

    /**
     * 阶段 11 拖动定位算法：
     * 按时间戳升序二分查找，返回最接近且不晚于 positionMs 的段落索引；
     * 跨句空隙定位最近前一句，超边界作首尾裁剪；若无任何有效时间戳返回 -1。
     */
    fun findSegmentIndexForPosition(
        segments: List<TranscriptSegment>,
        positionMs: Long
    ): Int {
        val timedSegments = segments.mapNotNull { seg ->
            seg.timestampMs?.let { ts -> seg.index to ts }
        }.sortedBy { it.second }

        if (timedSegments.isEmpty()) return -1
        val target = positionMs.coerceAtLeast(0L)

        if (target <= timedSegments.first().second) {
            return timedSegments.first().first
        }
        if (target >= timedSegments.last().second) {
            return timedSegments.last().first
        }

        var low = 0
        var high = timedSegments.lastIndex
        var best = 0
        while (low <= high) {
            val mid = (low + high) ushr 1
            val midTs = timedSegments[mid].second
            if (midTs <= target) {
                best = mid
                low = mid + 1
            } else {
                high = mid - 1
            }
        }
        return timedSegments[best].first
    }

    /**
     * 提取草稿无标题摘要（最多两行，去除常见 Markdown 标记，不把首行存作标题）。
     */
    fun extractDraftPreview(body: String): String {
        val cleanedLines = body
            .replace("\r\n", "\n")
            .lineSequence()
            .map { line ->
                line.replace(MARKDOWN_LINK_REGEX, "$1")
                    .replace(MARKDOWN_PREFIX_REGEX, "")
                    .replace("**", "")
                    .replace("__", "")
                    .replace("`", "")
                    .trim()
            }
            .filter { it.isNotEmpty() }
            .take(2)
            .toList()

        return if (cleanedLines.isEmpty()) {
            "空白草稿"
        } else {
            cleanedLines.joinToString("\n")
        }
    }

    /**
     * 检测光标前是否存在未闭合且未转义的 `[[query`。
     */
    fun extractWikiLinkTrigger(text: String, cursorOffset: Int): WikiLinkTrigger? {
        val safeCursor = cursorOffset.coerceIn(0, text.length)
        if (safeCursor < 2) return null

        val prefix = text.substring(0, safeCursor)
        val openIndex = prefix.lastIndexOf("[[")
        if (openIndex < 0) return null

        // 转义字面量 \[[ 不触发补全
        if (openIndex > 0 && prefix[openIndex - 1] == '\\') return null

        val between = prefix.substring(openIndex + 2)
        // 遇到换行或已闭合的 ]] 则不再处于当前触发上下文
        if (between.contains('\n') || between.contains("]]")) return null

        return WikiLinkTrigger(
            startIndex = openIndex,
            endIndex = safeCursor,
            query = between
        )
    }

    /**
     * 将 `[[query` 替换为标准 Markdown 相对链接并返回 (新正文, 新光标位置)。
     */
    fun applyWikiLinkReplacement(
        text: String,
        trigger: WikiLinkTrigger,
        markdownLink: String
    ): Pair<String, Int> {
        val safeStart = trigger.startIndex.coerceIn(0, text.length)
        val safeEnd = trigger.endIndex.coerceIn(safeStart, text.length)
        val updated = buildString {
            append(text, 0, safeStart)
            append(markdownLink)
            append(text, safeEnd, text.length)
        }
        return updated to (safeStart + markdownLink.length)
    }

    /**
     * 计算从宿主 Note 指向候选 Note/File 的标准 Markdown 相对链接（空格与括号 URL 编码）。
     */
    fun buildRelativeMarkdownLink(sourceNote: Note, candidate: LinkCandidate): String {
        val sourcePath = sourceNote.baseline?.path?.takeIf { it.isNotBlank() }
            ?: if (!sourceNote.notebook.isNullOrBlank()) {
                "notes/${sourceNote.notebook}/${sourceNote.id}.md"
            } else {
                "notes/${sourceNote.id}.md"
            }

        val relPath = computeRelativePath(sourceFilePath = sourcePath, targetFilePath = candidate.relativePath)
        val encoded = encodeMarkdownUrl(relPath)
        val escapedLabel = candidate.displayName
            .replace("[", "\\[")
            .replace("]", "\\]")
        return "[$escapedLabel]($encoded)"
    }

    /**
     * 计算 Vault 相对路径之间的相对路径（POSIX 风格）。
     */
    fun computeRelativePath(sourceFilePath: String, targetFilePath: String): String {
        val sourceDirSegments = normalizePathSegments(sourceFilePath).dropLast(1)
        val targetSegments = normalizePathSegments(targetFilePath)
        if (targetSegments.isEmpty()) return targetFilePath

        var common = 0
        val maxCommon = minOf(sourceDirSegments.size, targetSegments.size - 1)
        while (common < maxCommon && sourceDirSegments[common] == targetSegments[common]) {
            common++
        }

        val upCount = sourceDirSegments.size - common
        val remaining = targetSegments.drop(common)
        return if (upCount == 0) {
            "./" + remaining.joinToString("/")
        } else {
            List(upCount) { ".." }.joinToString("/") + "/" + remaining.joinToString("/")
        }
    }

    fun encodeMarkdownUrl(path: String): String {
        return path
            .replace(" ", "%20")
            .replace("(", "%28")
            .replace(")", "%29")
    }

    /**
     * 将 Vault 路径与音频相对路径解析为可供 AudioPlayer 加载的绝对路径。
     */
    fun resolveAudioAbsolutePath(vaultPath: String?, audioRelativePath: String?): String? {
        if (audioRelativePath.isNullOrBlank()) return null
        val trimmedRel = audioRelativePath.trim()
        if (trimmedRel.startsWith("/") || trimmedRel.startsWith("memory://")) {
            return trimmedRel
        }
        if (vaultPath.isNullOrBlank()) return trimmedRel
        if (vaultPath.startsWith("memory://")) {
            return "${vaultPath.trimEnd('/')}/${trimmedRel.trimStart('/')}"
        }
        return File(vaultPath, trimmedRel).absolutePath
    }

    private fun normalizePathSegments(rawPath: String): List<String> {
        val normalized = rawPath.replace('\\', '/').trim().trimStart('/')
        val parts = mutableListOf<String>()
        for (segment in normalized.split('/')) {
            when (segment) {
                "", "." -> Unit
                ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.lastIndex)
                else -> parts.add(segment)
            }
        }
        return parts
    }
}
