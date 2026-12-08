package com.pata.android.feature.search

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Label
import androidx.compose.material.icons.outlined.CheckBox
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.History
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.pata.android.core.contract.VaultEngine
import com.pata.android.core.model.Note
import com.pata.android.core.model.Task
import com.pata.android.core.model.TimelineItem
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter

@Composable
fun TagViewScreen(
    tagName: String,
    vaultEngine: VaultEngine,
    onOpenTaskInspector: (String) -> Unit,
    onOpenNote: (String) -> Unit,
    onOpenDay: (LocalDate) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val viewModel: TagsViewModel = viewModel(
        key = "tag-$tagName",
        factory = viewModelFactory {
            initializer {
                TagsViewModel(
                    vaultEngine = vaultEngine,
                    initialTagName = tagName
                )
            }
        }
    )
    val state by viewModel.uiState.collectAsState()
    val aggregate = state.aggregate

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Outlined.Label,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
            Text(
                text = "#$tagName",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold
            )
        }

        when {
            state.isLoadingAggregate -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            }
            aggregate == null -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = state.errorMessage ?: "这个标签下暂时没有内容",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            else -> {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    item {
                        Text(
                            text = "任务 ${aggregate.tasks.size} · 笔记 ${aggregate.notes.size} · 活动记录 ${aggregate.activities.size}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    if (aggregate.tasks.isNotEmpty()) {
                        item { TagSectionHeader(title = "任务") }
                        items(aggregate.tasks, key = { "task-${it.id}" }) { task ->
                            TagTaskCard(task = task, onClick = { onOpenTaskInspector(task.id) })
                        }
                    }

                    if (aggregate.notes.isNotEmpty()) {
                        item { TagSectionHeader(title = "笔记") }
                        items(aggregate.notes, key = { "note-${it.id}" }) { note ->
                            TagNoteCard(note = note, onClick = { onOpenNote(note.id) })
                        }
                    }

                    if (aggregate.activities.isNotEmpty()) {
                        item { TagSectionHeader(title = "活动记录") }
                        items(aggregate.activities, key = { "activity-${it.id}" }) { item ->
                            TagActivityCard(
                                item = item,
                                onOpenTaskInspector = onOpenTaskInspector,
                                onOpenDay = onOpenDay
                            )
                        }
                    }

                    if (aggregate.tasks.isEmpty() && aggregate.notes.isEmpty() && aggregate.activities.isEmpty()) {
                        item {
                            Text(
                                text = "这个标签下暂时没有内容",
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 32.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TagSectionHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 8.dp)
    )
}

@Composable
private fun TagEntityCard(
    icon: ImageVector,
    title: String,
    subtitle: String?,
    tags: List<String>,
    time: OffsetDateTime,
    onClick: () -> Unit
) {
    Card(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.padding(14.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.Top
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(top = 2.dp)
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Text(text = title, style = MaterialTheme.typography.titleMedium)
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 3
                    )
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    tags.take(3).forEach { tag ->
                        SmallTagPill(tag = tag)
                    }
                    Text(
                        text = tagTimeFormatter.format(time),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun SmallTagPill(tag: String) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = MaterialTheme.shapes.small
    ) {
        Text(
            text = "#$tag",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
        )
    }
}

@Composable
private fun TagTaskCard(task: Task, onClick: () -> Unit) {
    TagEntityCard(
        icon = Icons.Outlined.CheckBox,
        title = task.title,
        subtitle = task.description.ifBlank { null },
        tags = task.tags,
        time = task.updatedAt,
        onClick = onClick
    )
}

@Composable
private fun TagNoteCard(note: Note, onClick: () -> Unit) {
    TagEntityCard(
        icon = Icons.Outlined.Description,
        title = note.title,
        subtitle = note.body.lineSequence().firstOrNull()?.take(120),
        tags = note.tags,
        time = note.updatedAt,
        onClick = onClick
    )
}

@Composable
private fun TagActivityCard(
    item: TimelineItem,
    onOpenTaskInspector: (String) -> Unit,
    onOpenDay: (LocalDate) -> Unit
) {
    val openItem = {
        openTagTimelineItem(
            item = item,
            onOpenTaskInspector = onOpenTaskInspector,
            onOpenDay = onOpenDay
        )
    }
    when (item) {
        is TimelineItem.TaskActivityItem -> TagEntityCard(
            icon = Icons.Outlined.History,
            title = item.taskTitle,
            subtitle = item.activity.body,
            tags = item.effectiveTags,
            time = item.at,
            onClick = openItem
        )
        is TimelineItem.DayActivityItem -> TagEntityCard(
            icon = Icons.Outlined.History,
            title = "Today · ${item.date}",
            subtitle = item.activity.body,
            tags = item.activity.tags,
            time = item.at,
            onClick = openItem
        )
        is TimelineItem.TaskCreated -> TagEntityCard(
            icon = Icons.Outlined.History,
            title = item.taskTitle,
            subtitle = "创建了任务",
            tags = emptyList(),
            time = item.at,
            onClick = openItem
        )
        is TimelineItem.TaskStatusChanged -> TagEntityCard(
            icon = Icons.Outlined.History,
            title = item.taskTitle,
            subtitle = "更新了任务状态",
            tags = emptyList(),
            time = item.at,
            onClick = openItem
        )
    }
}

internal fun openTagTimelineItem(
    item: TimelineItem,
    onOpenTaskInspector: (String) -> Unit,
    onOpenDay: (LocalDate) -> Unit
) {
    when (item) {
        is TimelineItem.TaskActivityItem -> onOpenTaskInspector(item.taskId)
        is TimelineItem.DayActivityItem -> onOpenDay(item.date)
        is TimelineItem.TaskCreated -> onOpenTaskInspector(item.taskId)
        is TimelineItem.TaskStatusChanged -> onOpenTaskInspector(item.taskId)
    }
}

private val tagTimeFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
