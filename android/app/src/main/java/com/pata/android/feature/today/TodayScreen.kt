package com.pata.android.feature.today

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.pata.android.core.contract.VaultEngine
import com.pata.android.core.model.EntityType
import com.pata.android.core.model.SOURCE_AGENT
import com.pata.android.core.model.Task
import com.pata.android.core.model.TaskStatus
import com.pata.android.core.model.TimelineItem
import com.pata.android.feature.tasks.ActivityComposer
import com.pata.android.feature.tasks.ActivityTimelineRow
import com.pata.android.feature.tasks.AgentBadge
import com.pata.android.feature.tasks.SmallTagChip
import com.pata.android.feature.tasks.StatusEventRow
import com.pata.android.feature.tasks.importFileAndBuildMarkdownLink
import com.pata.android.feature.tasks.rememberVaultFilePicker
import com.pata.android.feature.tasks.vaultErrorMessage
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter

@Composable
fun TodayScreen(
    vaultEngine: VaultEngine,
    selectedDate: LocalDate,
    onSelectDate: (LocalDate) -> Unit,
    onOpenTaskInspector: (String) -> Unit,
    onOpenNote: (String) -> Unit,
    onShowMessage: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val todayViewModel: TodayViewModel = viewModel(
        key = "today-view-model",
        factory = viewModelFactory {
            initializer { TodayViewModel(vaultEngine) }
        }
    )
    val state by todayViewModel.uiState.collectAsState()
    val scope = rememberCoroutineScope()

    var quickTaskInput by rememberSaveable(selectedDate) { mutableStateOf("") }
    var activityDraft by rememberSaveable(selectedDate) { mutableStateOf("") }
    var activityRefs by remember(selectedDate) { mutableStateOf<Map<String, String>>(emptyMap()) }
    var pickerVisible by rememberSaveable(selectedDate) { mutableStateOf(false) }

    LaunchedEffect(selectedDate) {
        todayViewModel.loadDate(selectedDate)
    }

    LaunchedEffect(state.errorMessage, state.noticeMessage) {
        val message = state.errorMessage ?: state.noticeMessage
        if (!message.isNullOrBlank()) {
            onShowMessage(message)
            todayViewModel.clearMessages()
        }
    }

    val openWikiRef: (String, Map<String, String>) -> Unit = { name, refs ->
        scope.launch {
            val note = try {
                vaultEngine.resolveNoteRef(name, refs)
            } catch (_: Throwable) {
                null
            }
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

    val activityAttachmentPicker = rememberVaultFilePicker(
        onFilePicked = { fileName, bytes ->
            scope.launch {
                val result = importFileAndBuildMarkdownLink(
                    vaultEngine = vaultEngine,
                    hostType = EntityType.DAY_PLAN,
                    hostId = selectedDate.toString(),
                    fileName = fileName,
                    bytes = bytes
                )
                result.fold(
                    onSuccess = { link -> activityDraft = appendMarkdownLink(activityDraft, link) },
                    onFailure = { onShowMessage(vaultErrorMessage(it)) }
                )
            }
        },
        onError = onShowMessage
    )

    Box(modifier = modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            item(key = "date-header") {
                TodayDateHeader(
                    selectedDate = selectedDate,
                    onPrevious = { onSelectDate(selectedDate.minusDays(1)) },
                    onNext = { onSelectDate(selectedDate.plusDays(1)) },
                    onBackToToday = { onSelectDate(LocalDate.now()) }
                )
            }

            item(key = "plan-section") {
                TodayPlanSection(
                    state = state,
                    selectedDate = selectedDate,
                    quickTaskInput = quickTaskInput,
                    onQuickTaskInputChange = { quickTaskInput = it },
                    onSubmitQuickTask = {
                        scope.launch {
                            val success = todayViewModel.createTaskAndAddToPlan(quickTaskInput)
                            if (success) quickTaskInput = ""
                        }
                    },
                    onOpenPicker = { pickerVisible = true },
                    onRetryPending = { scope.launch { todayViewModel.retryAddPendingTask() } },
                    onToggleTask = { taskId -> scope.launch { todayViewModel.toggleTaskCompletion(taskId) } },
                    onMoveTask = { taskId, direction -> scope.launch { todayViewModel.movePlanTask(taskId, direction) } },
                    onRemoveTask = { taskId -> scope.launch { todayViewModel.removeTaskFromPlan(taskId) } },
                    onOpenTask = onOpenTaskInspector
                )
            }

            item(key = "timeline-header-composer") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = if (state.isToday) "今日记录" else "当日记录",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "${state.timeline.size}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    ActivityComposer(
                        text = activityDraft,
                        onTextChange = { activityDraft = it },
                        noteRefs = activityRefs,
                        onNoteRefsChange = { activityRefs = it },
                        vaultEngine = vaultEngine,
                        hostType = EntityType.DAY_PLAN,
                        hostId = selectedDate.toString(),
                        placeholder = if (state.isToday) "记录今天发生的事…" else "记录这一天发生的事…",
                        isSubmitting = state.isWriting,
                        onSubmit = {
                            scope.launch {
                                val success = todayViewModel.submitDayActivity(activityDraft, activityRefs)
                                if (success) {
                                    activityDraft = ""
                                    activityRefs = emptyMap()
                                }
                            }
                        },
                        onAttachClick = activityAttachmentPicker
                    )
                }
            }

            if (state.timeline.isEmpty() && !state.isLoading) {
                item(key = "timeline-empty") {
                    Text(
                        text = "这一天还没有记录",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 4.dp)
                    )
                }
            } else {
                items(state.timeline, key = { it.id }) { item ->
                    TodayTimelineItemView(
                        item = item,
                        vaultEngine = vaultEngine,
                        onOpenTaskInspector = onOpenTaskInspector,
                        onOpenWikiRef = openWikiRef,
                        onOpenFileLink = openFileLink,
                        onSaveActivity = { activity, raw, refs ->
                            todayViewModel.updateActivity(activity, raw, refs)
                        },
                        onDeleteActivity = { activityId ->
                            todayViewModel.deleteActivity(activityId)
                        }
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

    if (pickerVisible) {
        TaskPickerDialog(
            tasks = state.allTasks,
            plannedTaskIds = state.dayPlan.taskIds.toSet(),
            isToday = state.isToday,
            onDismiss = { pickerVisible = false },
            onPick = { taskId ->
                scope.launch { todayViewModel.addExistingTaskToPlan(taskId) }
            }
        )
    }
}

private fun appendMarkdownLink(text: String, link: String): String {
    return when {
        text.isBlank() -> link
        text.endsWith("\n\n") -> text + link
        text.endsWith("\n") -> text + "\n" + link
        else -> text + "\n\n" + link
    }
}

@Composable
private fun TodayDateHeader(
    selectedDate: LocalDate,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onBackToToday: () -> Unit
) {
    val isToday = selectedDate == LocalDate.now()
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(onClick = onPrevious) {
            Icon(Icons.AutoMirrored.Outlined.KeyboardArrowLeft, contentDescription = "前一天")
        }
        Column(
            modifier = Modifier.weight(1f),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = "${selectedDate.monthValue} 月 ${selectedDate.dayOfMonth} 日",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (isToday) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.10f)
                    ) {
                        Text(
                            text = "今天",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                }
                Text(
                    text = weekdayLabel(selectedDate),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (!isToday) {
                    TextButton(onClick = onBackToToday) {
                        Text("回到今天")
                    }
                }
            }
        }
        IconButton(onClick = onNext) {
            Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = "后一天")
        }
    }
}

