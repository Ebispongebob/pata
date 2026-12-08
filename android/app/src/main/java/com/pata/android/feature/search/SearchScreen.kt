package com.pata.android.feature.search

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.CheckBox
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.pata.android.core.contract.VaultEngine
import com.pata.android.core.model.EntityType
import com.pata.android.core.model.Note
import com.pata.android.core.model.SearchResultItem
import com.pata.android.core.model.TagSummary
import com.pata.android.core.model.Task
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter

@Composable
fun SearchScreen(
    vaultEngine: VaultEngine,
    query: String,
    onQueryChange: (String) -> Unit,
    onOpenTaskInspector: (String) -> Unit,
    onOpenNote: (String) -> Unit,
    onOpenDay: (LocalDate) -> Unit,
    onOpenTag: (String) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val queryStore = remember { SharedPreferencesSearchQueryStore(context) }
    val searchViewModel: SearchViewModel = viewModel(
        key = "global-search",
        factory = viewModelFactory {
            initializer {
                SearchViewModel(
                    vaultEngine = vaultEngine,
                    queryStore = queryStore,
                    initialQuery = query
                )
            }
        }
    )
    val state by searchViewModel.uiState.collectAsState()
    val tasks by vaultEngine.tasks.collectAsState()
    val notes by vaultEngine.notes.collectAsState()
    val health by vaultEngine.health.collectAsState()

    var didSyncRestoredQuery by rememberSaveable { mutableStateOf(false) }
    var showAllTags by rememberSaveable { mutableStateOf(false) }
    var pendingFile by remember { mutableStateOf<SearchResultItem?>(null) }

    LaunchedEffect(state.isRestoringQuery) {
        if (!state.isRestoringQuery && !didSyncRestoredQuery) {
            if (state.query != query) {
                onQueryChange(state.query)
            }
            didSyncRestoredQuery = true
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        OutlinedTextField(
            value = state.query,
            onValueChange = { newValue ->
                searchViewModel.onQueryChange(newValue)
                onQueryChange(newValue)
            },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            leadingIcon = {
                Icon(imageVector = Icons.Outlined.Search, contentDescription = null)
            },
            trailingIcon = {
                if (state.query.isNotEmpty()) {
                    IconButton(
                        onClick = {
                            searchViewModel.clearQuery()
                            onQueryChange("")
                        }
                    ) {
                        Icon(imageVector = Icons.Outlined.Close, contentDescription = "清空搜索")
                    }
                }
            },
            placeholder = { Text("搜索任务、笔记、活动或附件…") }
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            SearchTypeFilter.entries.forEach { filter ->
                FilterChip(
                    selected = state.selectedFilter == filter,
                    onClick = { searchViewModel.selectFilter(filter) },
                    label = { Text(filter.label) }
                )
            }
        }

        when {
            state.isRestoringQuery -> {
                SearchCenteredContent(modifier = Modifier.weight(1f)) {
                    CircularProgressIndicator()
                }
            }
            !state.hasQuery -> {
                if (showAllTags) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "全部标签",
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = { showAllTags = false }) {
                            Text("收起")
                        }
                    }
                    TagsScreen(
                        vaultEngine = vaultEngine,
                        onOpenTag = onOpenTag,
                        modifier = Modifier.weight(1f)
                    )
                } else {
                    SearchStartContent(
                        tags = state.tagShortcuts,
                        onOpenTag = onOpenTag,
                        onShowAllTags = { showAllTags = true },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
            state.isSearching && state.visibleResults.isEmpty() -> {
                SearchCenteredContent(modifier = Modifier.weight(1f)) {
                    CircularProgressIndicator()
                }
            }
            state.errorMessage != null -> {
                SearchCenteredContent(modifier = Modifier.weight(1f)) {
                    Text(
                        text = state.errorMessage.orEmpty(),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.error
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    TextButton(onClick = { searchViewModel.refresh() }) {
                        Text("重试")
                    }
                }
            }
            state.hasNoMatches -> {
                SearchCenteredContent(modifier = Modifier.weight(1f)) {
                    Icon(
                        imageVector = Icons.Outlined.Search,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(32.dp)
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "没有找到「${state.committedQuery}」",
                        style = MaterialTheme.typography.bodyLarge
                    )
                    Text(
                        text = "换个关键词或类型试试",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            else -> {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    item {
                        Text(
                            text = "命中 ${state.visibleResults.size} 条",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    items(
                        items = state.visibleResults,
                        key = { "${it.type.rawValue}-${it.id}" }
                    ) { result ->
                        SearchResultCard(
                            result = result,
                            query = state.committedQuery,
                            tags = tagsForResult(result, tasks, notes),
                            onClick = {
                                when (result.type) {
                                    EntityType.TASK -> onOpenTaskInspector(result.id)
                                    EntityType.NOTE -> onOpenNote(result.id)
                                    EntityType.ACTIVITY -> {
                                        val taskId = result.taskId
                                        val planDate = result.planDate
                                        when {
                                            taskId != null -> onOpenTaskInspector(taskId)
                                            planDate != null -> onOpenDay(planDate)
                                        }
                                    }
                                    EntityType.FILE -> pendingFile = result
                                    EntityType.DAY_PLAN -> result.planDate?.let(onOpenDay)
                                }
                            }
                        )
                    }
                }
            }
        }
    }

    pendingFile?.let { fileResult ->
        AlertDialog(
            onDismissRequest = { pendingFile = null },
            icon = {
                Icon(imageVector = Icons.Outlined.AttachFile, contentDescription = null)
            },
            title = { Text(fileResult.title) },
            text = {
                Text(
                    text = fileResult.path,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        openFileExternally(
                            context = context,
                            result = fileResult,
                            vaultRootPath = health.vaultPath
                        )
                        pendingFile = null
                    }
                ) {
                    Text("打开")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingFile = null }) {
                    Text("取消")
                }
            }
        )
    }
}

@Composable
private fun SearchCenteredContent(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    Box(modifier = modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            content()
        }
    }
}

@Composable
private fun SearchStartContent(
    tags: List<TagSummary>,
    onOpenTag: (String) -> Unit,
    onShowAllTags: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = Icons.Outlined.Search,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(36.dp)
        )
        Spacer(modifier = Modifier.height(10.dp))
        Text(
            text = "搜索整个 Vault",
            style = MaterialTheme.typography.titleMedium
        )
        Text(
            text = "任务 · 笔记 · 草稿 · 逐字稿 · 活动 · 附件",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        if (tags.isNotEmpty()) {
            Spacer(modifier = Modifier.height(28.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "近期标签",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = onShowAllTags) {
                    Text("全部标签")
                }
            }
            Spacer(modifier = Modifier.height(4.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                tags.chunked(3).forEach { rowTags ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        rowTags.forEach { tag ->
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                shape = MaterialTheme.shapes.medium,
                                modifier = Modifier.weight(1f)
                            ) {
                                TextButton(
                                    onClick = { onOpenTag(tag.name) },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = "#${tag.name} · ${tag.totalCount}",
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                        repeat(3 - rowTags.size) {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchResultCard(
    result: SearchResultItem,
    query: String,
    tags: List<String>,
    onClick: () -> Unit
) {
    Card(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.padding(14.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.Top
        ) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = MaterialTheme.shapes.medium
            ) {
                Icon(
                    imageVector = iconForSearchType(result.type),
                    contentDescription = labelForSearchType(result.type),
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(8.dp)
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    SmallResultPill(text = labelForSearchType(result.type))
                    if (result.isDraft) {
                        SmallResultPill(text = "草稿")
                    }
                    result.status?.let { status ->
                        SmallResultPill(text = if (status.rawValue == "done") "已完成" else "待办")
                    }
                }
                HighlightedText(
                    text = result.title.ifBlank { "未命名" },
                    query = query,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2
                )
                result.snippet?.takeIf { it.isNotBlank() }?.let { snippet ->
                    HighlightedText(
                        text = snippet,
                        query = query,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 3
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    tags.take(3).forEach { tag ->
                        SmallResultPill(text = "#$tag")
                    }
                    Text(
                        text = searchTimeFormatter.format(result.time),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1
                    )
                }
                Text(
                    text = result.path,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun SmallResultPill(text: String) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = MaterialTheme.shapes.small
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            maxLines = 1
        )
    }
}

@Composable
private fun HighlightedText(
    text: String,
    query: String,
    style: androidx.compose.ui.text.TextStyle,
    modifier: Modifier = Modifier,
    color: androidx.compose.ui.graphics.Color = androidx.compose.ui.graphics.Color.Unspecified,
    maxLines: Int = Int.MAX_VALUE
) {
    val primary = MaterialTheme.colorScheme.primary
    val annotated = remember(text, query, primary) {
        buildHighlightedString(text = text, query = query, highlightColor = primary)
    }
    Text(
        text = annotated,
        style = style,
        color = color,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
    )
}

private fun buildHighlightedString(
    text: String,
    query: String,
    highlightColor: androidx.compose.ui.graphics.Color
): AnnotatedString {
    val trimmedQuery = query.trim()
    if (trimmedQuery.isEmpty() || text.isEmpty()) {
        return AnnotatedString(text)
    }
    val lowerText = text.lowercase()
    val lowerQuery = trimmedQuery.lowercase()
    var cursor = 0
    var match = lowerText.indexOf(lowerQuery, startIndex = cursor)
    return buildAnnotatedString {
        while (match >= 0) {
            append(text.substring(cursor, match))
            withStyle(
                SpanStyle(
                    color = highlightColor,
                    fontWeight = FontWeight.SemiBold
                )
            ) {
                append(text.substring(match, match + trimmedQuery.length))
            }
            cursor = match + trimmedQuery.length
            match = lowerText.indexOf(lowerQuery, startIndex = cursor)
        }
        append(text.substring(cursor))
    }
}

private fun iconForSearchType(type: EntityType): ImageVector = when (type) {
    EntityType.TASK -> Icons.Outlined.CheckBox
    EntityType.NOTE -> Icons.Outlined.Description
    EntityType.ACTIVITY -> Icons.Outlined.History
    EntityType.FILE -> Icons.Outlined.AttachFile
    EntityType.DAY_PLAN -> Icons.Outlined.History
}

private fun labelForSearchType(type: EntityType): String = when (type) {
    EntityType.TASK -> "任务"
    EntityType.NOTE -> "笔记"
    EntityType.ACTIVITY -> "记录"
    EntityType.FILE -> "附件"
    EntityType.DAY_PLAN -> "Today"
}

private fun tagsForResult(
    result: SearchResultItem,
    tasks: List<Task>,
    notes: List<Note>
): List<String> {
    return when (result.type) {
        EntityType.TASK -> tasks.firstOrNull { it.id == result.id }?.tags.orEmpty()
        EntityType.NOTE -> notes.firstOrNull { it.id == result.id }?.tags.orEmpty()
        EntityType.ACTIVITY -> {
            val task = result.taskId?.let { taskId -> tasks.firstOrNull { it.id == taskId } }
            val activity = task?.activities?.firstOrNull { it.id == result.id }
            if (task != null && activity != null) {
                (activity.tags + task.tags).distinctBy { it.lowercase() }
            } else {
                emptyList()
            }
        }
        else -> emptyList()
    }
}

private fun openFileExternally(
    context: android.content.Context,
    result: SearchResultItem,
    vaultRootPath: String?
) {
    val uri = resolveFileUri(result = result, vaultRootPath = vaultRootPath)
    if (uri == null) {
        Toast.makeText(context, "文件已保存在 Vault 中，接入系统预览后可直接打开", Toast.LENGTH_SHORT).show()
        return
    }

    val extension = result.title.substringAfterLast('.', "").lowercase()
    val mimeType = MimeTypeMap.getSingleton()
        .getMimeTypeFromExtension(extension)
        ?: "*/*"
    val intent = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(uri, mimeType)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    try {
        context.startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, "没有可打开此文件的应用", Toast.LENGTH_SHORT).show()
    } catch (_: RuntimeException) {
        Toast.makeText(context, "暂时无法打开此文件", Toast.LENGTH_SHORT).show()
    }
}

private fun resolveFileUri(
    result: SearchResultItem,
    vaultRootPath: String?
): Uri? {
    val directUri = runCatching { Uri.parse(result.path) }.getOrNull()
    if (directUri?.scheme.equals("content", ignoreCase = true)) {
        return directUri
    }

    val rootUri = vaultRootPath?.let { raw -> runCatching { Uri.parse(raw) }.getOrNull() }
    if (rootUri?.scheme?.equals("content", ignoreCase = true) != true) {
        return null
    }
    val normalizedRelativePath = result.path.trimStart('/')
    val segments = normalizedRelativePath.split('/').filter { it.isNotEmpty() }
    if (segments.isEmpty() || segments.any { it == "." || it == ".." }) {
        return null
    }
    return runCatching {
        val treeDocumentId = DocumentsContract.getTreeDocumentId(rootUri)
        val childDocumentId = "$treeDocumentId/${segments.joinToString("/")}"
        DocumentsContract.buildDocumentUriUsingTree(rootUri, childDocumentId)
    }.getOrNull()
}

private val searchTimeFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
