package com.pata.android.core.engine

import com.pata.android.core.model.Note
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.nio.file.Path

/**
 * Note Markdown 相对链接解析、纯文本 `[[名称]]` 提取与防接管解析、相对路径计算与 Markdown URL 转义。
 * 与 macOS `Sources/PataCore/Links.swift` 保持语义一致。
 */
object LinkResolver {
    private val fencedCodeRe = Regex("(?ms)^[ \\t]*(?:```|~~~).*?(?:^[ \\t]*(?:```|~~~)[ \\t]*$|\\z)")
    private val inlineCodeRe = Regex("`[^`\\n]*`")
    private val mdLinkRe = Regex("(!?)\\[[^\\]]*\\]\\(([^)\\s]+)(?:\\s+\"[^\"]*\")?\\)")
    private val urlSchemeRe = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:")
    private val textRefRe = Regex("\\\\?\\[\\[([^\\[\\]\\n]+)\\]\\]")

    /**
     * 从 Note 正文中提取标准 Markdown 相对链接目标：
     * 自动忽略围栏代码块、行内代码、图片（`!`）、绝对路径（`/`）、页内锚点（`#`）与外部 URL scheme。
     */
    fun extractNoteLinkDests(body: String): List<String> {
        var clean = fencedCodeRe.replace(body, "")
        clean = inlineCodeRe.replace(clean, "")

        val dests = mutableListOf<String>()
        for (match in mdLinkRe.findAll(clean)) {
            val isImage = match.groupValues[1] == "!"
            if (isImage) continue

            var dest = match.groupValues[2]
            if (dest.startsWith("/") || dest.startsWith("#")) continue
            if (urlSchemeRe.containsMatchIn(dest)) continue

            val cutIdx = dest.indexOfFirst { it == '#' || it == '?' }
            if (cutIdx >= 0) {
                dest = dest.substring(0, cutIdx)
            }
            if (dest.isEmpty()) continue

            dest = try {
                URLDecoder.decode(dest, StandardCharsets.UTF_8.name())
            } catch (_: Exception) {
                dest
            }

            if (dest.isNotEmpty()) {
                dests.add(dest)
            }
        }
        return dests
    }

    /**
     * 从 Task description 或 Activity 正文中提取未转义的 `[[名称]]` 键（跳过 `\[[名称]]`）。
     */
    fun extractTextRefKeys(body: String): List<String> {
        val keys = mutableListOf<String>()
        for (match in textRefRe.findAll(body)) {
            if (match.value.startsWith("\\")) continue
            keys.add(match.groupValues[1])
        }
        return keys
    }

    /**
     * 解析纯文本中的 `[[name]]` 引用：
     * - 若已绑定在局部 `noteRefs` 中，**仅认绑定 ID**；目标 Note 已删除时返回 null，绝不按同名新 Note 回退。
     * - 未绑定时，仅在正式 Note（不含草稿）标题唯一匹配时返回。
     */
    fun resolveTextRef(
        name: String,
        noteRefs: Map<String, String>,
        notesById: Map<String, Note>
    ): Note? {
        val trimmed = name.trim()
        val boundId = noteRefs[name]
            ?: noteRefs[trimmed]
            ?: noteRefs.entries.firstOrNull { it.key.trim() == trimmed }?.value

        if (boundId != null) {
            return notesById[boundId]
        }

        if (trimmed.isEmpty()) return null
        val matches = notesById.values.filter { !it.draft && (it.title == name || it.title.trim() == trimmed) }
        return if (matches.size == 1) matches.first() else null
    }

    /**
     * 计算从宿主目录到目标文件的 POSIX 相对路径。
     */
    fun computeRelativePath(fromDir: Path, toFile: Path): String {
        val normFrom = fromDir.toAbsolutePath().normalize()
        val normTo = toFile.toAbsolutePath().normalize()
        return normFrom.relativize(normTo).toString().replace('\\', '/')
    }

    /**
     * 对 Markdown 链接路径中的空格、括号、百分号等字符进行 URL 编码（保留 `/`）。
     */
    fun encodeMarkdownUrlPath(relPath: String): String {
        val sb = StringBuilder(relPath.length)
        for (ch in relPath) {
            when (ch) {
                ' ' -> sb.append("%20")
                '(' -> sb.append("%28")
                ')' -> sb.append("%29")
                '#' -> sb.append("%23")
                '?' -> sb.append("%3F")
                '%' -> sb.append("%25")
                '[' -> sb.append("%5B")
                ']' -> sb.append("%5D")
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }
}
