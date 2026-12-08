package com.pata.android.feature.notes

import com.pata.android.core.model.LinkCandidate
import com.pata.android.core.model.Note
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.OffsetDateTime

class TranscriptParserTest {

    @Test
    fun parsesStandardAndPlainTimestampSegmentsPreservingUnstructuredText() {
        val md = """
            这是一段前言说明。

            [00:00:05.250](#t=00:00:05.250) 说话人 1

            大家好，先看今天的议题。

            [00:01:12.800] 说话人 2

            好的，我们开始。
        """.trimIndent()

        val segments = NotesTextUtils.parseTranscriptSegments(md)
        assertEquals(3, segments.size)

        assertNull(segments[0].timestampMs)
        assertEquals("这是一段前言说明。", segments[0].text)

        assertEquals(5_250L, segments[1].timestampMs)
        assertEquals("00:00:05.250", segments[1].timestampLabel)
        assertEquals("说话人 1", segments[1].speaker)
        assertEquals("大家好，先看今天的议题。", segments[1].text)

        assertEquals(72_800L, segments[2].timestampMs)
        assertEquals("00:01:12.800", segments[2].timestampLabel)
        assertEquals("说话人 2", segments[2].speaker)
        assertEquals("好的，我们开始。", segments[2].text)
    }

    @Test
    fun findSegmentIndexForPositionUsesBinarySearchWithGapAndBoundaryClamping() {
        val segments = listOf(
            TranscriptSegment(0, null, null, null, "前言"),
            TranscriptSegment(1, 10_000L, "00:00:10.000", "说话人 1", "第一句"),
            TranscriptSegment(2, 25_500L, "00:00:25.500", "说话人 2", "第二句"),
            TranscriptSegment(3, 60_000L, "00:01:00.000", "说话人 1", "第三句")
        )

        // 早于首句 -> 裁剪到第一个有效时间戳段
        assertEquals(1, NotesTextUtils.findSegmentIndexForPosition(segments, 0L))
        assertEquals(1, NotesTextUtils.findSegmentIndexForPosition(segments, 9_999L))
        // 精确命中
        assertEquals(2, NotesTextUtils.findSegmentIndexForPosition(segments, 25_500L))
        // 跨句空隙 -> 定位最近前一句
        assertEquals(2, NotesTextUtils.findSegmentIndexForPosition(segments, 40_000L))
        // 超出末句 -> 裁剪到末句
        assertEquals(3, NotesTextUtils.findSegmentIndexForPosition(segments, 999_000L))
        // 空列表
        assertEquals(-1, NotesTextUtils.findSegmentIndexForPosition(emptyList(), 1_000L))
    }

    @Test
    fun extractDraftPreviewStripsMarkdownAndTakesFirstTwoNonEmptyLines() {
        val body = """
            
            # 随手记录 **架构** 想法
            - 参考 [设计文档](./design.md)
            第三行不应该出现在摘要中
        """.trimIndent()

        assertEquals("随手记录 架构 想法\n参考 设计文档", NotesTextUtils.extractDraftPreview(body))
        assertEquals("空白草稿", NotesTextUtils.extractDraftPreview("   \n  "))
    }

    @Test
    fun wikiLinkTriggerHandlesNormalEscapedAndClosedBrackets() {
        val normal = NotesTextUtils.extractWikiLinkTrigger("参考 [[架构", 7)
        assertNotNull(normal)
        assertEquals(3, normal!!.startIndex)
        assertEquals(7, normal.endIndex)
        assertEquals("架构", normal.query)

        // 转义 \[[ 不触发
        assertNull(NotesTextUtils.extractWikiLinkTrigger("字面量 \\[[架构", 10))
        // 已闭合 ]] 不触发
        assertNull(NotesTextUtils.extractWikiLinkTrigger("已闭合 [[架构]] 后", 12))
        // 换行不触发
        assertNull(NotesTextUtils.extractWikiLinkTrigger("跨行 [[\n架构", 8))

        val (replaced, cursor) = NotesTextUtils.applyWikiLinkReplacement(
            text = "参考 [[架构 后续",
            trigger = normal,
            markdownLink = "[架构](./arch.md)"
        )
        assertEquals("参考 [架构](./arch.md) 后续", replaced)
        assertEquals(3 + "[架构](./arch.md)".length, cursor)
    }

    @Test
    fun buildRelativeMarkdownLinkComputesPosixRelativePathAndEscapesSpecialChars() {
        val now = OffsetDateTime.now()
        val noteInSubfolder = Note(
            id = "n-01test",
            title = "笔记",
            notebook = "工作",
            createdAt = now,
            updatedAt = now
        )
        val fileCandidate = LinkCandidate.FileCandidate(
            displayName = "会议 (1).pdf",
            relativePath = "files/会议 (1).pdf",
            ext = ".pdf"
        )
        val link = NotesTextUtils.buildRelativeMarkdownLink(noteInSubfolder, fileCandidate)
        assertEquals("[会议 (1).pdf](../../files/会议%20%281%29.pdf)", link)

        val rootNote = Note(
            id = "n-01root",
            title = "根笔记",
            notebook = null,
            createdAt = now,
            updatedAt = now
        )
        val noteCandidate = LinkCandidate.NoteCandidate(
            noteId = "n-01target",
            displayName = "目标笔记",
            relativePath = "notes/n-01target.md"
        )
        assertEquals(
            "[目标笔记](./n-01target.md)",
            NotesTextUtils.buildRelativeMarkdownLink(rootNote, noteCandidate)
        )
    }
}
