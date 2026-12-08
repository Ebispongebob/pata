package com.pata.android.feature.notes

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.pata.android.core.contract.AsrEngine
import com.pata.android.core.contract.AudioPlayer
import com.pata.android.core.contract.SettingsStore
import com.pata.android.core.contract.VaultEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream

/**
 * Notes 主视图：
 * - 窄屏（手机）：列表 ↔ 唯一编辑器流畅切换
 * - 宽屏（平板）：左草稿/笔记列表 + 右唯一编辑器同屏分栏（绝不引入 Tab）
 */
@Composable
fun NotesScreen(
    vaultEngine: VaultEngine,
    asrEngine: AsrEngine,
    audioPlayer: AudioPlayer,
    settingsStore: SettingsStore,
    selectedNoteId: String?,
    onSelectNote: (String?) -> Unit,
    onOpenTaskInspector: (String) -> Unit,
    onOpenSettingsForAsrKey: () -> Unit,
    onShowMessage: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val viewModel = remember(vaultEngine, asrEngine, audioPlayer, settingsStore) {
        NotesViewModel(
            vaultEngine = vaultEngine,
            asrEngine = asrEngine,
            audioPlayer = audioPlayer,
            settingsStore = settingsStore,
            scope = scope
        )
    }

    val uiState by viewModel.uiState.collectAsState()
    val allNotes by vaultEngine.notes.collectAsState()
    var pendingCursorOffset by remember { mutableStateOf<Pair<Int, Long>?>(null) }
    var pendingAttachmentCursor by remember { mutableIntStateOf(0) }

    // 同步外部传入的 selectedNoteId（如从搜索/Today/Task Inspector 跳转）
    LaunchedEffect(selectedNoteId) {
        viewModel.syncExternalSelection(selectedNoteId)
    }

    // 消费一次性 UI Effects
    LaunchedEffect(viewModel) {
        viewModel.effects.collect { effect ->
            when (effect) {
                is NotesUiEffect.ShowMessage -> onShowMessage(effect.message)
                NotesUiEffect.OpenSettingsForAsrKey -> onOpenSettingsForAsrKey()
                is NotesUiEffect.SelectionChanged -> {
                    if (effect.noteId != selectedNoteId) {
                        onSelectNote(effect.noteId)
                    }
                }
                is NotesUiEffect.UpdateEditorCursor -> {
                    pendingCursorOffset = effect.offset to effect.token
                }
            }
        }
    }

    DisposableEffect(viewModel) {
        onDispose {
            viewModel.onCleared()
            audioPlayer.pause()
        }
    }

    // 导入 MP3 音频文档选择器
    val audioPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val loaded = readUriBytes(context.contentResolver, uri, fallbackName = "recording.mp3")
            if (loaded == null) {
                onShowMessage("无法读取所选音频文件")
            } else {
                val (fileName, bytes) = loaded
                viewModel.importAudioAndTranscribe(fileName, ByteArrayInputStream(bytes))
            }
        }
    }

    // 导入普通附件文档选择器
    val attachmentPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val loaded = readUriBytes(context.contentResolver, uri, fallbackName = "attachment")
            if (loaded == null) {
                onShowMessage("无法读取所选附件文件")
            } else {
                val (fileName, bytes) = loaded
                viewModel.insertAttachmentIntoActiveNote(
                    fileName = fileName,
                    inputStream = ByteArrayInputStream(bytes),
                    cursorOffset = pendingAttachmentCursor
                )
            }
        }
    }

    val triggerImportAudio = {
        audioPickerLauncher.launch(arrayOf("audio/mpeg", "audio/*"))
    }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val isTwoPane = maxWidth >= 720.dp

        if (isTwoPane) {
            Row(modifier = Modifier.fillMaxSize()) {
                NotesListPane(
                    state = uiState,
                    onSelectNote = { viewModel.selectNote(it) },
                    onCreateDraft = { viewModel.createDraft() },
                    onCreateFormalNote = { title, notebook -> viewModel.createFormalNote(title, notebook = notebook) },
                    onImportAudioClick = triggerImportAudio,
                    onSelectFilter = { viewModel.setNotebookFilter(it) },
                    onToggleDraftsExpanded = { viewModel.toggleDraftsExpanded() },
                    onToggleFormalExpanded = { viewModel.toggleFormalExpanded() },
                    onCreateNotebook = { viewModel.createNotebook(it) },
                    onRenameNotebook = { old, new -> viewModel.renameNotebook(old, new) },
                    onDeleteNotebook = { viewModel.deleteNotebook(it) },
                    modifier = Modifier
                        .width(300.dp)
                        .fillMaxHeight()
                )

                VerticalDivider(
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                )

                NoteEditorPane(
                    state = uiState,
                    allNotes = allNotes,
                    showBackButton = false,
                    pendingCursorOffset = pendingCursorOffset,
                    onBack = { viewModel.selectNote(null) },
                    onCreateDraft = { viewModel.createDraft() },
                    onImportAudioClick = triggerImportAudio,
                    onTitleChange = { viewModel.onTitleChange(it) },
                    onBodyChange = { body, cursor -> viewModel.onBodyChange(body, cursor) },
                    onAddTag = { viewModel.addTag(it) },
                    onRemoveTag = { viewModel.removeTag(it) },
                    onSetNotebook = { viewModel.setActiveNoteNotebook(it) },
                    onTogglePreviewMode = { viewModel.togglePreviewMode() },
                    onSaveNow = { viewModel.saveNow() },
                    onDeleteNote = { viewModel.deleteActiveNote() },
                    onPromoteDraft = { title, tags, notebook -> viewModel.promoteCurrentDraft(title, tags, notebook) },
                    onSelectLinkCandidate = { viewModel.selectLinkCandidate(it) },
                    onDismissWikiLinkPopup = { viewModel.dismissWikiLinkPopup() },
                    onRequestInsertAttachment = { cursor ->
                        pendingAttachmentCursor = cursor
                        attachmentPickerLauncher.launch(arrayOf("*/*"))
                    },
                    onToggleBacklinks = { viewModel.toggleBacklinksExpanded() },
                    onOpenLinkedNote = { viewModel.selectNote(it) },
                    onOpenTaskInspector = onOpenTaskInspector,
                    onResolveConflictReload = { viewModel.resolveConflictReloadLatest() },
                    onResolveConflictOverwrite = { viewModel.resolveConflictForceOverwrite() },
                    onDismissConflictForCopy = { viewModel.dismissConflictDialog() },
                    onCopyMessage = onShowMessage,
                    onToggleTranscriptSearch = { viewModel.toggleTranscriptSearch() },
                    onTranscriptSearchQueryChange = { viewModel.onTranscriptSearchQueryChange(it) },
                    onTogglePlayPause = { viewModel.togglePlayPause() },
                    onTimestampClick = { viewModel.onTimestampClick(it) },
                    onSeekFinished = { viewModel.onSeekFinished(it) },
                    onCyclePlaybackSpeed = { viewModel.cyclePlaybackSpeed() },
                    onStartOrRetryTranscription = { isRetranscribe ->
                        viewModel.startOrRetryTranscription(isRetranscribe)
                    },
                    onConfirmReplaceTranscript = { viewModel.confirmReplaceTranscript() },
                    onDismissPendingReplacement = { viewModel.dismissPendingReplacement() },
                    onCancelTranscription = { viewModel.cancelTranscription() },
                    onOpenSettingsForAsrKey = onOpenSettingsForAsrKey,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                )
            }
        } else {
            // 手机单栏模式：列表 ↔ 编辑器流畅切换
            val showingEditor = uiState.activeNote != null
            BackHandler(enabled = showingEditor) {
                viewModel.selectNote(null)
            }

            Crossfade(
                targetState = showingEditor,
                label = "notesPhoneTransition",
                modifier = Modifier.fillMaxSize()
            ) { inEditor ->
                if (inEditor) {
                    NoteEditorPane(
                        state = uiState,
                        allNotes = allNotes,
                        showBackButton = true,
                        pendingCursorOffset = pendingCursorOffset,
                        onBack = { viewModel.selectNote(null) },
                        onCreateDraft = { viewModel.createDraft() },
                        onImportAudioClick = triggerImportAudio,
                        onTitleChange = { viewModel.onTitleChange(it) },
                        onBodyChange = { body, cursor -> viewModel.onBodyChange(body, cursor) },
                        onAddTag = { viewModel.addTag(it) },
                        onRemoveTag = { viewModel.removeTag(it) },
                        onSetNotebook = { viewModel.setActiveNoteNotebook(it) },
                        onTogglePreviewMode = { viewModel.togglePreviewMode() },
                        onSaveNow = { viewModel.saveNow() },
                        onDeleteNote = { viewModel.deleteActiveNote() },
                        onPromoteDraft = { title, tags, notebook ->
                            viewModel.promoteCurrentDraft(title, tags, notebook)
                        },
                        onSelectLinkCandidate = { viewModel.selectLinkCandidate(it) },
                        onDismissWikiLinkPopup = { viewModel.dismissWikiLinkPopup() },
                        onRequestInsertAttachment = { cursor ->
                            pendingAttachmentCursor = cursor
                            attachmentPickerLauncher.launch(arrayOf("*/*"))
                        },
                        onToggleBacklinks = { viewModel.toggleBacklinksExpanded() },
                        onOpenLinkedNote = { viewModel.selectNote(it) },
                        onOpenTaskInspector = onOpenTaskInspector,
                        onResolveConflictReload = { viewModel.resolveConflictReloadLatest() },
                        onResolveConflictOverwrite = { viewModel.resolveConflictForceOverwrite() },
                        onDismissConflictForCopy = { viewModel.dismissConflictDialog() },
                        onCopyMessage = onShowMessage,
                        onToggleTranscriptSearch = { viewModel.toggleTranscriptSearch() },
                        onTranscriptSearchQueryChange = { viewModel.onTranscriptSearchQueryChange(it) },
                        onTogglePlayPause = { viewModel.togglePlayPause() },
                        onTimestampClick = { viewModel.onTimestampClick(it) },
                        onSeekFinished = { viewModel.onSeekFinished(it) },
                        onCyclePlaybackSpeed = { viewModel.cyclePlaybackSpeed() },
                        onStartOrRetryTranscription = { isRetranscribe ->
                            viewModel.startOrRetryTranscription(isRetranscribe)
                        },
                        onConfirmReplaceTranscript = { viewModel.confirmReplaceTranscript() },
                        onDismissPendingReplacement = { viewModel.dismissPendingReplacement() },
                        onCancelTranscription = { viewModel.cancelTranscription() },
                        onOpenSettingsForAsrKey = onOpenSettingsForAsrKey
                    )
                } else {
                    NotesListPane(
                        state = uiState,
                        onSelectNote = { viewModel.selectNote(it) },
                        onCreateDraft = { viewModel.createDraft() },
                        onCreateFormalNote = { title, notebook ->
                            viewModel.createFormalNote(title, notebook = notebook)
                        },
                        onImportAudioClick = triggerImportAudio,
                        onSelectFilter = { viewModel.setNotebookFilter(it) },
                        onToggleDraftsExpanded = { viewModel.toggleDraftsExpanded() },
                        onToggleFormalExpanded = { viewModel.toggleFormalExpanded() },
                        onCreateNotebook = { viewModel.createNotebook(it) },
                        onRenameNotebook = { old, new -> viewModel.renameNotebook(old, new) },
                        onDeleteNotebook = { viewModel.deleteNotebook(it) }
                    )
                }
            }
        }
    }
}

private suspend fun readUriBytes(
    contentResolver: ContentResolver,
    uri: Uri,
    fallbackName: String
): Pair<String, ByteArray>? = withContext(Dispatchers.IO) {
    val displayName = runCatching {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) cursor.getString(idx) else null
            } else {
                null
            }
        }
    }.getOrNull()?.takeIf { it.isNotBlank() }
        ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
        ?: fallbackName

    val bytes = runCatching {
        contentResolver.openInputStream(uri)?.use { it.readBytes() }
    }.getOrNull() ?: return@withContext null

    displayName to bytes
}
