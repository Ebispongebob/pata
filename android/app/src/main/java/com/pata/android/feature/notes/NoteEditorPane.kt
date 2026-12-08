package com.pata.android.feature.notes

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.ClickableText
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.AudioFile
import androidx.compose.material.icons.outlined.CheckBox
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.automirrored.outlined.FormatListBulleted
import androidx.compose.material.icons.automirrored.outlined.InsertDriveFile
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Title
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pata.android.core.model.EntityType
import com.pata.android.core.model.LinkCandidate
import com.pata.android.core.model.LinkSource
import com.pata.android.core.model.Note
import com.pata.android.ui.theme.PataColors

@Composable
internal fun NoteEditorPane(
    state: NotesUiState,
    allNotes: List<Note>,
    showBackButton: Boolean,
    pendingCursorOffset: Pair<Int, Long>?,
    onBack: () -> Unit,
    onCreateDraft: () -> Unit,
    onImportAudioClick: () -> Unit,
    onTitleChange: (String) -> Unit,
    onBodyChange: (body: String, cursorOffset: Int) -> Unit,
    onAddTag: (String) -> Unit,
    onRemoveTag: (String) -> Unit,
    onSetNotebook: (String?) -> Unit,
    onTogglePreviewMode: () -> Unit,
    onSaveNow: () -> Unit,
    onDeleteNote: () -> Unit,
    onPromoteDraft: (title: String, tags: List<String>, notebook: String?) -> Unit,
    onSelectLinkCandidate: (LinkCandidate) -> Unit,
    onDismissWikiLinkPopup: () -> Unit,
    onRequestInsertAttachment: (cursorOffset: Int) -> Unit,
    onToggleBacklinks: () -> Unit,
    onOpenLinkedNote: (String) -> Unit,
    onOpenTaskInspector: (String) -> Unit,
    onResolveConflictReload: () -> Unit,
    onResolveConflictOverwrite: () -> Unit,
    onDismissConflictForCopy: () -> Unit,
    onCopyMessage: (String) -> Unit,
    onToggleTranscriptSearch: () -> Unit,
    onTranscriptSearchQueryChange: (String) -> Unit,
    onTogglePlayPause: () -> Unit,
    onTimestampClick: (Long) -> Unit,
    onSeekFinished: (Long) -> Unit,
    onCyclePlaybackSpeed: () -> Unit,
    onStartOrRetryTranscription: (isRetranscribe: Boolean) -> Unit,
    onConfirmReplaceTranscript: () -> Unit,
    onDismissPendingReplacement: () -> Unit,
    onCancelTranscription: () -> Unit,
    onOpenSettingsForAsrKey: () -> Unit,
    modifier: Modifier = Modifier
) {
    val activeNote = state.activeNote
    if (activeNote == null) {
        EmptyEditorPlaceholder(
            onCreateDraft = onCreateDraft,
            onImportAudioClick = onImportAudioClick,
            modifier = modifier
        )
        return
    }

    var bodyFieldValue by remember(activeNote.id) {
        mutableStateOf(
            TextFieldValue(
                text = state.editorBody,
                selection = TextRange(state.editorBody.length)
            )
        )
    }

    // 同步来自 ViewModel 的正文更新（例如插入 [[ 链接、插入附件或重新加载冲突版本），保留光标
    LaunchedEffect(state.editorBody, activeNote.id) {
        if (bodyFieldValue.text != state.editorBody) {
            val safeOffset = bodyFieldValue.selection.end.coerceIn(0, state.editorBody.length)
            bodyFieldValue = TextFieldValue(
                text = state.editorBody,
                selection = TextRange(safeOffset)
            )
        }
    }

    LaunchedEffect(pendingCursorOffset?.second) {
        val target = pendingCursorOffset ?: return@LaunchedEffect
        val safeOffset = target.first.coerceIn(0, bodyFieldValue.text.length)
        bodyFieldValue = bodyFieldValue.copy(selection = TextRange(safeOffset))
    }

    var showPromoteDialog by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var showAddTagDialog by remember { mutableStateOf(false) }
    var notebookMenuExpanded by remember { mutableStateOf(false) }

    val clipboardManager = LocalClipboardManager.current

    Column(
        modifier = modifier
            .fillMaxSize()
            .imePadding()
    ) {
        // 顶部编辑栏
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            if (showBackButton) {
                IconButton(onClick = onBack) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "返回笔记列表"
                    )
                }
            }

            // 保存状态指示（草稿态静默不显示普通的「已保存」）
            SaveStatusChip(
                isDraft = activeNote.draft,
                saveState = state.saveState,
                isDirty = state.isDirty,
                onRetrySave = onSaveNow
            )

            Spacer(modifier = Modifier.weight(1f))

            if (activeNote.draft) {
                FilledTonalButton(
                    onClick = { showPromoteDialog = true },
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Text("转为笔记")
                }
            } else {
                // 所属笔记本切换
                Box {
                    TextButton(onClick = { notebookMenuExpanded = true }) {
                        Icon(
                            imageVector = Icons.Outlined.Folder,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = state.editorNotebook ?: "未分类",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    DropdownMenu(
                        expanded = notebookMenuExpanded,
                        onDismissRequest = { notebookMenuExpanded = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text("未分类") },
                            onClick = {
                                notebookMenuExpanded = false
                                onSetNotebook(null)
                            }
                        )
                        state.notebooks.forEach { nb ->
                            DropdownMenuItem(
                                text = { Text(nb) },
                                onClick = {
                                    notebookMenuExpanded = false
                                    onSetNotebook(nb)
                                }
                            )
                        }
                    }
                }

                if (activeNote.isReadOnlyTranscript) {
                    IconButton(onClick = onToggleTranscriptSearch) {
                        Icon(
                            imageVector = Icons.Outlined.Search,
                            contentDescription = "在逐字稿中搜索"
                        )
                    }
                } else {
                    IconButton(onClick = onTogglePreviewMode) {
                        Icon(
                            imageVector = if (state.isPreviewMode) Icons.Outlined.Edit else Icons.Outlined.Visibility,
                            contentDescription = if (state.isPreviewMode) "切换编辑" else "预览 Markdown"
                        )
                    }
                }
            }

            IconButton(onClick = { showDeleteConfirm = true }) {
                Icon(
                    imageVector = Icons.Outlined.Delete,
                    contentDescription = if (activeNote.draft) "删除草稿" else "删除笔记",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))

        // 主体编辑 / 逐字稿区域
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // 正式笔记（含只读逐字稿）展示可编辑标题与标签；草稿态不展示标题与标签
            if (!activeNote.draft) {
                BasicTextField(
                    value = state.editorTitle,
                    onValueChange = onTitleChange,
                    textStyle = MaterialTheme.typography.headlineSmall.copy(
                        color = MaterialTheme.colorScheme.onSurface
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    singleLine = true,
                    decorationBox = { inner ->
                        Box(modifier = Modifier.fillMaxWidth()) {
                            if (state.editorTitle.isEmpty()) {
                                Text(
                                    text = "输入笔记标题",
                                    style = MaterialTheme.typography.headlineSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                                )
                            }
                            inner()
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )

                NoteTagsEditorRow(
                    tags = state.editorTags,
                    onAddClick = { showAddTagDialog = true },
                    onRemoveTag = onRemoveTag
                )
            }

            if (activeNote.isReadOnlyTranscript) {
                // 阶段 11：只读逐字稿正文 + 顶部原生音频播放器
                TranscriptNoteView(
                    note = activeNote,
                    state = state,
                    onTogglePlayPause = onTogglePlayPause,
                    onTimestampClick = onTimestampClick,
                    onSeekFinished = onSeekFinished,
                    onCyclePlaybackSpeed = onCyclePlaybackSpeed,
                    onStartOrRetryTranscription = onStartOrRetryTranscription,
                    onConfirmReplaceTranscript = onConfirmReplaceTranscript,
                    onDismissPendingReplacement = onDismissPendingReplacement,
                    onCancelTranscription = onCancelTranscription,
                    onOpenSettingsForAsrKey = onOpenSettingsForAsrKey,
                    onSearchQueryChange = onTranscriptSearchQueryChange,
                    onCloseSearch = onToggleTranscriptSearch,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                )
            } else if (state.isPreviewMode) {
                // 轻量 Markdown 预览模式
                MarkdownPreviewArea(
                    markdown = state.editorBody,
                    allNotes = allNotes,
                    onOpenNote = onOpenLinkedNote,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                )
            } else {
                // Markdown 正文编辑器 + `[[` 候选浮层
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                ) {
                    val scrollState = rememberScrollState()
                    BasicTextField(
                        value = bodyFieldValue,
                        onValueChange = { updated ->
                            bodyFieldValue = updated
                            onBodyChange(updated.text, updated.selection.end)
                        },
                        textStyle = MaterialTheme.typography.bodyLarge.copy(
                            color = MaterialTheme.colorScheme.onSurface
                        ),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        decorationBox = { inner ->
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .verticalScroll(scrollState)
                            ) {
                                if (bodyFieldValue.text.isEmpty()) {
                                    Text(
                                        text = if (activeNote.draft) {
                                            "直接开始写，无需先想标题…"
                                        } else {
                                            "使用 Markdown 记录，输入 [[ 引用笔记或附件…"
                                        },
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                                    )
                                }
                                inner()
                            }
                        },
                        modifier = Modifier.fillMaxSize()
                    )

                    // `[[` 实时候选浮层（正式 Note + files/ 附件，不含草稿）
                    if (state.wikiLinkTrigger != null) {
                        WikiLinkCandidatePopup(
                            query = state.wikiLinkTrigger.query,
                            candidates = state.linkCandidates,
                            onSelect = onSelectLinkCandidate,
                            onDismiss = onDismissWikiLinkPopup,
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .fillMaxWidth()
                                .padding(bottom = 4.dp)
                        )
                    }
                }
            }
        }

        // 底部可展开「被引用来源（Backlinks）」面板（仅正式笔记展示）
        if (!activeNote.draft) {
            BacklinksPanel(
                backlinks = state.backlinks,
                expanded = state.backlinksExpanded,
                onToggle = onToggleBacklinks,
                onOpenNote = onOpenLinkedNote,
                onOpenTask = onOpenTaskInspector
            )
        }

        // 底部快捷工具栏（仅可编辑笔记与草稿在编辑模式展示）
        if (!activeNote.isReadOnlyTranscript && !state.isPreviewMode) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
            MarkdownQuickToolbar(
                onInsertWikiLink = {
                    val inserted = insertAtCursor(bodyFieldValue, "[[")
                    bodyFieldValue = inserted
                    onBodyChange(inserted.text, inserted.selection.end)
                },
                onInsertAttachment = {
                    onRequestInsertAttachment(bodyFieldValue.selection.end)
                },
                onInsertHeading = {
                    val inserted = insertAtLineStart(bodyFieldValue, "## ")
                    bodyFieldValue = inserted
                    onBodyChange(inserted.text, inserted.selection.end)
                },
                onInsertBullet = {
                    val inserted = insertAtLineStart(bodyFieldValue, "- ")
                    bodyFieldValue = inserted
                    onBodyChange(inserted.text, inserted.selection.end)
                },
                onInsertCodeBlock = {
                    val inserted = insertAtCursor(bodyFieldValue, "\n```\n\n```\n", cursorDeltaFromInsertStart = 5)
                    bodyFieldValue = inserted
                    onBodyChange(inserted.text, inserted.selection.end)
                },
                onSaveNow = onSaveNow
            )
        }
    }

    // 草稿转正弹窗（单向原地转正）
    if (showPromoteDialog && activeNote.draft) {
        PromoteDraftDialog(
            notebooks = state.notebooks,
            onDismiss = { showPromoteDialog = false },
            onConfirm = { title, tags, notebook ->
                showPromoteDialog = false
                onPromoteDraft(title, tags, notebook)
            }
        )
    }

    // 添加标签弹窗
    if (showAddTagDialog) {
        AddTagDialog(
            onDismiss = { showAddTagDialog = false },
            onConfirm = { tag ->
                showAddTagDialog = false
                onAddTag(tag)
            }
        )
    }

    // 删除确认弹窗
    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text(if (activeNote.draft) "删除草稿" else "删除笔记") },
            text = {
                Text(
                    if (activeNote.draft) {
                        "删除后该草稿无法恢复，关联的 files/ 附件文件不会被删除。"
                    } else {
                        "确定删除「${activeNote.title}」？关联的 files/ 附件文件不会被删除。"
                    }
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteConfirm = false
                        onDeleteNote()
                    }
                ) {
                    Text("删除", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) {
                    Text("取消")
                }
            }
        )
    }

    // 保存冲突处理弹窗（绝不静默丢数据）
    val conflict = state.conflictState
    if (conflict != null) {
        AlertDialog(
            onDismissRequest = onDismissConflictForCopy,
            title = { Text("文件保存冲突") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(conflict.message)
                    Text(
                        text = "当前编辑内容已保留在编辑区中，您可以选择重新加载最新版本、强制覆盖，或先复制当前内容。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TextButton(
                        onClick = {
                            val combined = buildString {
                                if (conflict.pendingTitle.isNotBlank()) {
                                    appendLine(conflict.pendingTitle)
                                    appendLine()
                                }
                                append(conflict.pendingBody)
                            }
                            clipboardManager.setText(AnnotatedString(combined))
                            onCopyMessage("已复制当前编辑内容到剪贴板")
                            onDismissConflictForCopy()
                        }
                    ) {
                        Text("复制当前内容")
                    }
                    TextButton(onClick = onResolveConflictReload) {
                        Text("重新加载最新")
                    }
                    Button(onClick = onResolveConflictOverwrite) {
                        Text("强制覆盖保存")
                    }
                }
            }
        )
    }
}