private fun weekdayLabel(date: LocalDate): String {
    val weekday = when (date.dayOfWeek.value) {
        1 -> "一"
        2 -> "二"
        3 -> "三"
        4 -> "四"
        5 -> "五"
        6 -> "六"
        else -> "日"
    }
    return "星期$weekday"
}

@Composable
private fun TodayPlanSection(
    state: TodayUiState,
    selectedDate: LocalDate,
    quickTaskInput: String,
    onQuickTaskInputChange: (String) -> Unit,
    onSubmitQuickTask: () -> Unit,
    onOpenPicker: () -> Unit,
    onRetryPending: () -> Unit,
    onToggleTask: (String) -> Unit,
    onMoveTask: (String, Int) -> Unit,
    onRemoveTask: (String) -> Unit,
    onOpenTask: (String) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = if (state.isToday) "今日计划" else "当日计划",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = "${state.completedPlanCount}/${state.planTasks.size}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = quickTaskInput,
                onValueChange = onQuickTaskInputChange,
                modifier = Modifier.weight(1f),
                singleLine = true,
                placeholder = { Text(if (state.isToday) "添加今天要做的事…" else "添加当日要做的事…") }
            )
            IconButton(
                onClick = onSubmitQuickTask,
                enabled = quickTaskInput.isNotBlank() && !state.isWriting
            ) {
                Icon(Icons.Outlined.Add, contentDescription = "创建并加入计划")
            }
        }

        state.pendingUnplannedTaskId?.let { pendingId ->
            val title = state.allTasks.firstOrNull { it.id == pendingId }?.title ?: "新任务"
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Outlined.WarningAmber,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "「$title」已创建，还未加入计划",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = onRetryPending, enabled = !state.isWriting) {
                        Text("重试")
                    }
                }
            }
        }

        if (state.planTasks.isEmpty() && state.missingPlanTaskIds.isEmpty() && !state.isLoading) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.38f)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = if (state.isToday) "安排今天要推进的几件事" else "安排这一天要推进的几件事",
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium
                    )
                    OutlinedButton(onClick = onOpenPicker) {
                        Icon(Icons.Outlined.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("从任务池挑选")
                    }
                }
            }
        } else {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 1.dp
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    state.planTasks.forEachIndexed { index, task ->
                        TodayPlanTaskRow(
                            task = task,
                            selectedDate = selectedDate,
                            canMoveUp = index > 0,
                            canMoveDown = index < state.planTasks.lastIndex,
                            isWriting = state.isWriting,
                            onToggle = { onToggleTask(task.id) },
                            onMove = { direction -> onMoveTask(task.id, direction) },
                            onRemove = { onRemoveTask(task.id) },
                            onOpen = { onOpenTask(task.id) }
                        )
                    }
                    state.missingPlanTaskIds.forEach { missingId ->
                        MissingPlanTaskRow(
                            taskId = missingId,
                            onRemove = { onRemoveTask(missingId) }
                        )
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                TextButton(onClick = onOpenPicker) {
                    Icon(Icons.Outlined.Search, contentDescription = null, modifier = Modifier.size(17.dp))
                    Spacer(modifier = Modifier.width(5.dp))
                    Text("从任务池挑选")
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TodayPlanTaskRow(
    task: Task,
    selectedDate: LocalDate,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    isWriting: Boolean,
    onToggle: () -> Unit,
    onMove: (Int) -> Unit,
    onRemove: () -> Unit,
    onOpen: () -> Unit
) {
    var menuExpanded by remember(task.id) { mutableStateOf(false) }
    val done = task.status == TaskStatus.DONE
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Checkbox(
            checked = done,
            onCheckedChange = { onToggle() },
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
            }
            val due = task.due
            if (due != null || task.tags.isNotEmpty()) {
                FlowRow(
                    modifier = Modifier.padding(top = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (due != null) {
                        DueBadge(due = due, done = done, today = LocalDate.now())
                    }
                    task.tags.take(4).forEach { tag -> SmallTagChip(label = tag) }
                }
            }
        }
        IconButton(
            onClick = { onMove(-1) },
            enabled = canMoveUp && !isWriting,
            modifier = Modifier.size(32.dp)
        ) {
            Icon(Icons.Outlined.ArrowUpward, contentDescription = "上移", modifier = Modifier.size(17.dp))
        }
        IconButton(
            onClick = { onMove(1) },
            enabled = canMoveDown && !isWriting,
            modifier = Modifier.size(32.dp)
        ) {
            Icon(Icons.Outlined.ArrowDownward, contentDescription = "下移", modifier = Modifier.size(17.dp))
        }
        Box {
            IconButton(onClick = { menuExpanded = true }, modifier = Modifier.size(32.dp)) {
                Icon(Icons.Outlined.MoreVert, contentDescription = "计划任务操作", modifier = Modifier.size(18.dp))
            }
            DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                DropdownMenuItem(
                    text = { Text(if (selectedDate == LocalDate.now()) "移出今日计划" else "移出当日计划") },
                    onClick = {
                        menuExpanded = false
                        onRemove()
                    }
                )
            }
        }
    }
}

@Composable
private fun MissingPlanTaskRow(taskId: String, onRemove: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = Icons.Outlined.WarningAmber,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.error,
            modifier = Modifier.size(18.dp)
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = "任务已被删除（$taskId）",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f)
        )
        TextButton(onClick = onRemove) {
            Text("清除引用")
        }
    }
}

