package com.pata.android.feature.tasks

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TextLinkUtilsTest {

    @Test
    fun extractWikiRefsSkipsEscapedLiteralReferences() {
        val names = extractWikiRefNames("参考 [[方案]]，但 \\[[字面量]] 不是引用，再次出现 [[方案]]")
        assertEquals(listOf("方案", "方案"), names)
    }

    @Test
    fun pruneNoteRefsKeepsOnlyNamesStillPresentInText() {
        val pruned = pruneNoteRefs(
            text = "只保留 [[方案]]",
            noteRefs = mapOf("方案" to "n-1", "已删除" to "n-2")
        )
        assertEquals(mapOf("方案" to "n-1"), pruned)
    }

    @Test
    fun findsWikiCompletionAtCursorAndReplacesIt() {
        val text = "记录进展 [[架构"
        val context = findWikiCompletion(text, text.length)
        assertEquals(5, context?.start)
        assertEquals("架构", context?.query)

        val replaced = replaceWikiCompletion(text, context!!, "[[架构设计]]")
        assertEquals("记录进展 [[架构设计]]", replaced.text)
        assertEquals(replaced.text.length, replaced.cursor)
    }

    @Test
    fun doesNotCompleteEscapedOrClosedWikiReference() {
        val escaped = "\\[[方案"
        assertNull(findWikiCompletion(escaped, escaped.length))
        val closed = "[[方案]]"
        assertNull(findWikiCompletion(closed, closed.length))
    }

    @Test
    fun extractsOnlyVaultFileMarkdownLinks() {
        val text = "参见 [方案](../files/a%20b.pdf) 和 [笔记](../notes/n-1.md)"
        val links = extractMarkdownFileLinks(text)
        assertEquals(1, links.size)
        assertEquals("方案", links[0].displayText)
        assertEquals("../files/a b.pdf", links[0].decodedTarget)
    }

    @Test
    fun activityInputUsesTrailingTagsAsMetadata() {
        val parsed = parseActivityComposerInput("排查 C# 焦点问题 #Pata #Android #pata")
        assertEquals("排查 C# 焦点问题", parsed.body)
        assertEquals(listOf("Pata", "Android"), parsed.tags)
    }


    @Test
    fun activityInputPreservesMultilineBodyWhileExtractingTrailingTags() {
        val parsed = parseActivityComposerInput("第一行\n第二行  保留两个空格\n#设计 #复盘")
        assertEquals("第一行\n第二行  保留两个空格", parsed.body)
        assertEquals(listOf("设计", "复盘"), parsed.tags)
    }

    @Test
    fun activityEditDraftRoundTripsTagsSoTheyAreNotAccidentallyCleared() {
        val draft = activityEditDraft("原正文", listOf("设计", "复盘"))
        val parsed = parseActivityComposerInput(draft)
        assertEquals("原正文", parsed.body)
        assertEquals(listOf("设计", "复盘"), parsed.tags)
    }
}
