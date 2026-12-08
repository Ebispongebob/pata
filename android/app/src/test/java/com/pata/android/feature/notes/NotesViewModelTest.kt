package com.pata.android.feature.notes

import com.pata.android.core.contract.AsrEngine
import com.pata.android.core.contract.FakeAsrEngine
import com.pata.android.core.contract.FakeAudioPlayer
import com.pata.android.core.contract.FakeSettingsStore
import com.pata.android.core.contract.FakeVaultEngine
import com.pata.android.core.contract.VaultEngine
import com.pata.android.core.model.AsrTaskStatus
import com.pata.android.core.model.LinkCandidate
import com.pata.android.core.model.Note
import com.pata.android.core.model.VaultException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream

@OptIn(ExperimentalCoroutinesApi::class)
class NotesViewModelTest {

    private fun TestScope.newVmScope(): CoroutineScope {
        val handler = CoroutineExceptionHandler { _, throwable ->
            throw AssertionError("Unexpected coroutine error in NotesViewModel", throwable)
        }
        return CoroutineScope(UnconfinedTestDispatcher(testScheduler) + SupervisorJob() + handler)
    }

    @Test
    fun createDraftAndPromoteInPlacePreservesIdAndBody() = runTest {
        val vault = FakeVaultEngine(seedSampleData = false)
        val vmScope = newVmScope()
        try {
            val vm = NotesViewModel(
                vaultEngine = vault,
                asrEngine = FakeAsrEngine(),
                audioPlayer = FakeAudioPlayer(),
                settingsStore = FakeSettingsStore(),
                scope = vmScope,
                autoSaveDebounceMs = 50L
            )
            advanceUntilIdle()

            vm.createDraft()
            advanceUntilIdle()

            val draftId = vm.uiState.value.activeNote?.id
            assertNotNull(draftId)
            assertTrue(vm.uiState.value.activeNote!!.draft)
            assertEquals(1, vm.uiState.value.drafts.size)
            assertEquals(0, vm.uiState.value.formalNotes.size)

            // 草稿态忽略标题和标签变更，正文正常编辑
            vm.onTitleChange("草稿不应有标题")
            vm.addTag("不应该添加")
            vm.onBodyChange("这是一段草稿正文")
            assertEquals("", vm.uiState.value.editorTitle)
            assertTrue(vm.uiState.value.editorTags.isEmpty())
            assertEquals("这是一段草稿正文", vm.uiState.value.editorBody)

            // 原地单向转正：不丢失未保存正文与 Note ID
            vm.promoteCurrentDraft(title = "架构复盘", tags = listOf("Pata", "设计"), notebook = "工作")
            advanceUntilIdle()

            val promoted = vm.uiState.value.activeNote
            assertNotNull(promoted)
            assertEquals(draftId, promoted!!.id)
            assertFalse(promoted.draft)
            assertEquals("架构复盘", promoted.title)
            assertEquals("这是一段草稿正文", promoted.body)
            assertEquals(listOf("Pata", "设计"), promoted.tags)
            assertEquals("工作", promoted.notebook)
            assertEquals(0, vm.uiState.value.drafts.size)
            assertEquals(1, vm.uiState.value.formalNotes.size)
        } finally {
            vmScope.cancel()
        }
    }

    @Test
    fun notebookFilterAndNotebookLifecycleWorkCorrectly() = runTest {
        val vault = FakeVaultEngine(seedSampleData = false)
        vault.createNotebook("工作").getOrThrow()
        vault.createNotebook("学习").getOrThrow()
        vault.createNote(title = "未归类笔记", notebook = null).getOrThrow()
        vault.createNote(title = "工作笔记", notebook = "工作").getOrThrow()
        vault.createNote(title = "学习笔记", notebook = "学习").getOrThrow()

        val vmScope = newVmScope()
        try {
            val vm = NotesViewModel(
                vaultEngine = vault,
                asrEngine = FakeAsrEngine(),
                audioPlayer = FakeAudioPlayer(),
                settingsStore = FakeSettingsStore(),
                scope = vmScope
            )
            advanceUntilIdle()

            assertEquals(3, vm.uiState.value.formalNotes.size)

            vm.setNotebookFilter(NotebookFilter.Uncategorized)
            advanceUntilIdle()
            assertEquals(listOf("未归类笔记"), vm.uiState.value.formalNotes.map { it.title })

            vm.setNotebookFilter(NotebookFilter.Named("工作"))
            advanceUntilIdle()
            assertEquals(listOf("工作笔记"), vm.uiState.value.formalNotes.map { it.title })

            // 重命名当前笔记本后筛选保持跟踪新名称
            vm.renameNotebook("工作", "项目")
            advanceUntilIdle()
            assertEquals(NotebookFilter.Named("项目"), vm.uiState.value.notebookFilter)
            assertEquals(listOf("工作笔记"), vm.uiState.value.formalNotes.map { it.title })

            // 删除笔记本后筛选退回全部，笔记移入未分类
            vm.deleteNotebook("项目")
            advanceUntilIdle()
            assertEquals(NotebookFilter.All, vm.uiState.value.notebookFilter)
            assertEquals(3, vm.uiState.value.formalNotes.size)
        } finally {
            vmScope.cancel()
        }
    }

