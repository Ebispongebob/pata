package com.pata.android.feature.tasks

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Today
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.pata.android.core.contract.VaultEngine
import com.pata.android.core.model.SOURCE_AGENT
import com.pata.android.core.model.Task
import com.pata.android.core.model.TaskStatus
import kotlinx.coroutines.launch
import java.time.LocalDate

@Composable
fun TasksScreen(
    vaultEngine: VaultEngine,
    onOpenTaskInspector: (String) -> Unit,
    onOpenTag: (String) -> Unit,
    onShowMessage: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val tasksViewModel: TasksViewModel = viewModel(
        key = "tasks-view-model",
        factory = viewModelFactory {
            initializer { TasksViewModel(vaultEngine) }
        }
    )
    val state by tasksViewModel.uiState.collectAsState()
    val scope = rememberCoroutineScope()
    var quickInput by rememberSaveable { mutableStateOf("") }

    LaunchedEffect(state.errorMessage, state.noticeMessage) {
        val message = state.errorMessage ?: state.noticeMessage
        if (!message.isNullOrBlank()) {
            onShowMessage(message)
            tasksViewModel.clearMessages()
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item(key = "quick-create") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = quickInput,
                        onValueChange = { quickInput = it },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        placeholder = { Text("新建任务，末尾可写 #标签…") }
                    )
                    IconButton(
                        onClick = {
                            scope.launch {
                                val success = tasksViewModel.createQuickTask(quickInput)
                                if (success) quickInput = ""
                            }
                        },
                        enabled = quickInput.isNotBlank() && !state.isWriting
                    ) {
                        Icon(Icons.Outlined.Add, contentDescription = "创建任务")
                    }
                }
            }

            item(key = "status-filters") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    TaskListStatusFilter.entries.forEach { filter ->
                        FilterChip(
                            selected = state.statusFilter == filter,
                            onClick = { tasksViewModel.setStatusFilter(filter) },
                            label = { Text(filter.label) }
                        )
                    }
                }
            }

            item(key = "due-filters") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    TaskDueFilter.entries.forEach { filter ->
                        FilterChip(
                            selected = state.dueFilter == filter,
                            onClick = { tasksViewModel.setDueFilter(filter) },
                            label = { Text(filter.label) }
                        )
                    }
                }
            }

            if (state.availableTags.isNotEmpty()) {
                item(key = "tag-filters") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        FilterChip(
                            selected = state.selectedTag == null,
                            onClick = { tasksViewModel.setSelectedTag(null) },
                            label = { Text("全部标签") }
                        )
                        state.availableTags.forEach { tag ->
                            FilterChip(
                                selected = state.selectedTag.equals(tag, ignoreCase = true),
                                onClick = {
                                    tasksViewModel.setSelectedTag(
                                        if (state.selectedTag.equals(tag, ignoreCase = true)) null else tag
                                    )
                                },
                                label = { Text("#$tag") }
                            )
                        }
                    }
                }
            }

            if (state.visibleTasks.isEmpty() && !state.isLoading) {
                item(key = "empty") {
                    TasksEmptyState(
                        hasAnyTask = state.allTasks.isNotEmpty(),
                        hasActiveFilter = state.statusFilter != TaskListStatusFilter.ALL ||
                            state.dueFilter != TaskDueFilter.ALL ||
                            state.selectedTag != null
                    )
                }
            } else {
                items(state.visibleTasks, key = { it.id }) { task ->
                    TaskListCard(
                        task = task,
                        inToday = state.todayPlanTaskIds.contains(task.id),
                        isWriting = state.isWriting,
                        onToggleDone = { scope.launch { tasksViewModel.toggleTaskCompletion(task.id) } },
                        onToggleToday = { scope.launch { tasksViewModel.toggleTaskInToday(task.id) } },
                        onOpen = { onOpenTaskInspector(task.id) },
                        onOpenTag = onOpenTag
                    )
                }
            }
        }

        if (state.isLoading) {
            CircularProgressIndicator(
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(32.dp)
            )
        }
        if (state.isWriting) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth().align(Alignment.TopCenter))
        }
    }
}

@Composable
private fun TasksEmptyState(hasAnyTask: Boolean, hasActiveFilter: Boolean) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.38f)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(
                imageVector = Icons.Outlined.CheckCircle,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(28.dp)
            )
            Text(
                text = when {
                    !hasAnyTask -> "从第一件事开始"
                    hasActiveFilter -> "当前筛选下没有任务"
                    else -> "任务池是空的"
                },
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Medium
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TaskListCard(
    task: Task,
    inToday: Boolean,
    isWriting: Boolean,
    onToggleDone: () -> Unit,
    onToggleToday: () -> Unit,
    onOpen: () -> Unit,
    onOpenTag: (String) -> Unit
) {
    val done = task.status == TaskStatus.DONE
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 1.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Checkbox(
                checked = done,
                onCheckedChange = { onToggleDone() },
                enabled = !isWriting
            )
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = task.title,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = if (done) FontWeight.Normal else FontWeight.Medium,
                        textDecoration = if (done) TextDecoration.LineThrough else null,
                        color = if (done) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (task.createdBy == SOURCE_AGENT) {
                        Spacer(modifier = Modifier.width(6.dp))
                        AgentBadge()
                    }
                    if (inToday) {
                        Spacer(modifier = Modifier.width(6.dp))
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.10f)
                        ) {
                            Text(
                                text = "今日",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                            )
                        }
                    }
                }

                val due = task.due
                if (due != null || task.tags.isNotEmpty()) {
                    FlowRow(
                        modifier = Modifier.padding(top = 5.dp),
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        if (due != null) {
                            TaskDueBadge(due = due, done = done, today = LocalDate.now())
                        }
                        task.tags.take(5).forEach { tag ->
                            SmallTagChip(label = tag, onClick = { onOpenTag(tag) })
                        }
                    }
                }
            }
            IconButton(
                onClick = onToggleToday,
                enabled = !isWriting
            ) {
                Icon(
                    imageVector = Icons.Outlined.Today,
                    contentDescription = if (inToday) "移出今日" else "加入今日",
                    tint = if (inToday) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun TaskDueBadge(due: LocalDate, done: Boolean, today: LocalDate) {
    val overdue = !done && due < today
    val dueToday = !done && due == today
    val color = when {
        overdue -> MaterialTheme.colorScheme.error
        dueToday -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = color.copy(alpha = if (overdue || dueToday) 0.10f else 0.06f)
    ) {
        Text(
            text = when {
                overdue -> "已逾期 · $due"
                dueToday -> "今日到期"
                else -> due.toString()
            },
            style = MaterialTheme.typography.labelMedium,
            color = color,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
        )
    }
}
