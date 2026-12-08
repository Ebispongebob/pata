package com.pata.android.feature.tasks

import com.pata.android.core.model.LinkCandidate
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

private val wikiRefRegex = Regex("""(\\?)\[\[([^\[\]\n]+)\]\]""")
private val markdownLinkRegex = Regex("""(!?)\[([^\]]+)\]\(([^)\s]+)(?:\s+"[^"]*")?\)""")

data class WikiCompletionContext(
    val start: Int,
    val end: Int,
    val query: String
)

data class TextReplacement(
    val text: String,
    val cursor: Int
)

data class ParsedActivityInput(
    val body: String,
    val tags: List<String>
)

data class MarkdownFileLink(
    val displayText: String,
    val rawTarget: String,
    val decodedTarget: String,
    val start: Int,
    val end: Int
)

/** 提取未转义的 `[[名称]]`，用于修剪本作用域 note_refs。 */
fun extractWikiRefNames(text: String): List<String> {
    return wikiRefRegex.findAll(text)
        .filter { it.groups[1]?.value != "\\" }
        .map { it.groups[2]?.value.orEmpty() }
        .filter { it.isNotBlank() }
        .toList()
}

/** note_refs 只保留正文仍实际出现的名称；各 Activity / Task 描述作用域相互独立。 */
fun pruneNoteRefs(text: String, noteRefs: Map<String, String>): Map<String, String> {
    val present = extractWikiRefNames(text).toSet()
    return noteRefs.filterKeys { it in present }
}

/** 识别光标处正在输入的 `[[候选]]`。仅支持光标在文本末尾或无 selection 折叠时的输入位置。 */
fun findWikiCompletion(text: String, cursor: Int): WikiCompletionContext? {
    if (cursor < 0 || cursor > text.length) return null
    val beforeCursor = text.substring(0, cursor)
    val start = beforeCursor.lastIndexOf("[[")
    if (start < 0) return null
    if (start > 0 && beforeCursor[start - 1] == '\\') return null

    val query = beforeCursor.substring(start + 2)
    if (query.contains('\n') || query.contains("[[") || query.contains("]]") || query.contains(']')) {
        return null
    }
    return WikiCompletionContext(start = start, end = cursor, query = query)
}

fun replaceWikiCompletion(text: String, context: WikiCompletionContext, replacement: String): TextReplacement {
    val safeStart = context.start.coerceIn(0, text.length)
    val safeEnd = context.end.coerceIn(safeStart, text.length)
    val replaced = text.replaceRange(safeStart, safeEnd, replacement)
    return TextReplacement(text = replaced, cursor = safeStart + replacement.length)
}

/** 判断快建输入是否只有标签词段；此时不能凭空生成无标题任务。 */
fun consistsOnlyOfQuickTagTokens(raw: String): Boolean {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return false
    return trimmed.split(Regex("\\s+")).all { token ->
        token.startsWith("#") && token.length > 1 && !token.substring(1).contains("#")
    }
}

/**
 * Activity Composer 沿用「正文在前、末尾连续 #标签」的轻量输入规则。
 * 与单行 Task 快建不同，这里必须保留 Activity 正文内部换行，不能用空白词段重建正文。
 */
fun parseActivityComposerInput(raw: String): ParsedActivityInput {
    var bodyEnd = raw.length
    val extracted = mutableListOf<String>()

    while (true) {
        var tokenEnd = bodyEnd
        while (tokenEnd > 0 && raw[tokenEnd - 1].isWhitespace()) tokenEnd--
        if (tokenEnd == 0) break

        var tokenStart = tokenEnd
        while (tokenStart > 0 && !raw[tokenStart - 1].isWhitespace()) tokenStart--
        val token = raw.substring(tokenStart, tokenEnd)
        val tag = token.removePrefix("#")
        val validTag = token.startsWith("#") && tag.isNotEmpty() && !tag.contains('#')
        if (!validTag) break

        extracted.add(0, tag)
        bodyEnd = tokenStart
    }

    val deduplicatedTags = extracted.distinctBy { it.lowercase() }
    val body = if (deduplicatedTags.isEmpty()) {
        raw.trim()
    } else {
        raw.substring(0, bodyEnd).trim()
    }
    return ParsedActivityInput(body = body, tags = deduplicatedTags)
}

/** 编辑既有 Activity 时把标签显式放回末尾，避免保存时无意清空 tags。 */
fun activityEditDraft(body: String, tags: List<String>): String {
    val cleanBody = body.trimEnd()
    val suffix = tags.filter { it.isNotBlank() }.joinToString(" ") { "#$it" }
    return when {
        suffix.isEmpty() -> body
        cleanBody.isEmpty() -> suffix
        else -> "$cleanBody $suffix"
    }
}

private fun decodeMarkdownTarget(raw: String): String {
    return try {
        URLDecoder.decode(raw.replace("+", "%2B"), StandardCharsets.UTF_8.name())
    } catch (_: Exception) {
        raw
    }
}

/** Task / Activity 纯文本中只额外识别相对 files/ 附件链接，不解释其他 Markdown 语法。 */
fun extractMarkdownFileLinks(text: String): List<MarkdownFileLink> {
    return markdownLinkRegex.findAll(text).mapNotNull { match ->
        val targetWithTitle = match.groups[3]?.value.orEmpty()
        val rawTarget = targetWithTitle.substringBefore('#').substringBefore('?')
        val decoded = decodeMarkdownTarget(rawTarget)
        val isVaultFile = Regex("""^(?:\.\.?/)*files(?:/.*|$)""").matches(decoded)
        if (!isVaultFile) {
            null
        } else {
            MarkdownFileLink(
                displayText = match.groups[2]?.value.orEmpty(),
                rawTarget = rawTarget,
                decodedTarget = decoded,
                start = match.range.first,
                end = match.range.last + 1
            )
        }
    }.toList()
}

fun noteCandidateInsertName(candidate: LinkCandidate.NoteCandidate): String {
    return if (candidate.isDuplicateTitle) {
        "${candidate.displayName} (${candidate.relativePath})"
    } else {
        candidate.displayName
    }
}