    @Test
    fun wikiLinkCandidatesExcludeDraftsAndInsertMarkdownRelativeLink() = runTest {
        val vault = FakeVaultEngine(seedSampleData = false)
        val formal = vault.createNote(title = "设计方案", body = "内容").getOrThrow()
        vault.createDraft("设计方案草稿内容").getOrThrow()
        vault.importFile("设计图.png", ByteArrayInputStream(byteArrayOf(1, 2, 3))).getOrThrow()
        val host = vault.createNote(title = "宿主笔记", body = "").getOrThrow()

        val vmScope = newVmScope()
        try {
            val vm = NotesViewModel(
                vaultEngine = vault,
                asrEngine = FakeAsrEngine(),
                audioPlayer = FakeAudioPlayer(),
                settingsStore = FakeSettingsStore(),
                scope = vmScope
            )
            advanceUntilIdle()

            vm.selectNote(host.id)
            advanceUntilIdle()

            val input = "查看 [[设计"
            vm.onBodyChange(input, cursorOffset = input.length)
            advanceUntilIdle()

            val candidates = vm.uiState.value.linkCandidates
            assertEquals(2, candidates.size)
            assertTrue(candidates.any { it is LinkCandidate.NoteCandidate && it.noteId == formal.id })
            assertTrue(candidates.any { it is LinkCandidate.FileCandidate && it.displayName == "设计图.png" })

            // 选中 Note 候选后插入标准 Markdown 相对链接
            val noteCandidate = candidates.first { it is LinkCandidate.NoteCandidate }
            vm.selectLinkCandidate(noteCandidate)
            advanceUntilIdle()

            assertEquals("查看 [设计方案](./${formal.id}.md)", vm.uiState.value.editorBody)
            assertNull(vm.uiState.value.wikiLinkTrigger)
            assertTrue(vm.uiState.value.linkCandidates.isEmpty())
        } finally {
            vmScope.cancel()
        }
    }

    @Test
    fun fileConflictPreservesUnsavedDraftAndSupportsReloadOrForceOverwrite() = runTest {
        val delegate = FakeVaultEngine(seedSampleData = false)
        val note = delegate.createNote(title = "原始标题", body = "磁盘原始正文").getOrThrow()
        val conflictVault = ConflictInjectingVaultEngine(delegate)

        val vmScope = newVmScope()
        try {
            val vm = NotesViewModel(
                vaultEngine = conflictVault,
                asrEngine = FakeAsrEngine(),
                audioPlayer = FakeAudioPlayer(),
                settingsStore = FakeSettingsStore(),
                scope = vmScope
            )
            advanceUntilIdle()

            vm.selectNote(note.id)
            advanceUntilIdle()

            vm.onBodyChange("本地未保存的重要修改")
            conflictVault.throwConflictOnce = true
            vm.saveNow()
            advanceUntilIdle()

            // 捕获冲突后必须保留本地草稿，不静默覆盖
            val conflict = vm.uiState.value.conflictState
            assertNotNull(conflict)
            assertEquals("本地未保存的重要修改", vm.uiState.value.editorBody)
            assertEquals("本地未保存的重要修改", conflict!!.pendingBody)
            assertTrue(vm.uiState.value.isDirty)

            // 路径 A：强制覆盖保存
            vm.resolveConflictForceOverwrite()
            advanceUntilIdle()
            assertNull(vm.uiState.value.conflictState)
            assertFalse(vm.uiState.value.isDirty)
            assertEquals("本地未保存的重要修改", delegate.getNote(note.id)?.body)

            // 路径 B：再次制造冲突并选择重新加载最新版本
            vm.onBodyChange("准备放弃的修改")
            conflictVault.throwConflictOnce = true
            vm.saveNow()
            advanceUntilIdle()
            assertNotNull(vm.uiState.value.conflictState)

            vm.resolveConflictReloadLatest()
            advanceUntilIdle()
            assertNull(vm.uiState.value.conflictState)
            assertFalse(vm.uiState.value.isDirty)
            assertEquals("本地未保存的重要修改", vm.uiState.value.editorBody)
        } finally {
            vmScope.cancel()
        }
    }

