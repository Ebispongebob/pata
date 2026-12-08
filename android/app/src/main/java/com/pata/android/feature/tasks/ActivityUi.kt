package com.pata.android.feature.tasks

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.pata.android.core.contract.VaultEngine
import com.pata.android.core.model.Activity
import com.pata.android.core.model.EntityType
import com.pata.android.core.model.SOURCE_AGENT
import kotlinx.coroutines.launch

@Composable
fun SmallTagChip(
    label: String,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    onRemove: (() -> Unit)? = null
) {
    val clickableModifier = if (onClick != null) {
        modifier.clickable(onClick = onClick)
    } else {
        modifier
    }
    Surface(
        modifier = clickableModifier,
        shape = RoundedCornerShape(999.dp),
        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.08f)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Text(
                text = "#$label",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Medium
            )
            if (onRemove != null) {
                Text(
                    text = "×",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable(onClick = onRemove)
                        .padding(horizontal = 2.dp)
                )
            }
        }
    }
}

@Composable
fun AgentBadge(modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(999.dp),
        color = MaterialTheme.colorScheme.tertiary.copy(alpha = 0.12f)
    ) {
        Text(
            text = "Agent",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.tertiary,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
        )
    }
}

@Composable
fun StatusEventRow(
    timeText: String,
    label: String,
    by: String?,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null
) {
    val rowModifier = if (onClick != null) {
        modifier.clickable(onClick = onClick)
    } else {
        modifier
    }
    Row(
        modifier = rowModifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = timeText,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f)
        )
        if (by == SOURCE_AGENT) {
            AgentBadge()
        }
    }
}

/** 一体式 Activity Composer：输入与发送/附件按钮在同一个轻量圆角容器中。 */
@Composable
fun ActivityComposer(
    text: String,
    onTextChange: (String) -> Unit,
    noteRefs: Map<String, String>,
    onNoteRefsChange: (Map<String, String>) -> Unit,
    vaultEngine: VaultEngine,
    hostType: EntityType,
    hostId: String,
    placeholder: String,
    isSubmitting: Boolean,
    onSubmit: () -> Unit,
    modifier: Modifier = Modifier,
    onAttachClick: (() -> Unit)? = null,
    minLines: Int = 2
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.42f)
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            ReferenceInputField(
                text = text,
                onTextChange = onTextChange,
                noteRefs = noteRefs,
                onNoteRefsChange = onNoteRefsChange,
                vaultEngine = vaultEngine,
                hostType = hostType,
                hostId = hostId,
                placeholder = placeholder,
                minLines = minLines,
                maxLines = 6,
                enabled = !isSubmitting,
                modifier = Modifier.fillMaxWidth()
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (onAttachClick != null) {
                    IconButton(onClick = onAttachClick, enabled = !isSubmitting) {
                        Icon(
                            imageVector = Icons.Outlined.AttachFile,
                            contentDescription = "导入附件",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    Spacer(modifier = Modifier.width(4.dp))
                }
                Spacer(modifier = Modifier.weight(1f))
                val canSubmit = text.isNotBlank() && !isSubmitting
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(
                            if (canSubmit) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurface.copy(alpha = 0.10f)
                            }
                        )
                        .clickable(enabled = canSubmit, onClick = onSubmit),
                    contentAlignment = Alignment.Center
                ) {
                    if (isSubmitting) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                    } else {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.Send,
                            contentDescription = "发送记录",
                            tint = if (canSubmit) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
    }
}

