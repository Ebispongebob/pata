package com.pata.android.feature.notes

import com.pata.android.core.contract.AsrEngine
import com.pata.android.core.contract.AudioPlayer
import com.pata.android.core.contract.SettingsStore
import com.pata.android.core.contract.VaultEngine
import com.pata.android.core.model.AsrTaskStatus
import com.pata.android.core.model.AudioPlaybackState
import com.pata.android.core.model.EntityType
import com.pata.android.core.model.LinkCandidate
import com.pata.android.core.model.LinkSource
import com.pata.android.core.model.Note
import com.pata.android.core.model.VaultException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.InputStream

sealed interface NotebookFilter {
    data object All : NotebookFilter
    data object Uncategorized : NotebookFilter
    data class Named(val name: String) : NotebookFilter
}

sealed interface SaveState {
    data object Idle : SaveState
    data object Saving : SaveState
    data object Saved : SaveState
    data class Error(val message: String) : SaveState
}

data class FileConflictState(
    val noteId: String,
    val path: String,
    val message: String,
    val pendingTitle: String,
    val pendingBody: String,
    val pendingTags: List<String>,
    val pendingNotebook: String?
)

data class TranscriptScrollTarget(
    val segmentIndex: Int,
    val token: Long
)

sealed interface NotesUiEffect {
    data class ShowMessage(val message: String) : NotesUiEffect
    data object OpenSettingsForAsrKey : NotesUiEffect
    data class SelectionChanged(val noteId: String?) : NotesUiEffect
    data class UpdateEditorCursor(val offset: Int, val token: Long) : NotesUiEffect
}

data class NotesUiState(
    val notebookFilter: NotebookFilter = NotebookFilter.All,
    val notebooks: List<String> = emptyList(),
    val drafts: List<Note> = emptyList(),
    val formalNotes: List<Note> = emptyList(),
    val draftsExpanded: Boolean = true,
    val formalExpanded: Boolean = true,
    val selectedNoteId: String? = null,
    val activeNote: Note? = null,
    val editorTitle: String = "",
    val editorBody: String = "",
    val editorTags: List<String> = emptyList(),
    val editorNotebook: String? = null,
    val isDirty: Boolean = false,
    val saveState: SaveState = SaveState.Idle,
    val isPreviewMode: Boolean = false,
    val conflictState: FileConflictState? = null,
    val wikiLinkTrigger: WikiLinkTrigger? = null,
    val linkCandidates: List<LinkCandidate> = emptyList(),
    val backlinks: List<LinkSource> = emptyList(),
    val backlinksExpanded: Boolean = false,
    val transcriptSegments: List<TranscriptSegment> = emptyList(),
    val transcriptSearchQuery: String = "",
    val transcriptSearchOpen: Boolean = false,
    val highlightedSegmentIndex: Int? = null,
    val scrollTarget: TranscriptScrollTarget? = null,
    val asrStatus: AsrTaskStatus? = null,
    val asrApiKeyConfigured: Boolean = false,
    val playbackState: AudioPlaybackState = AudioPlaybackState(),
    val playbackSpeed: Float = 1.0f,
    val isImportingAudio: Boolean = false
)