@Composable
private fun DueBadge(due: LocalDate, done: Boolean, today: LocalDate) {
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

@Composable
private fun TaskPickerDialog(
    tasks: List<Task>,
    plannedTaskIds: Set<String>,
    isToday: Boolean,
    onDismiss: () -> Unit,
    onPick: (String) -> Unit
) {
    var query by rememberSaveable { mutableStateOf("") }
    val candidates = tasks
        .filterNot { plannedTaskIds.contains(it.id) }
        .filter { task ->
            query.isBlank() || task.title.contains(query, ignoreCase = true) ||
                task.tags.any { it.contains(query, ignoreCase = true) }
        }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (isToday) "加入今日计划" else "加入当日计划") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    placeholder = { Text("搜索任务或标签…") }
                )
                if (candidates.isEmpty()) {
                    Text(
                        text = if (query.isBlank()) "任务池里暂时没有可安排的任务" else "没有匹配的任务",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    LazyColumn(modifier = Modifier.heightIn(max = 360.dp)) {
                        items(candidates, key = { it.id }) { task ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onPick(task.id) }
                                    .padding(vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = if (task.status == TaskStatus.DONE) Icons.Outlined.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
                                    contentDescription = null,
                                    tint = if (task.status == TaskStatus.DONE) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(19.dp)
                                )
                                Spacer(modifier = Modifier.width(9.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = task.title,
                                        style = MaterialTheme.typography.bodyLarge,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (task.tags.isNotEmpty()) {
                                        Text(
                                            text = task.tags.joinToString("  ") { "#$it" },
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1
                                        )
                                    }
                                }
                                Icon(Icons.Outlined.Add, contentDescription = "加入计划")
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("完成")
            }
        }
    )
}