/**
 * Today / Task Inspector 共用的 Activity 行。
 * 人工 Activity 可长按或菜单编辑/删除；系统状态事件使用 StatusEventRow 保持只读。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ActivityTimelineRow(
    activity: Activity,
    effectiveTags: List<String>,
    timeText: String,
    vaultEngine: VaultEngine,
    hostType: EntityType,
    hostId: String,
    onOpenWikiRef: (String, Map<String, String>) -> Unit,
    onOpenFileLink: (String) -> Unit,
    onSaveActivity: suspend (String, Map<String, String>) -> Boolean,
    onDeleteActivity: suspend () -> Boolean,
    modifier: Modifier = Modifier,
    taskTitle: String? = null,
    onTaskClick: (() -> Unit)? = null
) {
    var menuExpanded by remember(activity.id) { mutableStateOf(false) }
    var editing by remember(activity.id) { mutableStateOf(false) }
    var editText by remember(activity.id) { mutableStateOf(activityEditDraft(activity.body, activity.tags)) }
    var editRefs by remember(activity.id) { mutableStateOf(activity.noteRefs) }
    var saving by remember(activity.id) { mutableStateOf(false) }
    var showDeleteConfirm by remember(activity.id) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    Column(
        modifier = modifier
            .fillMaxWidth()
            .combinedClickable(
                onClick = {},
                onLongClick = { if (!editing) menuExpanded = true }
            )
            .padding(vertical = 5.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = timeText,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (activity.by == SOURCE_AGENT) {
                AgentBadge()
            }
            if (!taskTitle.isNullOrBlank()) {
                Text(
                    text = taskTitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    modifier = Modifier.clickable(enabled = onTaskClick != null) { onTaskClick?.invoke() }
                )
            }
            Spacer(modifier = Modifier.weight(1f))
            Box {
                IconButton(
                    onClick = { menuExpanded = true },
                    modifier = Modifier.size(30.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.MoreVert,
                        contentDescription = "记录操作",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false }
                ) {
                    DropdownMenuItem(
                        text = { Text("编辑记录") },
                        leadingIcon = { Icon(Icons.Outlined.Edit, contentDescription = null) },
                        onClick = {
                            menuExpanded = false
                            editText = activityEditDraft(activity.body, activity.tags)
                            editRefs = activity.noteRefs
                            editing = true
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("删除记录") },
                        leadingIcon = { Icon(Icons.Outlined.DeleteOutline, contentDescription = null) },
                        onClick = {
                            menuExpanded = false
                            showDeleteConfirm = true
                        }
                    )
                }
            }
        }

        if (editing) {
            ReferenceInputField(
                text = editText,
                onTextChange = { editText = it },
                noteRefs = editRefs,
                onNoteRefsChange = { editRefs = it },
                vaultEngine = vaultEngine,
                hostType = hostType,
                hostId = hostId,
                placeholder = "编辑记录…",
                minLines = 2,
                maxLines = 6,
                enabled = !saving,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp)
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(
                    onClick = {
                        editing = false
                        editText = activityEditDraft(activity.body, activity.tags)
                        editRefs = activity.noteRefs
                    },
                    enabled = !saving
                ) {
                    Text("取消")
                }
                Spacer(modifier = Modifier.width(6.dp))
                TextButton(
                    onClick = {
                        scope.launch {
                            saving = true
                            val success = onSaveActivity(editText, editRefs)
                            saving = false
                            if (success) editing = false
                        }
                    },
                    enabled = !saving && editText.isNotBlank()
                ) {
                    Text(if (saving) "保存中…" else "保存")
                }
            }
        } else {
            InteractiveLinkedText(
                text = activity.body,
                onOpenWikiRef = { name -> onOpenWikiRef(name, activity.noteRefs) },
                onOpenFileLink = onOpenFileLink,
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 2.dp)
            )
            if (effectiveTags.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 5.dp),
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    effectiveTags.take(5).forEach { tag ->
                        SmallTagChip(label = tag)
                    }
                }
            }
        }
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text("删除这条记录？") },
            text = { Text("删除后无法恢复。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteConfirm = false
                        scope.launch { onDeleteActivity() }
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
fun TaskStatusIcon(
    done: Boolean,
    modifier: Modifier = Modifier,
    tint: Color = MaterialTheme.colorScheme.primary
) {
    val image: ImageVector = if (done) Icons.Outlined.CheckCircle else Icons.Outlined.RadioButtonUnchecked
    Icon(
        imageVector = image,
        contentDescription = if (done) "已完成" else "待办",
        modifier = modifier,
        tint = tint
    )
}

@Composable
fun statusEventIcon(done: Boolean): ImageVector {
    return if (done) Icons.Outlined.CheckCircle else Icons.Outlined.RestartAlt
}
