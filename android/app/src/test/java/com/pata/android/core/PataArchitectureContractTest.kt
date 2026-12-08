package com.pata.android.core

import com.pata.android.core.contract.FakeSettingsStore
import com.pata.android.core.contract.FakeVaultEngine
import com.pata.android.core.model.AsrConstants
import com.pata.android.core.model.AsrFormatter
import com.pata.android.core.model.AsrSentence
import com.pata.android.core.model.QuickTaskParser
import com.pata.android.core.model.TaskStatus
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class PataArchitectureContractTest {

    @Test
    fun legacyDoingStatusNormalizesToTodo() {
        assertEquals(TaskStatus.TODO, TaskStatus.fromRaw("doing"))
        assertEquals(TaskStatus.TODO, TaskStatus.fromRaw("todo"))
        assertEquals(TaskStatus.DONE, TaskStatus.fromRaw("done"))
        assertNull(TaskStatus.fromRaw("blocked"))
    }

    @Test
    fun quickTaskParserExtractsTrailingTagsOnly() {
        val parsed = QuickTaskParser.parse("修复 #123 编辑器焦点问题 #Pata #Android #pata")
        assertEquals("修复 #123 编辑器焦点问题", parsed.title)
        assertEquals(listOf("Pata", "Android"), parsed.tags)
    }

    @Test
    fun asrFormatterRoundTripsMillisecondsAndMarkdown() {
        assertEquals("00:01:05.230", AsrFormatter.formatMilliseconds(65_230L))
        assertEquals(65_230L, AsrFormatter.parseMilliseconds("#t=00:01:05.230"))
        assertEquals(78_760L, AsrFormatter.parseMilliseconds("00:01:18.760"))
        assertEquals("qwen-audio-3.1-asr-flash-filetrans", AsrConstants.MODEL_NAME)

        val md = AsrFormatter.formatTranscript(
            listOf(
                AsrSentence(beginTimeMs = 65_230L, endTimeMs = 70_000L, text = "先讨论架构。", speakerId = 1)
            )
        )
        assertEquals("[00:01:05.230](#t=00:01:05.230) 说话人 1\n\n先讨论架构。", md)
    }

    @Test
    fun boundNoteRefNeverFallsBackToSameTitleWhenTargetDeleted() = runTest {
        val engine = FakeVaultEngine(seedSampleData = false)
        val original = engine.createNote(title = "设计方案", body = "旧内容").getOrThrow()
        val refs = mapOf("设计方案" to original.id)

        assertEquals(original.id, engine.resolveNoteRef("设计方案", refs)?.id)

        engine.deleteNote(original.id).getOrThrow()
        engine.createNote(title = "设计方案", body = "同名新笔记").getOrThrow()

        // 阶段 7 不变量：已绑定 ID 失效时绝不按同名标题重新接管
        assertNull(engine.resolveNoteRef("设计方案", refs))
    }

    @Test
    fun draftPromotesInPlacePreservingIdAndBody() = runTest {
        val engine = FakeVaultEngine(seedSampleData = false)
        val draft = engine.createDraft("一段随手记下的正文").getOrThrow()
        assertTrue(draft.draft)
        assertEquals("", draft.title)
        assertTrue(engine.queryLinkCandidates("").isEmpty())

        val promoted = engine.promoteDraftToNote(
            noteId = draft.id,
            title = "正式笔记标题",
            tags = listOf("总结")
        ).getOrThrow()

        assertEquals(draft.id, promoted.id)
        assertFalse(promoted.draft)
        assertEquals("正式笔记标题", promoted.title)
        assertEquals("一段随手记下的正文", promoted.body)
        assertEquals(1, engine.queryLinkCandidates("正式").size)
    }

    @Test
    fun taskActivityDynamicallyInheritsParentTaskTags() = runTest {
        val engine = FakeVaultEngine(seedSampleData = false)
        val task = engine.createTask(title = "同步协议", tags = listOf("Pata")).getOrThrow()
        engine.appendTaskActivity(taskId = task.id, body = "对齐 YAML", tags = listOf("设计")).getOrThrow()
        engine.appendDayActivity(date = LocalDate.now(), body = "独立随记", tags = listOf("日常")).getOrThrow()

        val pataTag = engine.listByTag("pata")
        assertEquals(1, pataTag.tasks.size)
        assertEquals(1, pataTag.activities.size)

        val dailyTag = engine.listByTag("日常")
        assertEquals(0, dailyTag.tasks.size)
        assertEquals(1, dailyTag.activities.size)
    }

    @Test
    fun readOnlyTranscriptProtectsBodyWhileAllowingTitleAndTagsUpdate() = runTest {
        val engine = FakeVaultEngine(seedSampleData = false)
        val note = engine.createAudioTranscriptNote(
            title = "周会录音",
            audioVaultRelativePath = "files/meeting.mp3"
        ).getOrThrow()
        assertTrue(note.isReadOnlyTranscript)

        val withTranscript = engine.writeTranscriptBody(
            noteId = note.id,
            transcriptBody = "[00:00:01.000](#t=00:00:01.000) 说话人 1\n\n开始讨论。"
        ).getOrThrow()

        val updated = engine.updateNote(
            noteId = note.id,
            title = "技术周会录音",
            body = "试图篡改的正文",
            tags = listOf("会议")
        ).getOrThrow()

        assertEquals("技术周会录音", updated.title)
        assertEquals(listOf("会议"), updated.tags)
        assertEquals(withTranscript.body, updated.body)
    }

    @Test
    fun settingsStoreRejectsBlankApiKeyAndTracksConfiguredState() = runTest {
        val store = FakeSettingsStore()
        assertFalse(store.settings.value.asrApiKeyConfigured)
        assertTrue(store.saveAsrApiKey("   ").isFailure)

        assertTrue(store.saveAsrApiKey("sk-test-placeholder").isSuccess)
        assertTrue(store.settings.value.asrApiKeyConfigured)
        assertNotNull(store.readAsrApiKeyInternal().getOrNull())
    }
}