@Composable
private fun TodayTimelineItemView(
    item: TimelineItem,
    vaultEngine: VaultEngine,
    onOpenTaskInspector: (String) -> Unit,
    onOpenWikiRef: (String, Map<String, String>) -> Unit,
    onOpenFileLink: (String) -> Unit,
    onSaveActivity: suspend (com.pata.android.core.model.Activity, String, Map<String, String>) -> Boolean,
    onDeleteActivity: suspend (String) -> Boolean
) {
    when (item) {
        is TimelineItem.DayActivityItem -> {
            ActivityTimelineRow(
                activity = item.activity,
                effectiveTags = item.activity.tags,
                timeText = formatTimelineTime(item.at),
                vaultEngine = vaultEngine,
                hostType = EntityType.DAY_PLAN,
                hostId = item.date.toString(),
                onOpenWikiRef = onOpenWikiRef,
                onOpenFileLink = onOpenFileLink,
                onSaveActivity = { raw, refs -> onSaveActivity(item.activity, raw, refs) },
                onDeleteActivity = { onDeleteActivity(item.activity.id) }
            )
        }
        is TimelineItem.TaskActivityItem -> {
            ActivityTimelineRow(
                activity = item.activity,
                effectiveTags = item.effectiveTags,
                timeText = formatTimelineTime(item.at),
                vaultEngine = vaultEngine,
                hostType = EntityType.TASK,
                hostId = item.taskId,
                taskTitle = item.taskTitle,
                onTaskClick = { onOpenTaskInspector(item.taskId) },
                onOpenWikiRef = onOpenWikiRef,
                onOpenFileLink = onOpenFileLink,
                onSaveActivity = { raw, refs -> onSaveActivity(item.activity, raw, refs) },
                onDeleteActivity = { onDeleteActivity(item.activity.id) }
            )
        }
        is TimelineItem.TaskStatusChanged -> {
            val completed = item.action == com.pata.android.core.model.StatusEventAction.COMPLETED
            StatusEventRow(
                timeText = formatTimelineTime(item.at),
                label = "${if (completed) "完成任务" else "重新打开"} · ${item.taskTitle}",
                by = item.by,
                onClick = { onOpenTaskInspector(item.taskId) }
            )
        }
        is TimelineItem.TaskCreated -> {
            StatusEventRow(
                timeText = formatTimelineTime(item.at),
                label = "创建任务 · ${item.taskTitle}",
                by = item.by,
                onClick = { onOpenTaskInspector(item.taskId) }
            )
        }
    }
}

private fun formatTimelineTime(at: OffsetDateTime): String {
    return at.format(DateTimeFormatter.ofPattern("HH:mm"))
}