class NotesViewModel(
    private val vaultEngine: VaultEngine,
    private val asrEngine: AsrEngine,
    private val audioPlayer: AudioPlayer,
    private val settingsStore: SettingsStore,
    private val scope: CoroutineScope,
    private val autoSaveDebounceMs: Long = 800L
) {
    private val _uiState = MutableStateFlow(NotesUiState())
    val uiState: StateFlow<NotesUiState> = _uiState.asStateFlow()

    private val _effects = MutableSharedFlow<NotesUiEffect>(extraBufferCapacity = 16)
    val effects: SharedFlow<NotesUiEffect> = _effects.asSharedFlow()

    private var autoSaveJob: Job? = null
    private var wikiLinkJob: Job? = null
    private var backlinksJob: Job? = null
    private var highlightClearJob: Job? = null
    private var lastLoadedAudioPath: String? = null
    private var eventToken: Long = 0L
    private var editVersion: Long = 0L
    private val saveMutex = Mutex()

    // 编辑期间冻结列表顺序，避免每次自动保存导致列表跳位
    private var frozenDraftOrder: List<String>? = null
    private var frozenFormalOrder: List<String>? = null

    init {
        observeSources()
    }

    private fun observeSources() {
        scope.launch {
            combine(
                vaultEngine.notes,
                vaultEngine.notebooks,
                asrEngine.taskStatuses,
                settingsStore.settings,
                audioPlayer.playbackState
            ) { notes, notebooks, asrStatuses, settings, playback ->
                CombinedData(
                    notes = notes,
                    notebooks = notebooks,
                    asrStatuses = asrStatuses,
                    asrApiKeyConfigured = settings.asrApiKeyConfigured,
                    vaultPath = settings.vaultPath,
                    playbackState = playback
                )
            }.collect { data ->
                applyObservedData(data)
            }
        }
    }

    private data class CombinedData(
        val notes: List<Note>,
        val notebooks: List<String>,
        val asrStatuses: Map<String, AsrTaskStatus>,
        val asrApiKeyConfigured: Boolean,
        val vaultPath: String?,
        val playbackState: AudioPlaybackState
    )

    private fun applyObservedData(data: CombinedData) {
        val current = _uiState.value
        val filter = current.notebookFilter
        val activeFilter = when (filter) {
            is NotebookFilter.Named -> {
                if (data.notebooks.any { it.equals(filter.name, ignoreCase = true) }) {
                    filter
                } else {
                    NotebookFilter.All
                }
            }
            else -> filter
        }

        val allDrafts = sortNotesByDefault(data.notes.filter { it.draft })
        val filteredFormal = sortNotesByDefault(
            data.notes.filter { note ->
                !note.draft && when (activeFilter) {
                    NotebookFilter.All -> true
                    NotebookFilter.Uncategorized -> note.notebook.isNullOrBlank()
                    is NotebookFilter.Named -> note.notebook.equals(activeFilter.name, ignoreCase = true)
                }
            }
        )

        val orderedDrafts = applyFrozenOrder(allDrafts, frozenDraftOrder)
        val orderedFormal = applyFrozenOrder(filteredFormal, frozenFormalOrder)

        val selectedId = current.selectedNoteId
        val latestSelected = selectedId?.let { id -> data.notes.firstOrNull { it.id == id } }

        val shouldSyncEditorFromEngine = latestSelected != null && (
            current.activeNote?.id != latestSelected.id ||
                (!current.isDirty && current.conflictState == null) ||
                // 逐字稿正文由 ASR 引擎更新时始终同步正文与段落
                (latestSelected.isReadOnlyTranscript && latestSelected.body != current.editorBody)
            )

        val nextTitle = if (shouldSyncEditorFromEngine) {
            if (current.isDirty && latestSelected.isReadOnlyTranscript && current.activeNote?.id == latestSelected.id) {
                current.editorTitle
            } else {
                latestSelected.title
            }
        } else if (latestSelected == null) {
            ""
        } else {
            current.editorTitle
        }

        val nextBody = if (shouldSyncEditorFromEngine) {
            latestSelected.body
        } else if (latestSelected == null) {
            ""
        } else {
            current.editorBody
        }

        val nextTags = if (shouldSyncEditorFromEngine) {
            if (current.isDirty && latestSelected.isReadOnlyTranscript && current.activeNote?.id == latestSelected.id) {
                current.editorTags
            } else {
                latestSelected.tags
            }
        } else if (latestSelected == null) {
            emptyList()
        } else {
            current.editorTags
        }

        val nextNotebook = if (shouldSyncEditorFromEngine) {
            if (current.isDirty && latestSelected.isReadOnlyTranscript && current.activeNote?.id == latestSelected.id) {
                current.editorNotebook
            } else {
                latestSelected.notebook
            }
        } else if (latestSelected == null) {
            null
        } else {
            current.editorNotebook
        }

        val segments = if (latestSelected?.isReadOnlyTranscript == true) {
            NotesTextUtils.parseTranscriptSegments(latestSelected.body)
        } else {
            emptyList()
        }

        syncAudioPlayerForNote(latestSelected, data.vaultPath)

        _uiState.update { state ->
            state.copy(
                notebookFilter = activeFilter,
                notebooks = data.notebooks,
                drafts = orderedDrafts,
                formalNotes = orderedFormal,
                selectedNoteId = if (latestSelected != null) latestSelected.id else null,
                activeNote = latestSelected,
                editorTitle = nextTitle,
                editorBody = nextBody,
                editorTags = nextTags,
                editorNotebook = nextNotebook,
                isDirty = if (latestSelected == null) false else state.isDirty,
                isPreviewMode = if (latestSelected == null || latestSelected.draft || latestSelected.isReadOnlyTranscript) {
                    false
                } else {
                    state.isPreviewMode
                },
                transcriptSegments = segments,
                asrStatus = latestSelected?.let { data.asrStatuses[it.id] },
                asrApiKeyConfigured = data.asrApiKeyConfigured,
                playbackState = data.playbackState
            )
        }
    }

    private fun syncAudioPlayerForNote(note: Note?, vaultPath: String?) {
        val targetPath = if (note?.isReadOnlyTranscript == true) {
            NotesTextUtils.resolveAudioAbsolutePath(vaultPath, note.audioFile)
        } else {
            null
        }
        if (targetPath != lastLoadedAudioPath) {
            lastLoadedAudioPath = targetPath
            if (targetPath != null) {
                audioPlayer.load(targetPath)
            } else {
                audioPlayer.pause()
            }
        }
    }

    /**
     * 响应外部（例如搜索、Today、Task Inspector）传入的 selectedNoteId。
     */
    fun syncExternalSelection(noteId: String?) {
        if (noteId == _uiState.value.selectedNoteId) return
        if (noteId == null) {
            selectNote(null)
            return
        }
        val target = vaultEngine.notes.value.firstOrNull { it.id == noteId }
        if (target != null) {
            // 确保目标分组展开且在筛选范围内可见
            _uiState.update { state ->
                val adjustedFilter = if (!target.draft && state.notebookFilter is NotebookFilter.Named) {
                    if (target.notebook.equals(state.notebookFilter.name, ignoreCase = true)) {
                        state.notebookFilter
                    } else {
                        NotebookFilter.All
                    }
                } else if (!target.draft && state.notebookFilter is NotebookFilter.Uncategorized && !target.notebook.isNullOrBlank()) {
                    NotebookFilter.All
                } else {
                    state.notebookFilter
                }
                state.copy(
                    notebookFilter = adjustedFilter,
                    draftsExpanded = if (target.draft) true else state.draftsExpanded,
                    formalExpanded = if (!target.draft) true else state.formalExpanded
                )
            }
        }
        selectNote(noteId)
    }

    fun selectNote(noteId: String?) {
        scope.launch {
            if (_uiState.value.selectedNoteId == noteId) return@launch
            if (!flushSaveIfDirty()) return@launch

            clearFrozenOrder()
            autoSaveJob?.cancel()
            wikiLinkJob?.cancel()

            val note = noteId?.let { id ->
                vaultEngine.notes.value.firstOrNull { it.id == id } ?: vaultEngine.getNote(id)
            }

            _uiState.update { state ->
                state.copy(
                    selectedNoteId = note?.id,
                    activeNote = note,
                    editorTitle = note?.title.orEmpty(),
                    editorBody = note?.body.orEmpty(),
                    editorTags = note?.tags.orEmpty(),
                    editorNotebook = note?.notebook,
                    isDirty = false,
                    saveState = SaveState.Idle,
                    isPreviewMode = false,
                    conflictState = null,
                    wikiLinkTrigger = null,
                    linkCandidates = emptyList(),
                    backlinks = emptyList(),
                    backlinksExpanded = false,
                    transcriptSegments = if (note?.isReadOnlyTranscript == true) {
                        NotesTextUtils.parseTranscriptSegments(note.body)
                    } else {
                        emptyList()
                    },
                    transcriptSearchQuery = "",
                    transcriptSearchOpen = false,
                    highlightedSegmentIndex = null,
                    asrStatus = note?.let { asrEngine.taskStatuses.value[it.id] }
                )
            }

            syncAudioPlayerForNote(note, settingsStore.settings.value.vaultPath)
            _effects.tryEmit(NotesUiEffect.SelectionChanged(note?.id))

            if (note != null) {
                loadBacklinks(note.id)
            }
        }
    }

    fun setNotebookFilter(filter: NotebookFilter) {
        scope.launch {
            if (!flushSaveIfDirty()) return@launch
            clearFrozenOrder()
            _uiState.update { it.copy(notebookFilter = filter) }
            recomputeLists()
        }
    }

    fun toggleDraftsExpanded() {
        _uiState.update { it.copy(draftsExpanded = !it.draftsExpanded) }
    }

    fun toggleFormalExpanded() {
        _uiState.update { it.copy(formalExpanded = !it.formalExpanded) }
    }

    fun createDraft() {
        scope.launch {
            if (!flushSaveIfDirty()) return@launch
            clearFrozenOrder()
            vaultEngine.createDraft(body = "")
                .onSuccess { draft ->
                    _uiState.update { it.copy(draftsExpanded = true) }
                    openCreatedNote(draft)
                }
                .onFailure { err ->
                    emitMessage(err.message ?: "创建草稿失败")
                }
        }
    }

    fun createFormalNote(title: String, tags: List<String> = emptyList(), notebook: String? = null) {
        scope.launch {
            if (!flushSaveIfDirty()) return@launch
            val trimmed = title.trim()
            if (trimmed.isEmpty()) {
                emitMessage("正式笔记标题不能为空")
                return@launch
            }
            val targetNotebook = notebook ?: defaultNotebookForCurrentFilter()
            clearFrozenOrder()
            vaultEngine.createNote(
                title = trimmed,
                body = "",
                tags = tags,
                notebook = targetNotebook
            ).onSuccess { note ->
                _uiState.update { it.copy(formalExpanded = true) }
                openCreatedNote(note)
            }.onFailure { err ->
                emitMessage(err.message ?: "创建笔记失败")
            }
        }
    }

    private fun openCreatedNote(note: Note) {
        _uiState.update { state ->
            state.copy(
                selectedNoteId = note.id,
                activeNote = note,
                editorTitle = note.title,
                editorBody = note.body,
                editorTags = note.tags,
                editorNotebook = note.notebook,
                isDirty = false,
                saveState = SaveState.Idle,
                isPreviewMode = false,
                conflictState = null,
                wikiLinkTrigger = null,
                linkCandidates = emptyList(),
                backlinks = emptyList(),
                transcriptSegments = if (note.isReadOnlyTranscript) {
                    NotesTextUtils.parseTranscriptSegments(note.body)
                } else {
                    emptyList()
                },
                asrStatus = asrEngine.taskStatuses.value[note.id]
            )
        }
        syncAudioPlayerForNote(note, settingsStore.settings.value.vaultPath)
        _effects.tryEmit(NotesUiEffect.SelectionChanged(note.id))
        loadBacklinks(note.id)
    }

    // ---------- 编辑与自动保存 ----------

    fun onTitleChange(newTitle: String) {
        val active = _uiState.value.activeNote ?: return
        if (active.draft) return // 草稿态无标题字段
        freezeCurrentOrder()
        editVersion++
        _uiState.update {
            it.copy(
                editorTitle = newTitle,
                isDirty = true,
                saveState = SaveState.Idle
            )
        }
        scheduleAutoSave()
    }

    fun onBodyChange(newBody: String, cursorOffset: Int = newBody.length) {
        val active = _uiState.value.activeNote ?: return
        // 阶段 11 强约束：只读逐字稿正文严禁修改
        if (active.isReadOnlyTranscript) return

        freezeCurrentOrder()
        editVersion++
        val trigger = NotesTextUtils.extractWikiLinkTrigger(newBody, cursorOffset)
        _uiState.update {
            it.copy(
                editorBody = newBody,
                isDirty = true,
                saveState = SaveState.Idle,
                wikiLinkTrigger = trigger,
                linkCandidates = if (trigger == null) emptyList() else it.linkCandidates
            )
        }

        if (trigger != null) {
            queryLinkCandidates(trigger.query)
        } else {
            wikiLinkJob?.cancel()
        }
        scheduleAutoSave()
    }

    fun addTag(rawTag: String) {
        val active = _uiState.value.activeNote ?: return
        if (active.draft) return
        val cleaned = rawTag.trim().removePrefix("#").trim()
        if (cleaned.isEmpty() || cleaned.contains("#")) return
        val existing = _uiState.value.editorTags
        if (existing.any { it.equals(cleaned, ignoreCase = true) }) return

        freezeCurrentOrder()
        editVersion++
        _uiState.update {
            it.copy(
                editorTags = existing + cleaned,
                isDirty = true,
                saveState = SaveState.Idle
            )
        }
        scheduleAutoSave()
    }

    fun removeTag(tag: String) {
        val active = _uiState.value.activeNote ?: return
        if (active.draft) return
        freezeCurrentOrder()
        editVersion++
        _uiState.update {
            it.copy(
                editorTags = it.editorTags.filterNot { existing -> existing.equals(tag, ignoreCase = true) },
                isDirty = true,
                saveState = SaveState.Idle
            )
        }
        scheduleAutoSave()
    }

    fun setActiveNoteNotebook(notebook: String?) {
        val active = _uiState.value.activeNote ?: return
        if (active.draft) return
        val normalized = notebook?.trim()?.ifEmpty { null }
        scope.launch {
            if (_uiState.value.isDirty && !flushSaveIfDirty()) return@launch
            vaultEngine.moveNoteToNotebook(active.id, normalized)
                .onSuccess { updated ->
                    _uiState.update {
                        it.copy(
                            activeNote = updated,
                            editorNotebook = updated.notebook,
                            saveState = SaveState.Saved
                        )
                    }
                    emitMessage(if (normalized == null) "已移至未分类" else "已移至「$normalized」")
                }
                .onFailure { err ->
                    handleSaveException(err, active)
                }
        }
    }

    fun togglePreviewMode() {
        val active = _uiState.value.activeNote ?: return
        if (active.draft || active.isReadOnlyTranscript) return
        _uiState.update { it.copy(isPreviewMode = !it.isPreviewMode, wikiLinkTrigger = null, linkCandidates = emptyList()) }
    }

    fun saveNow() {
        scope.launch {
            flushSaveIfDirty(forceEvenIfClean = true)
        }
    }

    private fun scheduleAutoSave() {
        autoSaveJob?.cancel()
        autoSaveJob = scope.launch {
            delay(autoSaveDebounceMs)
            flushSaveIfDirty()
        }
    }

    suspend fun flushSaveIfDirty(forceEvenIfClean: Boolean = false): Boolean {
        autoSaveJob?.cancel()
        return saveMutex.withLock {
            val state = _uiState.value
            val active = state.activeNote ?: return@withLock true
            if (!state.isDirty && !forceEvenIfClean) return@withLock true
            if (state.conflictState != null) return@withLock false

            if (!active.draft && state.editorTitle.trim().isEmpty()) {
                _uiState.update { it.copy(saveState = SaveState.Error("正式笔记标题不能为空")) }
                return@withLock false
            }

            val versionAtSaveStart = editVersion
            _uiState.update { it.copy(saveState = SaveState.Saving) }

            val bodyToSave = if (active.isReadOnlyTranscript) active.body else state.editorBody
            val titleToSave = if (active.draft) "" else state.editorTitle
            val tagsToSave = if (active.draft) emptyList() else state.editorTags
            val notebookToSave = if (active.draft) null else state.editorNotebook

            try {
                val result = vaultEngine.updateNote(
                    noteId = active.id,
                    title = titleToSave,
                    body = bodyToSave,
                    tags = tagsToSave,
                    notebook = notebookToSave
                )

                result.fold(
                    onSuccess = { saved ->
                        _uiState.update { s ->
                            if (s.activeNote?.id != saved.id) {
                                if (s.saveState == SaveState.Saving) s.copy(saveState = SaveState.Idle) else s
                            } else if (editVersion != versionAtSaveStart) {
                                // 保存期间用户又有新编辑：保留最新草稿与脏标记，回到 Idle 等待下一次自动保存
                                s.copy(
                                    activeNote = saved,
                                    saveState = SaveState.Idle,
                                    conflictState = null
                                )
                            } else {
                                s.copy(
                                    activeNote = saved,
                                    editorTitle = saved.title,
                                    editorBody = saved.body,
                                    editorTags = saved.tags,
                                    editorNotebook = saved.notebook,
                                    isDirty = false,
                                    saveState = SaveState.Saved,
                                    conflictState = null
                                )
                            }
                        }
                        true
                    },
                    onFailure = { err ->
                        handleSaveException(err, active)
                        false
                    }
                )
            } catch (ce: CancellationException) {
                _uiState.update { s ->
                    if (s.saveState == SaveState.Saving) s.copy(saveState = SaveState.Idle) else s
                }
                throw ce
            }
        }
    }

    private fun handleSaveException(err: Throwable, active: Note) {
        val state = _uiState.value
        if (err is VaultException.FileConflict) {
            _uiState.update {
                it.copy(
                    saveState = SaveState.Error("文件已被外部修改"),
                    conflictState = FileConflictState(
                        noteId = active.id,
                        path = err.path,
                        message = err.message ?: "文件已被外部修改，当前编辑已保留",
                        pendingTitle = state.editorTitle,
                        pendingBody = state.editorBody,
                        pendingTags = state.editorTags,
                        pendingNotebook = state.editorNotebook
                    )
                )
            }
        } else {
            val msg = err.message ?: "保存失败"
            _uiState.update { it.copy(saveState = SaveState.Error(msg)) }
            emitMessage(msg)
        }
    }

    // ---------- 冲突解决 ----------

    fun resolveConflictReloadLatest() {
        val conflict = _uiState.value.conflictState ?: return
        scope.launch {
            vaultEngine.rescan()
            val latest = vaultEngine.getNote(conflict.noteId)
            if (latest == null) {
                _uiState.update {
                    it.copy(
                        conflictState = null,
                        selectedNoteId = null,
                        activeNote = null,
                        isDirty = false,
                        saveState = SaveState.Idle
                    )
                }
                emitMessage("该笔记已被外部删除")
                return@launch
            }
            _uiState.update {
                it.copy(
                    activeNote = latest,
                    editorTitle = latest.title,
                    editorBody = latest.body,
                    editorTags = latest.tags,
                    editorNotebook = latest.notebook,
                    isDirty = false,
                    saveState = SaveState.Idle,
                    conflictState = null,
                    transcriptSegments = if (latest.isReadOnlyTranscript) {
                        NotesTextUtils.parseTranscriptSegments(latest.body)
                    } else {
                        emptyList()
                    }
                )
            }
            emitMessage("已重新加载最新版本")
        }
    }

    fun resolveConflictForceOverwrite() {
        val conflict = _uiState.value.conflictState ?: return
        scope.launch {
            saveMutex.withLock {
                _uiState.update { it.copy(saveState = SaveState.Saving) }
                try {
                    // 先刷新磁盘基线，再用保留的编辑内容覆写保存
                    vaultEngine.rescan()
                    val latest = vaultEngine.getNote(conflict.noteId)
                    val bodyToSave = if (latest?.isReadOnlyTranscript == true) latest.body else conflict.pendingBody
                    val isDraft = latest?.draft ?: (_uiState.value.activeNote?.draft == true)
                    vaultEngine.updateNote(
                        noteId = conflict.noteId,
                        title = if (isDraft) "" else conflict.pendingTitle,
                        body = bodyToSave,
                        tags = if (isDraft) emptyList() else conflict.pendingTags,
                        notebook = if (isDraft) null else conflict.pendingNotebook
                    ).onSuccess { saved ->
                        _uiState.update {
                            it.copy(
                                activeNote = saved,
                                editorTitle = saved.title,
                                editorBody = saved.body,
                                editorTags = saved.tags,
                                editorNotebook = saved.notebook,
                                isDirty = false,
                                saveState = SaveState.Saved,
                                conflictState = null
                            )
                        }
                        emitMessage("已覆盖保存当前内容")
                    }.onFailure { err ->
                        _uiState.update { it.copy(saveState = SaveState.Error(err.message ?: "覆盖保存失败")) }
                        emitMessage(err.message ?: "覆盖保存失败")
                    }
                } catch (ce: CancellationException) {
                    _uiState.update { s ->
                        if (s.saveState == SaveState.Saving) s.copy(saveState = SaveState.Idle) else s
                    }
                    throw ce
                }
            }
        }
    }

    fun dismissConflictDialog() {
        // 保留未保存草稿，仅关闭弹窗便于用户复制当前内容
        _uiState.update { it.copy(conflictState = null) }
    }

    // ---------- 草稿原地单向转正（阶段 16） ----------

    fun promoteCurrentDraft(
        title: String,
        tags: List<String> = emptyList(),
        notebook: String? = null
    ) {
        scope.launch {
            val active = _uiState.value.activeNote ?: return@launch
            if (!active.draft) return@launch

            val trimmedTitle = title.trim()
            if (trimmedTitle.isEmpty()) {
                emitMessage("请输入正式笔记标题")
                return@launch
            }

            // 先确保当前草稿正文已落盘，避免丢失未保存正文
            if (_uiState.value.isDirty) {
                val flushed = flushSaveIfDirty()
                if (!flushed) return@launch
            }

            clearFrozenOrder()
            saveMutex.withLock {
                val currentActive = _uiState.value.activeNote ?: return@withLock
                if (!currentActive.draft) return@withLock
                val versionAtPromoteStart = editVersion
                _uiState.update { it.copy(saveState = SaveState.Saving) }
                try {
                    vaultEngine.promoteDraftToNote(
                        noteId = currentActive.id,
                        title = trimmedTitle,
                        tags = tags.filter { it.isNotBlank() && !it.contains("#") },
                        notebook = notebook?.trim()?.ifEmpty { null }
                    ).onSuccess { promoted ->
                        _uiState.update {
                            if (editVersion != versionAtPromoteStart) {
                                it.copy(
                                    activeNote = promoted,
                                    selectedNoteId = promoted.id,
                                    editorTitle = promoted.title,
                                    editorTags = promoted.tags,
                                    editorNotebook = promoted.notebook,
                                    saveState = SaveState.Idle,
                                    formalExpanded = true
                                )
                            } else {
                                it.copy(
                                    activeNote = promoted,
                                    selectedNoteId = promoted.id,
                                    editorTitle = promoted.title,
                                    editorBody = promoted.body,
                                    editorTags = promoted.tags,
                                    editorNotebook = promoted.notebook,
                                    isDirty = false,
                                    saveState = SaveState.Saved,
                                    formalExpanded = true
                                )
                            }
                        }
                        loadBacklinks(promoted.id)
                        emitMessage("已转为正式笔记")
                    }.onFailure { err ->
                        handleSaveException(err, currentActive)
                    }
                } catch (ce: CancellationException) {
                    _uiState.update { s ->
                        if (s.saveState == SaveState.Saving) s.copy(saveState = SaveState.Idle) else s
                    }
                    throw ce
                }
            }
        }
    }

    // ---------- 删除笔记 ----------

    fun deleteActiveNote() {
        val active = _uiState.value.activeNote ?: return
        scope.launch {
            autoSaveJob?.cancel()
            clearFrozenOrder()
            vaultEngine.deleteNote(active.id)
                .onSuccess {
                    audioPlayer.pause()
                    lastLoadedAudioPath = null
                    _uiState.update {
                        it.copy(
                            selectedNoteId = null,
                            activeNote = null,
                            editorTitle = "",
                            editorBody = "",
                            editorTags = emptyList(),
                            editorNotebook = null,
                            isDirty = false,
                            saveState = SaveState.Idle,
                            conflictState = null,
                            backlinks = emptyList(),
                            transcriptSegments = emptyList()
                        )
                    }
                    _effects.tryEmit(NotesUiEffect.SelectionChanged(null))
                    emitMessage(if (active.draft) "已删除草稿" else "已删除笔记")
                }
                .onFailure { err ->
                    emitMessage(err.message ?: "删除失败")
                }
        }
    }

    // ---------- 单层笔记本管理 ----------

    fun createNotebook(name: String) {
        scope.launch {
            if (!flushSaveIfDirty()) return@launch
            vaultEngine.createNotebook(name)
                .onSuccess {
                    emitMessage("已创建笔记本「${name.trim()}」")
                }
                .onFailure { err ->
                    emitMessage(err.message ?: "创建笔记本失败")
                }
        }
    }

    fun renameNotebook(oldName: String, newName: String) {
        scope.launch {
            if (!flushSaveIfDirty()) return@launch
            vaultEngine.renameNotebook(oldName, newName)
                .onSuccess {
                    val trimmed = newName.trim()
                    _uiState.update { state ->
                        val nextFilter = if (state.notebookFilter is NotebookFilter.Named &&
                            state.notebookFilter.name.equals(oldName, ignoreCase = true)
                        ) {
                            NotebookFilter.Named(trimmed)
                        } else {
                            state.notebookFilter
                        }
                        state.copy(notebookFilter = nextFilter)
                    }
                    emitMessage("已重命名为「$trimmed」")
                }
                .onFailure { err ->
                    emitMessage(err.message ?: "重命名笔记本失败")
                }
        }
    }

    fun deleteNotebook(name: String) {
        scope.launch {
            if (!flushSaveIfDirty()) return@launch
            vaultEngine.deleteNotebook(name)
                .onSuccess {
                    _uiState.update { state ->
                        val nextFilter = if (state.notebookFilter is NotebookFilter.Named &&
                            state.notebookFilter.name.equals(name, ignoreCase = true)
                        ) {
                            NotebookFilter.All
                        } else {
                            state.notebookFilter
                        }
                        state.copy(notebookFilter = nextFilter)
                    }
                    emitMessage("已删除笔记本「$name」，笔记已移至未分类")
                }
                .onFailure { err ->
                    emitMessage(err.message ?: "删除笔记本失败")
                }
        }
    }

    // ---------- `[[` 引用与附件导入（阶段 4/7/9） ----------

    private fun queryLinkCandidates(query: String) {
        wikiLinkJob?.cancel()
        wikiLinkJob = scope.launch {
            val draftIds = vaultEngine.notes.value.filter { it.draft }.map { it.id }.toSet()
            val candidates = vaultEngine.queryLinkCandidates(query)
                .filterNot { candidate ->
                    candidate is LinkCandidate.NoteCandidate && draftIds.contains(candidate.noteId)
                }
            _uiState.update { state ->
                if (state.wikiLinkTrigger != null) {
                    state.copy(linkCandidates = candidates)
                } else {
                    state.copy(linkCandidates = emptyList())
                }
            }
        }
    }

    fun dismissWikiLinkPopup() {
        wikiLinkJob?.cancel()
        _uiState.update { it.copy(wikiLinkTrigger = null, linkCandidates = emptyList()) }
    }

    fun selectLinkCandidate(candidate: LinkCandidate) {
        val state = _uiState.value
        val active = state.activeNote ?: return
        val trigger = state.wikiLinkTrigger ?: return
        if (active.isReadOnlyTranscript) return

        scope.launch {
            val markdownLink = when (candidate) {
                is LinkCandidate.FileCandidate -> {
                    val fileResource = vaultEngine.files.value.firstOrNull { it.path == candidate.relativePath }
                    if (fileResource != null) {
                        vaultEngine.buildRelativeFileMarkdownLink(
                            hostType = EntityType.NOTE,
                            hostId = active.id,
                            fileResource = fileResource
                        ).getOrElse {
                            NotesTextUtils.buildRelativeMarkdownLink(active, candidate)
                        }
                    } else {
                        NotesTextUtils.buildRelativeMarkdownLink(active, candidate)
                    }
                }
                is LinkCandidate.NoteCandidate -> {
                    NotesTextUtils.buildRelativeMarkdownLink(active, candidate)
                }
            }

            val (updatedBody, newCursor) = NotesTextUtils.applyWikiLinkReplacement(
                text = state.editorBody,
                trigger = trigger,
                markdownLink = markdownLink
            )

            freezeCurrentOrder()
            editVersion++
            _uiState.update {
                it.copy(
                    editorBody = updatedBody,
                    isDirty = true,
                    saveState = SaveState.Idle,
                    wikiLinkTrigger = null,
                    linkCandidates = emptyList()
                )
            }
            _effects.tryEmit(NotesUiEffect.UpdateEditorCursor(newCursor, ++eventToken))
            scheduleAutoSave()
        }
    }

    fun insertAttachmentIntoActiveNote(
        fileName: String,
        inputStream: InputStream,
        cursorOffset: Int
    ) {
        val state = _uiState.value
        val active = state.activeNote ?: return
        if (active.isReadOnlyTranscript) {
            emitMessage("只读逐字稿正文不可插入附件")
            return
        }

        scope.launch {
            vaultEngine.importFile(fileName, inputStream)
                .onSuccess { resource ->
                    val link = vaultEngine.buildRelativeFileMarkdownLink(
                        hostType = EntityType.NOTE,
                        hostId = active.id,
                        fileResource = resource
                    ).getOrElse {
                        NotesTextUtils.buildRelativeMarkdownLink(
                            active,
                            LinkCandidate.FileCandidate(
                                displayName = resource.name,
                                relativePath = resource.path,
                                ext = resource.ext
                            )
                        )
                    }

                    val currentBody = _uiState.value.editorBody
                    val safeCursor = cursorOffset.coerceIn(0, currentBody.length)
                    val updatedBody = buildString {
                        append(currentBody, 0, safeCursor)
                        append(link)
                        append(currentBody, safeCursor, currentBody.length)
                    }
                    val newCursor = safeCursor + link.length

                    freezeCurrentOrder()
                    editVersion++
                    _uiState.update {
                        it.copy(
                            editorBody = updatedBody,
                            isDirty = true,
                            saveState = SaveState.Idle
                        )
                    }
                    _effects.tryEmit(NotesUiEffect.UpdateEditorCursor(newCursor, ++eventToken))
                    scheduleAutoSave()
                    emitMessage("已插入附件「${resource.name}」")
                }
                .onFailure { err ->
                    emitMessage(err.message ?: "导入附件失败")
                }
        }
    }

    // ---------- Backlinks ----------

    fun toggleBacklinksExpanded() {
        val nextExpanded = !_uiState.value.backlinksExpanded
        _uiState.update { it.copy(backlinksExpanded = nextExpanded) }
        val activeId = _uiState.value.activeNote?.id
        if (nextExpanded && activeId != null) {
            loadBacklinks(activeId)
        }
    }

    fun refreshBacklinks() {
        _uiState.value.activeNote?.id?.let { loadBacklinks(it) }
    }

    private fun loadBacklinks(noteId: String) {
        backlinksJob?.cancel()
        backlinksJob = scope.launch {
            val sources = vaultEngine.getNoteBacklinks(noteId)
            _uiState.update { state ->
                if (state.activeNote?.id == noteId) {
                    state.copy(backlinks = sources)
                } else {
                    state
                }
            }
        }
    }

    // ---------- MP3 导入、ASR 转写与只读逐字稿播放（阶段 11） ----------

    fun importAudioAndTranscribe(fileName: String, inputStream: InputStream) {
        scope.launch {
            if (!flushSaveIfDirty()) return@launch
            if (!fileName.lowercase().endsWith(".mp3")) {
                emitMessage("首版语音转写仅支持 MP3 音频文件")
                return@launch
            }

            _uiState.update { it.copy(isImportingAudio = true) }
            try {
                val importedFile = vaultEngine.importFile(fileName, inputStream).getOrElse { err ->
                    emitMessage(err.message ?: "导入音频文件失败")
                    return@launch
                }

                val defaultTitle = importedFile.name.substringBeforeLast('.').ifBlank { "语音逐字稿" }
                val targetNotebook = defaultNotebookForCurrentFilter()
                clearFrozenOrder()

                val note = vaultEngine.createAudioTranscriptNote(
                    title = defaultTitle,
                    audioVaultRelativePath = importedFile.path,
                    notebook = targetNotebook
                ).getOrElse { err ->
                    emitMessage(err.message ?: "创建逐字稿笔记失败")
                    return@launch
                }

                _uiState.update { it.copy(formalExpanded = true) }
                openCreatedNote(note)

                if (!settingsStore.settings.value.asrApiKeyConfigured) {
                    emitMessage("已导入音频并创建笔记，请先在设置中配置语音转写 API Key")
                    _effects.tryEmit(NotesUiEffect.OpenSettingsForAsrKey)
                } else {
                    asrEngine.startTranscription(note.id, isRetranscribe = false)
                        .onFailure { err ->
                            emitMessage(err.message ?: "启动语音转写失败")
                        }
                }
            } finally {
                _uiState.update { it.copy(isImportingAudio = false) }
            }
        }
    }

    fun startOrRetryTranscription(isRetranscribe: Boolean) {
        val active = _uiState.value.activeNote ?: return
        if (!active.isReadOnlyTranscript) return

        scope.launch {
            if (!settingsStore.settings.value.asrApiKeyConfigured) {
                emitMessage("请先在设置中配置阿里云百炼 API Key")
                _effects.tryEmit(NotesUiEffect.OpenSettingsForAsrKey)
                return@launch
            }
            asrEngine.startTranscription(active.id, isRetranscribe = isRetranscribe)
                .onFailure { err ->
                    emitMessage(err.message ?: "启动转写失败")
                }
        }
    }

    fun confirmReplaceTranscript() {
        val active = _uiState.value.activeNote ?: return
        scope.launch {
            asrEngine.confirmReplaceTranscript(active.id)
                .onSuccess {
                    emitMessage("已替换为最新逐字稿")
                }
                .onFailure { err ->
                    emitMessage(err.message ?: "替换逐字稿失败")
                }
        }
    }

    fun dismissPendingReplacement() {
        val active = _uiState.value.activeNote ?: return
        scope.launch {
            asrEngine.dismissPendingReplacement(active.id)
            emitMessage("已保留原逐字稿")
        }
    }

    fun cancelTranscription() {
        val active = _uiState.value.activeNote ?: return
        scope.launch {
            asrEngine.cancelTranscription(active.id)
            emitMessage("已取消转写任务")
        }
    }

    fun toggleTranscriptSearch() {
        _uiState.update { state ->
            val nextOpen = !state.transcriptSearchOpen
            state.copy(
                transcriptSearchOpen = nextOpen,
                transcriptSearchQuery = if (nextOpen) state.transcriptSearchQuery else ""
            )
        }
    }

    fun onTranscriptSearchQueryChange(query: String) {
        _uiState.update { it.copy(transcriptSearchQuery = query) }
    }

    fun togglePlayPause() {
        audioPlayer.togglePlayPause()
    }

    fun onTimestampClick(timestampMs: Long) {
        audioPlayer.seekTo(timestampMs.coerceAtLeast(0L), autoPlay = true)
    }

    /**
     * 拖动进度条松开后：seek 音频并定位高亮对应逐字稿段落（不干扰正常播放滚动）。
     */
    fun onSeekFinished(positionMs: Long) {
        val safePos = positionMs.coerceAtLeast(0L)
        audioPlayer.seekTo(safePos, autoPlay = false)

        val targetIndex = NotesTextUtils.findSegmentIndexForPosition(
            segments = _uiState.value.transcriptSegments,
            positionMs = safePos
        )
        if (targetIndex >= 0) {
            val token = ++eventToken
            _uiState.update {
                it.copy(
                    highlightedSegmentIndex = targetIndex,
                    scrollTarget = TranscriptScrollTarget(segmentIndex = targetIndex, token = token)
                )
            }
            highlightClearJob?.cancel()
            highlightClearJob = scope.launch {
                delay(2400L)
                _uiState.update { s ->
                    if (s.highlightedSegmentIndex == targetIndex) {
                        s.copy(highlightedSegmentIndex = null)
                    } else {
                        s
                    }
                }
            }
        }
    }

    fun cyclePlaybackSpeed() {
        val speeds = listOf(0.75f, 1.0f, 1.25f, 1.5f, 2.0f)
        val current = _uiState.value.playbackSpeed
        val idx = speeds.indexOfFirst { it == current }
        val next = speeds[(idx + 1) % speeds.size]
        _uiState.update { it.copy(playbackSpeed = next) }
    }

    fun onCleared() {
        autoSaveJob?.cancel()
        wikiLinkJob?.cancel()
        backlinksJob?.cancel()
        highlightClearJob?.cancel()
        _uiState.update { s ->
            if (s.saveState == SaveState.Saving) s.copy(saveState = SaveState.Idle) else s
        }
    }

    // ---------- 辅助方法 ----------

    private fun defaultNotebookForCurrentFilter(): String? {
        return when (val filter = _uiState.value.notebookFilter) {
            is NotebookFilter.Named -> filter.name
            NotebookFilter.All, NotebookFilter.Uncategorized -> null
        }
    }

    private fun freezeCurrentOrder() {
        if (frozenDraftOrder == null) {
            frozenDraftOrder = _uiState.value.drafts.map { it.id }
        }
        if (frozenFormalOrder == null) {
            frozenFormalOrder = _uiState.value.formalNotes.map { it.id }
        }
    }

    private fun clearFrozenOrder() {
        frozenDraftOrder = null
        frozenFormalOrder = null
    }

    private fun recomputeLists() {
        val current = _uiState.value
        val notes = vaultEngine.notes.value
        val filter = current.notebookFilter
        val drafts = sortNotesByDefault(notes.filter { it.draft })
        val formal = sortNotesByDefault(
            notes.filter { note ->
                !note.draft && when (filter) {
                    NotebookFilter.All -> true
                    NotebookFilter.Uncategorized -> note.notebook.isNullOrBlank()
                    is NotebookFilter.Named -> note.notebook.equals(filter.name, ignoreCase = true)
                }
            }
        )
        _uiState.update { it.copy(drafts = drafts, formalNotes = formal) }
    }

    private fun sortNotesByDefault(notes: List<Note>): List<Note> {
        return notes.sortedWith(
            compareByDescending<Note> { it.updatedAt }
                .thenByDescending { it.createdAt }
                .thenBy { it.id }
        )
    }

    private fun applyFrozenOrder(notes: List<Note>, frozenIds: List<String>?): List<Note> {
        if (frozenIds.isNullOrEmpty()) return notes
        val orderMap = frozenIds.withIndex().associate { it.value to it.index }
        return notes.sortedWith(
            compareBy<Note> { orderMap[it.id] ?: Int.MAX_VALUE }
                .thenByDescending { it.updatedAt }
                .thenByDescending { it.createdAt }
                .thenBy { it.id }
        )
    }

    private fun emitMessage(msg: String) {
        _effects.tryEmit(NotesUiEffect.ShowMessage(msg))
    }
}