@Composable
private fun EmptyEditorPlaceholder(
    onCreateDraft: () -> Unit,
    onImportAudioClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.padding(24.dp)
        ) {
            Icon(
                imageVector = Icons.Outlined.EditNote,
                contentDescription = null,
                modifier = Modifier.size(36.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
            )
            Text(
                text = "选择一篇笔记，或随手写一条草稿",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                FilledTonalButton(onClick = onCreateDraft) {
                    Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("新建草稿")
                }
                OutlinedButton(onClick = onImportAudioClick) {
                    Icon(Icons.Outlined.AudioFile, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("导入 MP3")
                }
            }
        }
    }
}

@Composable
private fun SaveStatusChip(
    isDraft: Boolean,
    saveState: SaveState,
    isDirty: Boolean,
    onRetrySave: () -> Unit
) {
    when (saveState) {
        SaveState.Saving -> {
            Text(
                text = "保存中…",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        is SaveState.Error -> {
            Text(
                text = saveState.message,
                style = MaterialTheme.typography.labelMedium,
                color = PataColors.SemanticError,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.clickable(onClick = onRetrySave)
            )
        }
        SaveState.Saved -> {
            if (!isDraft) {
                Text(
                    text = "已保存",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f)
                )
            }
        }
        SaveState.Idle -> {
            if (isDirty && !isDraft) {
                Text(
                    text = "未保存",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NoteTagsEditorRow(
    tags: List<String>,
    onAddClick: () -> Unit,
    onRemoveTag: (String) -> Unit
) {
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        tags.forEach { tag ->
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = MaterialTheme.colorScheme.surfaceVariant
            ) {
                Row(
                    modifier = Modifier.padding(start = 8.dp, end = 4.dp, top = 3.dp, bottom = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = "#$tag",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = "移除标签 $tag",
                        modifier = Modifier
                            .size(14.dp)
                            .clickable { onRemoveTag(tag) },
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        Surface(
            onClick = onAddClick,
            shape = RoundedCornerShape(8.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.Add,
                    contentDescription = null,
                    modifier = Modifier.size(13.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = "标签",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun WikiLinkCandidatePopup(
    query: String,
    candidates: List<LinkCandidate>,
    onSelect: (LinkCandidate) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        tonalElevation = 6.dp,
        shadowElevation = 4.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (query.isBlank()) "引用笔记或附件" else "匹配「$query」",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f)
                )
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.size(24.dp)
                ) {
                    Icon(Icons.Outlined.Close, contentDescription = "关闭候选", modifier = Modifier.size(16.dp))
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))

            if (candidates.isEmpty()) {
                Text(
                    text = "没有匹配的正式笔记或附件",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(12.dp)
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 200.dp)
                ) {
                    items(
                        items = candidates,
                        key = { c ->
                            when (c) {
                                is LinkCandidate.NoteCandidate -> "note-${c.noteId}"
                                is LinkCandidate.FileCandidate -> "file-${c.relativePath}"
                            }
                        }
                    ) { candidate ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSelect(candidate) }
                                .padding(horizontal = 12.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = when (candidate) {
                                    is LinkCandidate.NoteCandidate -> Icons.Outlined.Description
                                    is LinkCandidate.FileCandidate -> Icons.AutoMirrored.Outlined.InsertDriveFile
                                },
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = candidate.displayName,
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (candidate is LinkCandidate.NoteCandidate && candidate.isDuplicateTitle) {
                                    Text(
                                        text = candidate.relativePath,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                } else if (candidate is LinkCandidate.FileCandidate) {
                                    Text(
                                        text = candidate.relativePath,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BacklinksPanel(
    backlinks: List<LinkSource>,
    expanded: Boolean,
    onToggle: () -> Unit,
    onOpenNote: (String) -> Unit,
    onOpenTask: (String) -> Unit
) {
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onToggle)
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Outlined.Link,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = "被引用来源 (${backlinks.size})",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f)
            )
            Icon(
                imageVector = if (expanded) Icons.Outlined.ExpandMore else Icons.Outlined.ExpandLess,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        if (expanded) {
            if (backlinks.isEmpty()) {
                Text(
                    text = "暂无其他笔记或任务引用此笔记",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 10.dp)
                )
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 160.dp)
                        .verticalScroll(rememberScrollState())
                        .padding(start = 12.dp, end = 12.dp, bottom = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    backlinks.forEach { source ->
                        Surface(
                            onClick = {
                                when (source.type) {
                                    EntityType.NOTE -> onOpenNote(source.id)
                                    EntityType.TASK -> onOpenTask(source.id)
                                    else -> Unit
                                }
                            },
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = if (source.type == EntityType.TASK) {
                                        Icons.Outlined.CheckBox
                                    } else {
                                        Icons.Outlined.Description
                                    },
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                    tint = MaterialTheme.colorScheme.primary
                                )
                                Text(
                                    text = source.title.ifBlank { source.id },
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MarkdownQuickToolbar(
    onInsertWikiLink: () -> Unit,
    onInsertAttachment: () -> Unit,
    onInsertHeading: () -> Unit,
    onInsertBullet: () -> Unit,
    onInsertCodeBlock: () -> Unit,
    onSaveNow: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        IconButton(onClick = onInsertWikiLink) {
            Icon(Icons.Outlined.Link, contentDescription = "插入 [[ 引用")
        }
        IconButton(onClick = onInsertAttachment) {
            Icon(Icons.Outlined.AttachFile, contentDescription = "导入附件")
        }
        IconButton(onClick = onInsertHeading) {
            Icon(Icons.Outlined.Title, contentDescription = "插入标题")
        }
        IconButton(onClick = onInsertBullet) {
            Icon(Icons.AutoMirrored.Outlined.FormatListBulleted, contentDescription = "插入列表")
        }
        IconButton(onClick = onInsertCodeBlock) {
            Icon(Icons.Outlined.Code, contentDescription = "插入代码块")
        }
        Spacer(modifier = Modifier.width(8.dp))
        IconButton(onClick = onSaveNow) {
            Icon(Icons.Outlined.Save, contentDescription = "立即保存")
        }
    }
}

@Suppress("DEPRECATION")
@Composable
private fun MarkdownPreviewArea(
    markdown: String,
    allNotes: List<Note>,
    onOpenNote: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val lines = remember(markdown) { markdown.replace("\r\n", "\n").split("\n") }
    val linkColor = MaterialTheme.colorScheme.primary
    val codeBg = MaterialTheme.colorScheme.surfaceVariant
    val bodyStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface)

    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (markdown.isBlank()) {
            Text(
                text = "暂无正文内容",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            return@Column
        }

        var inCodeFence = false
        val codeBuffer = mutableListOf<String>()

        lines.forEach { rawLine ->
            val trimmed = rawLine.trim()
            if (trimmed.startsWith("```")) {
                if (inCodeFence) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = codeBg,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = codeBuffer.joinToString("\n"),
                            style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                    codeBuffer.clear()
                    inCodeFence = false
                } else {
                    inCodeFence = true
                }
                return@forEach
            }

            if (inCodeFence) {
                codeBuffer.add(rawLine)
                return@forEach
            }

            when {
                trimmed.startsWith("### ") -> Text(
                    text = trimmed.removePrefix("### "),
                    style = MaterialTheme.typography.titleMedium
                )
                trimmed.startsWith("## ") -> Text(
                    text = trimmed.removePrefix("## "),
                    style = MaterialTheme.typography.titleLarge
                )
                trimmed.startsWith("# ") -> Text(
                    text = trimmed.removePrefix("# "),
                    style = MaterialTheme.typography.headlineSmall
                )
                trimmed.startsWith("> ") -> Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(codeBg.copy(alpha = 0.5f), RoundedCornerShape(6.dp))
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = trimmed.removePrefix("> "),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                trimmed.isEmpty() -> Spacer(modifier = Modifier.height(2.dp))
                else -> {
                    val displayLine = if (trimmed.startsWith("- ") || trimmed.startsWith("* ")) {
                        "• " + trimmed.drop(2)
                    } else {
                        rawLine
                    }
                    val annotated = remember(displayLine, linkColor) {
                        buildMarkdownInlineAnnotated(displayLine, linkColor)
                    }
                    ClickableText(
                        text = annotated,
                        style = bodyStyle,
                        onClick = { offset ->
                            val targetUrl = annotated
                                .getStringAnnotations(tag = "MD_LINK", start = offset, end = offset)
                                .firstOrNull()
                                ?.item ?: return@ClickableText
                            val matchedNote = findNoteByMarkdownHref(targetUrl, allNotes)
                            if (matchedNote != null) {
                                onOpenNote(matchedNote.id)
                            }
                        }
                    )
                }
            }
        }
    }
}

private val INLINE_MD_LINK_REGEX = Regex("""\[([^\]]+)\]\(([^)]+)\)""")

private fun buildMarkdownInlineAnnotated(
    line: String,
    linkColor: androidx.compose.ui.graphics.Color
): AnnotatedString {
    return buildAnnotatedString {
        var lastIndex = 0
        for (match in INLINE_MD_LINK_REGEX.findAll(line)) {
            if (match.range.first > lastIndex) {
                append(line.substring(lastIndex, match.range.first))
            }
            val label = match.groupValues[1]
            val href = match.groupValues[2]
            val start = length
            append(label)
            val end = length
            addStyle(
                style = SpanStyle(
                    color = linkColor,
                    textDecoration = TextDecoration.Underline,
                    fontWeight = FontWeight.Medium
                ),
                start = start,
                end = end
            )
            addStringAnnotation(tag = "MD_LINK", annotation = href, start = start, end = end)
            lastIndex = match.range.last + 1
        }
        if (lastIndex < line.length) {
            append(line.substring(lastIndex))
        }
    }
}

private fun findNoteByMarkdownHref(href: String, notes: List<Note>): Note? {
    val decoded = href
        .replace("%20", " ")
        .replace("%28", "(")
        .replace("%29", ")")
        .substringBefore('#')
    val fileName = decoded.substringAfterLast('/')
    val stem = fileName.removeSuffix(".md")
    return notes.firstOrNull { note ->
        note.id == stem ||
            note.baseline?.path?.endsWith(fileName) == true
    }
}

@Composable
private fun PromoteDraftDialog(
    notebooks: List<String>,
    onDismiss: () -> Unit,
    onConfirm: (title: String, tags: List<String>, notebook: String?) -> Unit
) {
    var title by remember { mutableStateOf("") }
    var tagsInput by remember { mutableStateOf("") }
    var selectedNotebook by remember { mutableStateOf<String?>(null) }
    var notebookExpanded by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("转为正式笔记") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    singleLine = true,
                    label = { Text("标题") },
                    placeholder = { Text("输入笔记标题") },
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = tagsInput,
                    onValueChange = { tagsInput = it },
                    singleLine = true,
                    label = { Text("标签（可选，空格或逗号分隔）") },
                    placeholder = { Text("例如：Pata 设计") },
                    modifier = Modifier.fillMaxWidth()
                )
                Box {
                    OutlinedButton(
                        onClick = { notebookExpanded = true },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Outlined.Folder, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(selectedNotebook ?: "未分类")
                    }
                    DropdownMenu(
                        expanded = notebookExpanded,
                        onDismissRequest = { notebookExpanded = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text("未分类") },
                            onClick = {
                                selectedNotebook = null
                                notebookExpanded = false
                            }
                        )
                        notebooks.forEach { nb ->
                            DropdownMenuItem(
                                text = { Text(nb) },
                                onClick = {
                                    selectedNotebook = nb
                                    notebookExpanded = false
                                }
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val parsedTags = tagsInput
                        .split(Regex("[,，\\s]+"))
                        .map { it.trim().removePrefix("#") }
                        .filter { it.isNotEmpty() && !it.contains("#") }
                        .distinctBy { it.lowercase() }
                    onConfirm(title.trim(), parsedTags, selectedNotebook)
                },
                enabled = title.trim().isNotEmpty()
            ) {
                Text("确认转换")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        }
    )
}

@Composable
private fun AddTagDialog(
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var tag by remember { mutableStateOf("") }
    val cleaned = tag.trim().removePrefix("#").trim()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("添加标签") },
        text = {
            OutlinedTextField(
                value = tag,
                onValueChange = { tag = it },
                singleLine = true,
                placeholder = { Text("输入标签名称") },
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(cleaned) },
                enabled = cleaned.isNotEmpty() && !cleaned.contains("#")
            ) {
                Text("添加")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        }
    )
}

private fun insertAtCursor(
    current: TextFieldValue,
    snippet: String,
    cursorDeltaFromInsertStart: Int = snippet.length
): TextFieldValue {
    val start = current.selection.min.coerceIn(0, current.text.length)
    val end = current.selection.max.coerceIn(start, current.text.length)
    val updated = buildString {
        append(current.text, 0, start)
        append(snippet)
        append(current.text, end, current.text.length)
    }
    val nextCursor = (start + cursorDeltaFromInsertStart).coerceIn(0, updated.length)
    return TextFieldValue(text = updated, selection = TextRange(nextCursor))
}

private fun insertAtLineStart(
    current: TextFieldValue,
    prefix: String
): TextFieldValue {
    val cursor = current.selection.start.coerceIn(0, current.text.length)
    val lineStart = current.text.lastIndexOf('\n', startIndex = (cursor - 1).coerceAtLeast(0))
        .let { if (it < 0) 0 else it + 1 }
    val updated = buildString {
        append(current.text, 0, lineStart)
        append(prefix)
        append(current.text, lineStart, current.text.length)
    }
    val nextCursor = (cursor + prefix.length).coerceIn(0, updated.length)
    return TextFieldValue(text = updated, selection = TextRange(nextCursor))
}
