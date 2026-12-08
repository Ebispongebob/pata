package com.pata.android.feature.tasks

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.InsertDriveFile
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CalendarToday
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.Today
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.pata.android.core.contract.VaultEngine
import com.pata.android.core.model.EntityType
import com.pata.android.core.model.LinkCandidate
import com.pata.android.core.model.Note
import com.pata.android.core.model.SOURCE_AGENT
import com.pata.android.core.model.StatusEventAction
import com.pata.android.core.model.TaskStatus
import com.pata.android.core.model.TimelineItem
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter

internal object TaskInspectorLayout {
    val headerBottomPadding = 4.dp
    val contentTopPadding = 12.dp
    val contentBottomPadding = 12.dp
    val footerBottomPadding = 12.dp
    val dirtyBarVerticalPadding = 8.dp
    val dirtyBarActionSpacing = 12.dp
}

/**
 * 全局唯一的任务详情面板。Today / Tasks / Notes Backlinks / Search / Tags 均复用此入口。
 * 属性保存采用显式保存；发生冲突时本地草稿保留，由用户选择重新加载或重试。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TaskInspectorSheet(
    taskId: String,
    vaultEngine: VaultEngine,
    onDismiss: () -> Unit,
    onOpenNote: (String) -> Unit,
    onOpenTag: (String) -> Unit,
    onShowMessage: (String) -> Unit
) {
    val inspectorViewModel: TaskInspectorViewModel = viewModel(
        key = "task-inspector-$taskId",
        factory = viewModelFactory {
            initializer { TaskInspectorViewModel(taskId = taskId, vaultEngine = vaultEngine) }
        }
    )
    val state by inspectorViewModel.uiState.collectAsState()
    val notes by vaultEngine.notes.collectAsState()
    val scope = rememberCoroutineScope()
    var showDeleteConfirm by rememberSaveable(taskId) { mutableStateOf(false) }
    var showDueDialog by rememberSaveable(taskId) { mutableStateOf(false) }
    var showNotePicker by rememberSaveable(taskId) { mutableStateOf(false) }

    LaunchedEffect(taskId) {
        inspectorViewModel.loadTask()
    }

    LaunchedEffect(state.errorMessage, state.noticeMessage) {
        val message = state.errorMessage ?: state.noticeMessage
        if (!message.isNullOrBlank()) {
            onShowMessage(message)
            inspectorViewModel.clearMessages()
        }
    }

    LaunchedEffect(state.deleted, state.failedPlanCleanups) {
        if (state.deleted && state.failedPlanCleanups.isEmpty()) {
            onDismiss()
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.94f)
        ) {
            when {
                state.isLoading -> {
                    Box(modifier = Modifier.fillMaxWidth().fillMaxHeight(0.3f), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                }
                state.deleted && state.failedPlanCleanups.isNotEmpty() -> {
                    DeletedCleanupContent(
                        failedPlanCleanups = state.failedPlanCleanups,
                        isWriting = state.isWriting,
                        onRetry = { scope.launch { inspectorViewModel.retryFailedPlanCleanup() } }
                    )
                }
                state.taskMissing || state.task == null -> {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.WarningAmber,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(32.dp)
                        )
                        Text(
                            text = "任务不存在或已被删除",
                            style = MaterialTheme.typography.titleMedium
                        )
                        TextButton(onClick = onDismiss) {
                            Text("关闭")
                        }
                    }
                }
                else -> {
                    TaskInspectorContent(
                        taskId = taskId,
                        state = state,
                        notes = notes,
                        vaultEngine = vaultEngine,
                        inspectorViewModel = inspectorViewModel,
                        onDismiss = onDismiss,
                        onOpenNote = onOpenNote,
                        onOpenTag = onOpenTag,
                        onShowMessage = onShowMessage,
                        onRequestDelete = { showDeleteConfirm = true },
                        onRequestDueDialog = { showDueDialog = true },
                        onRequestNotePicker = { showNotePicker = true }
                    )
                }
            }

            if (state.isWriting || state.isSaving) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth().align(Alignment.TopCenter))
            }
        }
    }

    if (showDueDialog) {
        DueDateDialog(
            initialValue = state.dueDraft,
            onDismiss = { showDueDialog = false },
            onConfirm = { value ->
                inspectorViewModel.updateDueDraft(value)
                showDueDialog = false
            },
            onClear = {
                inspectorViewModel.clearDueDraft()
                showDueDialog = false
            }
        )
    }

    if (showNotePicker) {
        NotePickerDialog(
            notes = notes.filter { !it.draft },
            linkedNoteIds = state.noteIdsDraft.toSet(),
            onDismiss = { showNotePicker = false },
            onPick = { noteId ->
                inspectorViewModel.linkNote(noteId)
                showNotePicker = false
            }
        )
    }

    if (showDeleteConfirm) {
        val activityCount = state.task?.activities?.size ?: 0
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text("删除任务？") },
            text = {
                Text(
                    if (activityCount > 0) {
                        "任务及其 $activityCount 条活动记录将一起删除，无法恢复。"
                    } else {
                        "任务删除后无法恢复。"
                    }
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteConfirm = false
                        scope.launch { inspectorViewModel.deleteTask() }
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
}

@Composable
private fun TaskInspectorContent(
    taskId: String,
    state: TaskInspectorUiState,
    notes: List<Note>,
    vaultEngine: VaultEngine,
    inspectorViewModel: TaskInspectorViewModel,
    onDismiss: () -> Unit,
    onOpenNote: (String) -> Unit,
    onOpenTag: (String) -> Unit,
    onShowMessage: (String) -> Unit,
    onRequestDelete: () -> Unit,
    onRequestDueDialog: () -> Unit,
    onRequestNotePicker: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var moreMenuExpanded by remember(taskId) { mutableStateOf(false) }
    var editingDescription by rememberSaveable(taskId) { mutableStateOf(false) }
    var newTagInput by rememberSaveable(taskId) { mutableStateOf("") }
    var activityDraft by rememberSaveable(taskId) { mutableStateOf("") }
    var activityRefs by remember(taskId) { mutableStateOf<Map<String, String>>(emptyMap()) }

    val openWikiRef: (String, Map<String, String>) -> Unit = { name, refs ->
        scope.launch {
            val note = inspectorViewModel.resolveWikiRef(name, refs)
            if (note == null) {
                onShowMessage("链接已失效，或没有唯一匹配的笔记")
            } else {
                onOpenNote(note.id)
            }
        }
    }
    val openFileLink: (String) -> Unit = { target ->
        onShowMessage("附件保存在 Vault：$target")
    }

    val descriptionAttachmentPicker = rememberVaultFilePicker(
        onFilePicked = { fileName, bytes ->
            scope.launch { inspectorViewModel.importAttachment(fileName, bytes) }
        },
        onError = onShowMessage
    )
    val activityAttachmentPicker = rememberVaultFilePicker(
        onFilePicked = { fileName, bytes ->
            scope.launch {
                val result = importFileAndBuildMarkdownLink(
                    vaultEngine = vaultEngine,
                    hostType = EntityType.TASK,
                    hostId = taskId,
                    fileName = fileName,
                    bytes = bytes
                )
                result.fold(
                    onSuccess = { link -> activityDraft = appendLinkToDraft(activityDraft, link) },
                    onFailure = { onShowMessage(vaultErrorMessage(it)) }
                )
            }
        },
        onError = onShowMessage
    )

    Column(modifier = Modifier.fillMaxWidth().imePadding()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 8.dp, bottom = TaskInspectorLayout.headerBottomPadding),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "任务详情",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(modifier = Modifier.weight(1f))
            IconButton(onClick = { scope.launch { inspectorViewModel.toggleTodayMembership() } }) {
                Icon(
                    imageVector = Icons.Outlined.Today,
                    contentDescription = if (state.inToday) "移出今日" else "加入今日",
                    tint = if (state.inToday) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Box {
                IconButton(onClick = { moreMenuExpanded = true }) {
                    Icon(Icons.Outlined.MoreVert, contentDescription = "更多操作")
                }
                DropdownMenu(
                    expanded = moreMenuExpanded,
                    onDismissRequest = { moreMenuExpanded = false }
                ) {
                    DropdownMenuItem(
                        text = { Text(if (state.inToday) "移出今日" else "加入今日") },
                        leadingIcon = { Icon(Icons.Outlined.Today, contentDescription = null) },
                        onClick = {
                            moreMenuExpanded = false
                            scope.launch { inspectorViewModel.toggleTodayMembership() }
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("删除任务", color = MaterialTheme.colorScheme.error) },
                        leadingIcon = {
                            Icon(
                                Icons.Outlined.DeleteOutline,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error
                            )
                        },
                        onClick = {
                            moreMenuExpanded = false
                            onRequestDelete()
                        }
                    )
                }
            }
            IconButton(onClick = onDismiss) {
                Icon(Icons.Outlined.Close, contentDescription = "关闭")
            }
        }

        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(
                start = 20.dp,
                top = TaskInspectorLayout.contentTopPadding,
                end = 20.dp,
                bottom = TaskInspectorLayout.contentBottomPadding
            ),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            item(key = "title-status") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val done = state.task?.status == TaskStatus.DONE
                    IconButton(onClick = { scope.launch { inspectorViewModel.toggleStatus() } }) {
                        Icon(
                            imageVector = if (done) Icons.Outlined.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
                            contentDescription = if (done) "重新打开任务" else "完成任务",
                            tint = if (done) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(28.dp)
                        )
                    }
                    OutlinedTextField(
                        value = state.titleDraft,
                        onValueChange = { inspectorViewModel.updateTitleDraft(it) },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        textStyle = MaterialTheme.typography.headlineSmall,
                        placeholder = { Text("任务标题") }
                    )
                }
            }

            item(key = "metadata") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = state.inToday,
                        onClick = { scope.launch { inspectorViewModel.toggleTodayMembership() } },
                        label = { Text(if (state.inToday) "已加入今日" else "加入今日") },
                        leadingIcon = { Icon(Icons.Outlined.Today, contentDescription = null, modifier = Modifier.size(17.dp)) }
                    )
                    FilterChip(
                        selected = state.dueDraft.isNotBlank(),
                        onClick = onRequestDueDialog,
                        label = { Text(if (state.dueDraft.isBlank()) "设置截止" else state.dueDraft) },
                        leadingIcon = { Icon(Icons.Outlined.CalendarToday, contentDescription = null, modifier = Modifier.size(17.dp)) }
                    )
                    if (state.task?.createdBy == SOURCE_AGENT) {
                        AgentBadge()
                    }
                }
            }

            item(key = "tags") {
                TagsEditorSection(
                    tags = state.tagsDraft,
                    newTagInput = newTagInput,
                    onNewTagInputChange = { newTagInput = it },
                    onAddTag = {
                        inspectorViewModel.addTag(newTagInput)
                        newTagInput = ""
                    },
                    onRemoveTag = { inspectorViewModel.removeTag(it) },
                    onOpenTag = onOpenTag
                )
            }

            item(key = "description") {
                DescriptionSection(
                    state = state,
                    editing = editingDescription,
                    onEditingChange = { editingDescription = it },
                    vaultEngine = vaultEngine,
                    taskId = taskId,
                    inspectorViewModel = inspectorViewModel,
                    onOpenWikiRef = openWikiRef,
                    onOpenFileLink = openFileLink
                )
            }

            item(key = "links-attachments") {
                NotesAndAttachmentsSection(
                    state = state,
                    notes = notes,
                    onRequestNotePicker = onRequestNotePicker,
                    onUnlinkNote = { inspectorViewModel.unlinkNote(it) },
                    onOpenNote = onOpenNote,
                    onImportAttachment = descriptionAttachmentPicker,
                    onOpenFileLink = openFileLink
                )
            }

            item(key = "activity-header") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "活动",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "${state.task?.activities?.size ?: 0}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (state.timeline.isEmpty()) {
                item(key = "activity-empty") {
                    Text(
                        text = "暂无活动记录",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                items(state.timeline, key = { it.id }) { item ->
                    InspectorTimelineItemView(
                        item = item,
                        vaultEngine = vaultEngine,
                        inspectorViewModel = inspectorViewModel,
                        onOpenWikiRef = openWikiRef,
                        onOpenFileLink = openFileLink
                    )
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    start = 16.dp,
                    top = 8.dp,
                    end = 16.dp,
                    bottom = TaskInspectorLayout.footerBottomPadding
                ),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            state.conflictError?.let { conflict ->
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f)
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = conflict,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = { scope.launch { inspectorViewModel.reloadAfterConflict() } }) {
                                Text("重新加载")
                            }
                            TextButton(onClick = { scope.launch { inspectorViewModel.saveTask() } }) {
                                Text("重试保存")
                            }
                        }
                    }
                }
            }

            if (state.isDirty && state.conflictError == null) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.08f)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = TaskInspectorLayout.dirtyBarVerticalPadding),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(TaskInspectorLayout.dirtyBarActionSpacing)
                    ) {
                        Text(
                            text = "有未保存修改",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f)
                        )
                        Button(
                            onClick = { scope.launch { inspectorViewModel.saveTask() } },
                            enabled = !state.isSaving
                        ) {
                            Text(if (state.isSaving) "保存中…" else "保存")
                        }
                    }
                }
            }

            ActivityComposer(
                text = activityDraft,
                onTextChange = { activityDraft = it },
                noteRefs = activityRefs,
                onNoteRefsChange = { activityRefs = it },
                vaultEngine = vaultEngine,
                hostType = EntityType.TASK,
                hostId = taskId,
                placeholder = "记录这项任务的进展…",
                isSubmitting = state.isWriting,
                onSubmit = {
                    scope.launch {
                        val success = inspectorViewModel.submitTaskActivity(activityDraft, activityRefs)
                        if (success) {
                            activityDraft = ""
                            activityRefs = emptyMap()
                        }
                    }
                },
                onAttachClick = activityAttachmentPicker,
                minLines = 2
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TagsEditorSection(
    tags: List<String>,
    newTagInput: String,
    onNewTagInputChange: (String) -> Unit,
    onAddTag: () -> Unit,
    onRemoveTag: (String) -> Unit,
    onOpenTag: (String) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = "标签",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            tags.forEach { tag ->
                SmallTagChip(
                    label = tag,
                    onClick = { onOpenTag(tag) },
                    onRemove = { onRemoveTag(tag) }
                )
            }
            OutlinedTextField(
                value = newTagInput,
                onValueChange = onNewTagInputChange,
                modifier = Modifier.width(150.dp),
                singleLine = true,
                placeholder = { Text("新增标签") },
                trailingIcon = {
                    IconButton(onClick = onAddTag, enabled = newTagInput.isNotBlank()) {
                        Icon(Icons.Outlined.Add, contentDescription = "新增标签")
                    }
                }
            )
        }
    }
}

@Composable
private fun DescriptionSection(
    state: TaskInspectorUiState,
    editing: Boolean,
    onEditingChange: (Boolean) -> Unit,
    vaultEngine: VaultEngine,
    taskId: String,
    inspectorViewModel: TaskInspectorViewModel,
    onOpenWikiRef: (String, Map<String, String>) -> Unit,
    onOpenFileLink: (String) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "描述",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = { onEditingChange(!editing) }) {
                Icon(Icons.Outlined.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text(if (editing) "完成" else "编辑")
            }
        }
        if (editing) {
            ReferenceInputField(
                text = state.descriptionDraft,
                onTextChange = { inspectorViewModel.updateDescriptionDraft(it) },
                noteRefs = state.descriptionNoteRefsDraft,
                onNoteRefsChange = { refs ->
                    inspectorViewModel.updateDescriptionDraft(
                        inspectorViewModel.uiState.value.descriptionDraft,
                        refs
                    )
                },
                vaultEngine = vaultEngine,
                hostType = EntityType.TASK,
                hostId = taskId,
                placeholder = "补充背景、方案或 [[笔记引用]]…",
                minLines = 4,
                maxLines = 9,
                modifier = Modifier.fillMaxWidth()
            )
        } else if (state.descriptionDraft.isBlank()) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onEditingChange(true) },
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.34f)
            ) {
                Text(
                    text = "添加描述",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(12.dp)
                )
            }
        } else {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onEditingChange(true) },
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.22f)
            ) {
                Box(modifier = Modifier.padding(12.dp)) {
                    InteractiveLinkedText(
                        text = state.descriptionDraft,
                        onOpenWikiRef = { name -> onOpenWikiRef(name, state.descriptionNoteRefsDraft) },
                        onOpenFileLink = onOpenFileLink,
                        style = MaterialTheme.typography.bodyLarge
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NotesAndAttachmentsSection(
    state: TaskInspectorUiState,
    notes: List<Note>,
    onRequestNotePicker: () -> Unit,
    onUnlinkNote: (String) -> Unit,
    onOpenNote: (String) -> Unit,
    onImportAttachment: () -> Unit,
    onOpenFileLink: (String) -> Unit
) {
    val attachments = extractMarkdownFileLinks(state.descriptionDraft)
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "关联",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = onRequestNotePicker) {
                Icon(Icons.Outlined.Link, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text("关联笔记")
            }
            TextButton(onClick = onImportAttachment) {
                Icon(Icons.AutoMirrored.Outlined.InsertDriveFile, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text("导入附件")
            }
        }

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            state.noteIdsDraft.forEach { noteId ->
                val note = notes.firstOrNull { it.id == noteId }
                AssociationChip(
                    icon = {
                        Icon(Icons.Outlined.Description, contentDescription = null, modifier = Modifier.size(15.dp))
                    },
                    label = note?.title ?: "失效笔记",
                    invalid = note == null,
                    onClick = { if (note != null) onOpenNote(note.id) },
                    onRemove = { onUnlinkNote(noteId) }
                )
            }
            attachments.forEach { attachment ->
                AssociationChip(
                    icon = {
                        Icon(Icons.AutoMirrored.Outlined.InsertDriveFile, contentDescription = null, modifier = Modifier.size(15.dp))
                    },
                    label = attachment.displayText,
                    invalid = false,
                    onClick = { onOpenFileLink(attachment.decodedTarget) },
                    onRemove = null
                )
            }
        }
    }
}

@Composable
private fun AssociationChip(
    icon: @Composable () -> Unit,
    label: String,
    invalid: Boolean,
    onClick: () -> Unit,
    onRemove: (() -> Unit)?
) {
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = if (invalid) {
            MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f)
        } else {
            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.58f)
        }
    ) {
        Row(
            modifier = Modifier
                .clickable(onClick = onClick)
                .padding(horizontal = 8.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            icon()
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = if (invalid) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (onRemove != null) {
                Text(
                    text = "×",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .clickable(onClick = onRemove)
                        .padding(horizontal = 2.dp)
                )
            }
        }
    }
}

@Composable
private fun InspectorTimelineItemView(
    item: TimelineItem,
    vaultEngine: VaultEngine,
    inspectorViewModel: TaskInspectorViewModel,
    onOpenWikiRef: (String, Map<String, String>) -> Unit,
    onOpenFileLink: (String) -> Unit
) {
    when (item) {
        is TimelineItem.TaskCreated -> {
            StatusEventRow(
                timeText = formatInspectorTime(item.at),
                label = "创建任务",
                by = item.by
            )
        }
        is TimelineItem.TaskStatusChanged -> {
            StatusEventRow(
                timeText = formatInspectorTime(item.at),
                label = if (item.action == StatusEventAction.COMPLETED) "完成任务" else "重新打开",
                by = item.by
            )
        }
        is TimelineItem.TaskActivityItem -> {
            ActivityTimelineRow(
                activity = item.activity,
                effectiveTags = item.effectiveTags,
                timeText = formatInspectorTime(item.at),
                vaultEngine = vaultEngine,
                hostType = EntityType.TASK,
                hostId = item.taskId,
                onOpenWikiRef = onOpenWikiRef,
                onOpenFileLink = onOpenFileLink,
                onSaveActivity = { raw, refs ->
                    inspectorViewModel.updateTaskActivity(item.activity, raw, refs)
                },
                onDeleteActivity = {
                    inspectorViewModel.deleteActivity(item.activity.id)
                }
            )
        }
        is TimelineItem.DayActivityItem -> Unit
    }
}

@Composable
private fun DueDateDialog(
    initialValue: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
    onClear: () -> Unit
) {
    var value by rememberSaveable { mutableStateOf(initialValue) }
    val valid = value.isBlank() || Regex("""\d{4}-\d{2}-\d{2}""").matches(value)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("截止日期") },
        text = {
            OutlinedTextField(
                value = value,
                onValueChange = { value = it.trim() },
                singleLine = true,
                placeholder = { Text("YYYY-MM-DD") },
                isError = !valid,
                supportingText = {
                    if (!valid) Text("格式为 YYYY-MM-DD")
                }
            )
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(value) }, enabled = valid) {
                Text("确定")
            }
        },
        dismissButton = {
            Row {
                TextButton(onClick = onClear) { Text("清除") }
                TextButton(onClick = onDismiss) { Text("取消") }
            }
        }
    )
}

@Composable
private fun NotePickerDialog(
    notes: List<Note>,
    linkedNoteIds: Set<String>,
    onDismiss: () -> Unit,
    onPick: (String) -> Unit
) {
    var query by rememberSaveable { mutableStateOf("") }
    val candidates = notes
        .filterNot { linkedNoteIds.contains(it.id) }
        .filter { query.isBlank() || it.title.contains(query, ignoreCase = true) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("关联笔记") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    placeholder = { Text("搜索笔记…") }
                )
                if (candidates.isEmpty()) {
                    Text(
                        text = if (query.isBlank()) "暂无可关联的正式笔记" else "没有匹配的笔记",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    LazyColumn(modifier = Modifier.heightIn(max = 340.dp)) {
                        items(candidates, key = { it.id }) { note ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onPick(note.id) }
                                    .padding(vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Description,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(19.dp)
                                )
                                Spacer(modifier = Modifier.width(9.dp))
                                Text(
                                    text = note.title,
                                    style = MaterialTheme.typography.bodyLarge,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

@Composable
private fun DeletedCleanupContent(
    failedPlanCleanups: Map<LocalDate, String>,
    isWriting: Boolean,
    onRetry: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(
            imageVector = Icons.Outlined.WarningAmber,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.error,
            modifier = Modifier.size(34.dp)
        )
        Text(
            text = "任务已删除，部分计划引用待清理",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold
        )
        Text(
            text = failedPlanCleanups.keys.joinToString("、") { it.toString() },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Button(onClick = onRetry, enabled = !isWriting) {
            Text("重试清理")
        }
    }
}

private fun appendLinkToDraft(text: String, link: String): String {
    return when {
        text.isBlank() -> link
        text.endsWith("\n\n") -> text + link
        text.endsWith("\n") -> text + "\n" + link
        else -> text + "\n\n" + link
    }
}

private fun formatInspectorTime(at: OffsetDateTime): String {
    return at.format(DateTimeFormatter.ofPattern("MM-dd HH:mm"))
}