    @Test
    fun readOnlyTranscriptProtectsBodyAllowsMetadataEditAndSyncsBidirectionalSeek() = runTest {
        val vault = FakeVaultEngine(seedSampleData = false)
        val audioPlayer = FakeAudioPlayer()
        val note = vault.createAudioTranscriptNote(
            title = "周会录音",
            audioVaultRelativePath = "files/weekly.mp3"
        ).getOrThrow()
        val transcriptBody = """
            [00:00:05.000](#t=00:00:05.000) 说话人 1

            我们先同步进度。

            [00:00:30.500](#t=00:00:30.500) 说话人 2

            好的，Android 端进展顺利。
        """.trimIndent()
        vault.writeTranscriptBody(note.id, transcriptBody).getOrThrow()

        val vmScope = newVmScope()
        try {
            val vm = NotesViewModel(
                vaultEngine = vault,
                asrEngine = FakeAsrEngine(),
                audioPlayer = audioPlayer,
                settingsStore = FakeSettingsStore(),
                scope = vmScope
            )
            advanceUntilIdle()

            vm.selectNote(note.id)
            advanceUntilIdle()

            assertEquals(2, vm.uiState.value.transcriptSegments.size)

            // 只读保护：尝试修改正文被忽略
            vm.onBodyChange("非法篡改正文")
            assertEquals(transcriptBody, vm.uiState.value.editorBody)

            // 标题与标签允许正常编辑保存
            vm.onTitleChange("技术周会逐字稿")
            vm.addTag("会议")
            vm.saveNow()
            advanceUntilIdle()

            val saved = vault.getNote(note.id)!!
            assertEquals("技术周会逐字稿", saved.title)
            assertEquals(listOf("会议"), saved.tags)
            assertEquals(transcriptBody, saved.body)

            // 点击时间戳 -> 立即 seekTo(ms, autoPlay = true)
            vm.onTimestampClick(30_500L)
            assertEquals(30_500L, audioPlayer.playbackState.value.positionMs)
            assertTrue(audioPlayer.playbackState.value.isPlaying)

            // 拖动进度条松开 -> seek 并高亮定位对应段落
            vm.onSeekFinished(18_000L)
            assertEquals(18_000L, audioPlayer.playbackState.value.positionMs)
            assertEquals(0, vm.uiState.value.highlightedSegmentIndex)
            assertEquals(0, vm.uiState.value.scrollTarget?.segmentIndex)
        } finally {
            vmScope.cancel()
        }
    }

    @Test
    fun importAudioCreatesNoteImmediatelyAndRoutesToSettingsWhenApiKeyMissing() = runTest {
        val vault = FakeVaultEngine(seedSampleData = false)
        val settings = FakeSettingsStore()
        val spyAsr = SpyAsrEngine()
        val vmScope = newVmScope()
        try {
            val vm = NotesViewModel(
                vaultEngine = vault,
                asrEngine = spyAsr,
                audioPlayer = FakeAudioPlayer(),
                settingsStore = settings,
                scope = vmScope
            )
            val collectedEffects = mutableListOf<NotesUiEffect>()
            val collectJob = vmScope.launch {
                vm.effects.collect { collectedEffects.add(it) }
            }
            advanceUntilIdle()

            // 未配置 API Key：仍先导入 MP3 并创建逐字稿 Note，同时引导前往设置
            vm.importAudioAndTranscribe("standup.mp3", ByteArrayInputStream(byteArrayOf(1, 2, 3)))
            advanceUntilIdle()

            assertEquals(1, vault.notes.value.size)
            val created = vault.notes.value.first()
            assertTrue(created.isReadOnlyTranscript)
            assertEquals("standup", created.title)
            assertTrue(spyAsr.startedNoteIds.isEmpty())
            assertTrue(collectedEffects.contains(NotesUiEffect.OpenSettingsForAsrKey))

            // 配置 API Key 后重试转写 -> 正常调用 AsrEngine
            settings.saveAsrApiKey("sk-demo-key").getOrThrow()
            advanceUntilIdle()
            vm.startOrRetryTranscription(isRetranscribe = false)
            advanceUntilIdle()
            assertEquals(listOf(created.id), spyAsr.startedNoteIds)

            collectJob.cancel()
        } finally {
            vmScope.cancel()
        }
    }

    @Test
    fun saveNowAutoSaveAndDraftPromoteReturnSaveStateToSaved() = runTest {
        val vault = FakeVaultEngine(seedSampleData = false)
        val vmScope = newVmScope()
        try {
            val vm = NotesViewModel(
                vaultEngine = vault,
                asrEngine = FakeAsrEngine(),
                audioPlayer = FakeAudioPlayer(),
                settingsStore = FakeSettingsStore(),
                scope = vmScope,
                autoSaveDebounceMs = 50L
            )
            advanceUntilIdle()

            // 1. 新建草稿 -> 编辑 -> 转正后 saveState 必须回到 Saved（绝不滞留 Saving）
            vm.createDraft()
            advanceUntilIdle()
            assertEquals(SaveState.Idle, vm.uiState.value.saveState)

            vm.onBodyChange("草稿内容")
            assertTrue(vm.uiState.value.isDirty)
            assertEquals(SaveState.Idle, vm.uiState.value.saveState)

            vm.promoteCurrentDraft(title = "正式笔记", tags = listOf("标签1"), notebook = null)
            advanceUntilIdle()
            assertFalse(vm.uiState.value.isDirty)
            assertEquals(SaveState.Saved, vm.uiState.value.saveState)

            // 2. 编辑正式笔记 -> 手动 saveNow -> saveState 回到 Saved
            vm.onBodyChange("更新正文 1")
            assertTrue(vm.uiState.value.isDirty)
            assertEquals(SaveState.Idle, vm.uiState.value.saveState)

            vm.saveNow()
            advanceUntilIdle()
            assertFalse(vm.uiState.value.isDirty)
            assertEquals(SaveState.Saved, vm.uiState.value.saveState)

            // 3. 再次编辑 -> 防抖自动保存 -> saveState 回到 Saved
            vm.onBodyChange("更新正文 2")
            assertEquals(SaveState.Idle, vm.uiState.value.saveState)
            advanceUntilIdle()
            assertFalse(vm.uiState.value.isDirty)
            assertEquals(SaveState.Saved, vm.uiState.value.saveState)
        } finally {
            vmScope.cancel()
        }
    }

    @Test
    fun editWhileSaveInFlightPreservesNewEditAndDoesNotStickAtSaving() = runTest {
        val delegate = FakeVaultEngine(seedSampleData = false)
        val note = delegate.createNote(title = "并发编辑测试", body = "初始").getOrThrow()
        val gate = CompletableDeferred<Unit>()
        val gatedVault = object : VaultEngine by delegate {
            var blockNextUpdate = false
            override suspend fun updateNote(
                noteId: String,
                title: String,
                body: String,
                tags: List<String>,
                notebook: String?
            ): Result<Note> {
                if (blockNextUpdate) {
                    blockNextUpdate = false
                    gate.await()
                }
                return delegate.updateNote(noteId, title, body, tags, notebook)
            }
        }

        val vmScope = newVmScope()
        try {
            val vm = NotesViewModel(
                vaultEngine = gatedVault,
                asrEngine = FakeAsrEngine(),
                audioPlayer = FakeAudioPlayer(),
                settingsStore = FakeSettingsStore(),
                scope = vmScope,
                autoSaveDebounceMs = 50L
            )
            advanceUntilIdle()

            vm.selectNote(note.id)
            advanceUntilIdle()

            vm.onBodyChange("第一次编辑")
            gatedVault.blockNextUpdate = true
            vm.saveNow()

            assertEquals(SaveState.Saving, vm.uiState.value.saveState)

            // 保存进行中继续输入：应保留最新输入并在首次保存返回后回到 Idle，最终自动保存为 Saved
            vm.onBodyChange("第二次最新编辑")
            gate.complete(Unit)
            advanceUntilIdle()

            assertEquals("第二次最新编辑", vm.uiState.value.editorBody)
            assertFalse(vm.uiState.value.isDirty)
            assertEquals(SaveState.Saved, vm.uiState.value.saveState)
            assertEquals("第二次最新编辑", delegate.getNote(note.id)?.body)
        } finally {
            vmScope.cancel()
        }
    }

    private class ConflictInjectingVaultEngine(
        private val delegate: FakeVaultEngine
    ) : VaultEngine by delegate {
        var throwConflictOnce: Boolean = false

        override suspend fun updateNote(
            noteId: String,
            title: String,
            body: String,
            tags: List<String>,
            notebook: String?
        ): Result<Note> {
            if (throwConflictOnce) {
                throwConflictOnce = false
                return Result.failure(VaultException.FileConflict("notes/$noteId.md"))
            }
            return delegate.updateNote(noteId, title, body, tags, notebook)
        }
    }

    private class SpyAsrEngine : AsrEngine {
        private val _statuses = MutableStateFlow<Map<String, AsrTaskStatus>>(emptyMap())
        override val taskStatuses: StateFlow<Map<String, AsrTaskStatus>> = _statuses.asStateFlow()
        val startedNoteIds = mutableListOf<String>()

        override suspend fun startTranscription(noteId: String, isRetranscribe: Boolean): Result<Unit> {
            startedNoteIds.add(noteId)
            return Result.success(Unit)
        }

        override suspend fun confirmReplaceTranscript(noteId: String): Result<Unit> = Result.success(Unit)
        override suspend fun dismissPendingReplacement(noteId: String) = Unit
        override suspend fun cancelTranscription(noteId: String) = Unit
    }
}
