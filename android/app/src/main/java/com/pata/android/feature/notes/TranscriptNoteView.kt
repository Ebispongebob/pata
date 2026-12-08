package com.pata.android.feature.notes

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pata.android.core.model.AsrFormatter
import com.pata.android.core.model.AsrTaskState
import com.pata.android.core.model.AsrTaskStatus
import com.pata.android.core.model.AudioPlaybackState
import com.pata.android.core.model.Note
import com.pata.android.ui.theme.PataColors

@Composable
internal fun TranscriptNoteView(
    note: Note,
    state: NotesUiState,
    onTogglePlayPause: () -> Unit,
    onTimestampClick: (Long) -> Unit,
    onSeekFinished: (Long) -> Unit,
    onCyclePlaybackSpeed: () -> Unit,
    onStartOrRetryTranscription: (isRetranscribe: Boolean) -> Unit,
    onConfirmReplaceTranscript: () -> Unit,
    onDismissPendingReplacement: () -> Unit,
    onCancelTranscription: () -> Unit,
    onOpenSettingsForAsrKey: () -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onCloseSearch: () -> Unit,
    modifier: Modifier = Modifier
) {
    var showRetranscribeConfirm by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()

    // 拖动进度条松开后，平滑滚动定位到对应逐字稿段落（正常播放不触发滚动）
    LaunchedEffect(state.scrollTarget?.token) {
        val target = state.scrollTarget ?: return@LaunchedEffect
        if (target.segmentIndex in state.transcriptSegments.indices) {
            listState.animateScrollToItem(target.segmentIndex)
        }
    }

    val isTranscribing = state.asrStatus?.state in setOf(
        AsrTaskState.UPLOADING,
        AsrTaskState.TRANSCRIBING,
        AsrTaskState.WRITING
    )
    val hasTranscriptBody = note.body.isNotBlank()

    Column(
        modifier = modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // 顶部常驻原生音频播放器
        TranscriptAudioPlayerCard(
            audioFileName = note.audioFile?.substringAfterLast('/').orEmpty().ifBlank { "录音文件.mp3" },
            playbackState = state.playbackState,
            playbackSpeed = state.playbackSpeed,
            isTranscribing = isTranscribing,
            hasTranscriptBody = hasTranscriptBody,
            onTogglePlayPause = onTogglePlayPause,
            onSeekFinished = onSeekFinished,
            onCyclePlaybackSpeed = onCyclePlaybackSpeed,
            onRequestRetranscribe = { showRetranscribeConfirm = true },
            onStartOrRetry = { onStartOrRetryTranscription(false) },
            onCancelTranscription = onCancelTranscription
        )

        // ASR 转写状态 / 失败重试 / 替换确认横幅
        state.asrStatus?.let { status ->
            AsrStatusBanner(
                status = status,
                asrApiKeyConfigured = state.asrApiKeyConfigured,
                hasTranscriptBody = hasTranscriptBody,
                onRetry = { onStartOrRetryTranscription(hasTranscriptBody) },
                onConfirmReplace = onConfirmReplaceTranscript,
                onDismissReplace = onDismissPendingReplacement,
                onOpenSettings = onOpenSettingsForAsrKey
            )
        }

        // 页内搜索栏（可展开/收起）
        if (state.transcriptSearchOpen) {
            val matchCount = remember(state.transcriptSegments, state.transcriptSearchQuery) {
                countSearchMatches(state.transcriptSegments, state.transcriptSearchQuery)
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = state.transcriptSearchQuery,
                    onValueChange = onSearchQueryChange,
                    singleLine = true,
                    placeholder = { Text("在逐字稿中搜索") },
                    leadingIcon = {
                        Icon(Icons.Outlined.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                    },
                    trailingIcon = {
                        if (state.transcriptSearchQuery.isNotEmpty()) {
                            Text(
                                text = "$matchCount 处",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(end = 8.dp)
                            )
                        }
                    },
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = onCloseSearch) {
                    Icon(Icons.Outlined.Close, contentDescription = "关闭搜索")
                }
            }
        }

        // 只读逐字稿正文区域（支持选择、复制、搜索高亮与时间戳点击跳播）
        if (state.transcriptSegments.isEmpty()) {
            EmptyTranscriptState(
                isTranscribing = isTranscribing,
                asrApiKeyConfigured = state.asrApiKeyConfigured,
                onStartTranscription = { onStartOrRetryTranscription(false) },
                onOpenSettings = onOpenSettingsForAsrKey,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            )
        } else {
            SelectionContainer(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    items(
                        items = state.transcriptSegments,
                        key = { seg -> "seg-${seg.index}-${seg.timestampMs ?: -1}" }
                    ) { segment ->
                        TranscriptSegmentRow(
                            segment = segment,
                            searchQuery = state.transcriptSearchQuery,
                            isHighlighted = state.highlightedSegmentIndex == segment.index,
                            onTimestampClick = onTimestampClick
                        )
                    }
                }
            }
        }
    }

    if (showRetranscribeConfirm) {
        AlertDialog(
            onDismissRequest = { showRetranscribeConfirm = false },
            title = { Text("重新转写语音") },
            text = { Text("将使用原 MP3 重新生成逐字稿。转写完成后需您确认才会替换当前内容，标题与标签均保留。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showRetranscribeConfirm = false
                        onStartOrRetryTranscription(true)
                    }
                ) {
                    Text("开始重新转写")
                }
            },
            dismissButton = {
                TextButton(onClick = { showRetranscribeConfirm = false }) {
                    Text("取消")
                }
            }
        )
    }
}

@Composable
private fun TranscriptAudioPlayerCard(
    audioFileName: String,
    playbackState: AudioPlaybackState,
    playbackSpeed: Float,
    isTranscribing: Boolean,
    hasTranscriptBody: Boolean,
    onTogglePlayPause: () -> Unit,
    onSeekFinished: (Long) -> Unit,
    onCyclePlaybackSpeed: () -> Unit,
    onRequestRetranscribe: () -> Unit,
    onStartOrRetry: () -> Unit,
    onCancelTranscription: () -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }
    var isDragging by remember { mutableStateOf(false) }
    var dragPositionMs by remember { mutableLongStateOf(0L) }

    val durationMs = playbackState.durationMs.coerceAtLeast(0L)
    val displayedPositionMs = if (isDragging) dragPositionMs else playbackState.positionMs.coerceAtLeast(0L)
    val sliderFraction = if (durationMs > 0L) {
        (displayedPositionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.GraphicEq,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = audioFileName,
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )

                // 倍速切换
                Surface(
                    onClick = onCyclePlaybackSpeed,
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.surface
                ) {
                    Text(
                        text = formatSpeedLabel(playbackSpeed),
                        style = MaterialTheme.typography.labelMedium,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }

                Box {
                    IconButton(
                        onClick = { menuExpanded = true },
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.MoreHoriz,
                            contentDescription = "转写菜单",
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false }
                    ) {
                        if (isTranscribing) {
                            DropdownMenuItem(
                                text = { Text("取消转写") },
                                onClick = {
                                    menuExpanded = false
                                    onCancelTranscription()
                                }
                            )
                        } else if (hasTranscriptBody) {
                            DropdownMenuItem(
                                text = { Text("重新转写") },
                                leadingIcon = {
                                    Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                                },
                                onClick = {
                                    menuExpanded = false
                                    onRequestRetranscribe()
                                }
                            )
                        } else {
                            DropdownMenuItem(
                                text = { Text("开始转写 / 重试转写") },
                                leadingIcon = {
                                    Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                                },
                                onClick = {
                                    menuExpanded = false
                                    onStartOrRetry()
                                }
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilledTonalIconButton(
                    onClick = onTogglePlayPause,
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(
                        imageVector = if (playbackState.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        contentDescription = if (playbackState.isPlaying) "暂停" else "播放",
                        modifier = Modifier.size(20.dp)
                    )
                }

                Slider(
                    value = sliderFraction,
                    onValueChange = { fraction ->
                        isDragging = true
                        dragPositionMs = (fraction * durationMs).toLong()
                    },
                    onValueChangeFinished = {
                        isDragging = false
                        onSeekFinished(dragPositionMs)
                    },
                    enabled = durationMs > 0L,
                    modifier = Modifier.weight(1f)
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = AsrFormatter.formatMilliseconds(displayedPositionMs),
                    style = MaterialTheme.typography.labelMedium,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = AsrFormatter.formatMilliseconds(durationMs),
                    style = MaterialTheme.typography.labelMedium,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (!playbackState.error.isNullOrBlank()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.WarningAmber,
                        contentDescription = null,
                        tint = PataColors.SemanticWarning,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = playbackState.error,
                        style = MaterialTheme.typography.labelMedium,
                        color = PataColors.SemanticWarning
                    )
                }
            }
        }
    }
}

@Composable
private fun AsrStatusBanner(
    status: AsrTaskStatus,
    asrApiKeyConfigured: Boolean,
    hasTranscriptBody: Boolean,
    onRetry: () -> Unit,
    onConfirmReplace: () -> Unit,
    onDismissReplace: () -> Unit,
    onOpenSettings: () -> Unit
) {
    when (status.state) {
        AsrTaskState.UPLOADING,
        AsrTaskState.TRANSCRIBING,
        AsrTaskState.WRITING -> {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = status.stageMessage.ifBlank { "正在转写…" },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
            }
        }

        AsrTaskState.FAILED -> {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.65f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = status.error ?: status.stageMessage.ifBlank { "转写失败" },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.weight(1f)
                    )
                    if (!asrApiKeyConfigured) {
                        TextButton(onClick = onOpenSettings) {
                            Text("配置 Key")
                        }
                    } else {
                        TextButton(onClick = onRetry) {
                            Text(if (hasTranscriptBody) "重新转写" else "重试")
                        }
                    }
                }
            }
        }

        AsrTaskState.PENDING_CONFIRMATION -> {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.secondaryContainer,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "新逐字稿已生成",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = onDismissReplace) {
                        Text("保留原稿")
                    }
                    Button(onClick = onConfirmReplace) {
                        Text("替换逐字稿")
                    }
                }
            }
        }

        AsrTaskState.IDLE,
        AsrTaskState.COMPLETED -> {
            if (!status.warning.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = PataColors.SemanticWarning.copy(alpha = 0.12f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = status.warning,
                        style = MaterialTheme.typography.labelMedium,
                        color = PataColors.SemanticWarning,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun EmptyTranscriptState(
    isTranscribing: Boolean,
    asrApiKeyConfigured: Boolean,
    onStartTranscription: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier,
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.padding(24.dp)
        ) {
            Icon(
                imageVector = Icons.Outlined.GraphicEq,
                contentDescription = null,
                modifier = Modifier.size(32.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = if (isTranscribing) "正在转写语音，完成后自动写入" else "暂无逐字稿正文",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (!isTranscribing) {
                if (asrApiKeyConfigured) {
                    OutlinedButton(onClick = onStartTranscription) {
                        Text("开始转写")
                    }
                } else {
                    OutlinedButton(onClick = onOpenSettings) {
                        Text("前往设置配置 API Key")
                    }
                }
            }
        }
    }
}

@Composable
private fun TranscriptSegmentRow(
    segment: TranscriptSegment,
    searchQuery: String,
    isHighlighted: Boolean,
    onTimestampClick: (Long) -> Unit
) {
    val highlightColor by animateColorAsState(
        targetValue = if (isHighlighted) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
        } else {
            Color.Transparent
        },
        animationSpec = tween(durationMillis = 320),
        label = "transcriptSegmentHighlight"
    )
    val matchHighlightBg = MaterialTheme.colorScheme.tertiaryContainer
    val matchHighlightFg = MaterialTheme.colorScheme.onTertiaryContainer

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(highlightColor)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        if (segment.timestampMs != null && segment.timestampLabel != null) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "[${segment.timestampLabel}]",
                    style = MaterialTheme.typography.labelMedium,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .clickable { onTimestampClick(segment.timestampMs) }
                        .padding(horizontal = 4.dp, vertical = 2.dp)
                )
                if (!segment.speaker.isNullOrBlank()) {
                    Text(
                        text = segment.speaker,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        if (segment.text.isNotEmpty()) {
            val annotated = remember(segment.text, searchQuery, matchHighlightBg, matchHighlightFg) {
                buildHighlightedText(
                    source = segment.text,
                    query = searchQuery,
                    highlightBackground = matchHighlightBg,
                    highlightForeground = matchHighlightFg
                )
            }
            Text(
                text = annotated,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

private fun buildHighlightedText(
    source: String,
    query: String,
    highlightBackground: Color,
    highlightForeground: Color
): AnnotatedString {
    val q = query.trim()
    if (q.isEmpty()) return AnnotatedString(source)

    val lowerSource = source.lowercase()
    val lowerQuery = q.lowercase()
    return buildAnnotatedString {
        append(source)
        var start = 0
        while (start < lowerSource.length) {
            val found = lowerSource.indexOf(lowerQuery, start)
            if (found < 0) break
            addStyle(
                style = SpanStyle(
                    background = highlightBackground,
                    color = highlightForeground,
                    fontWeight = FontWeight.Medium
                ),
                start = found,
                end = found + lowerQuery.length
            )
            start = found + lowerQuery.length
        }
    }
}

private fun countSearchMatches(segments: List<TranscriptSegment>, query: String): Int {
    val q = query.trim().lowercase()
    if (q.isEmpty()) return 0
    var count = 0
    for (seg in segments) {
        val text = seg.text.lowercase()
        var idx = 0
        while (idx < text.length) {
            val found = text.indexOf(q, idx)
            if (found < 0) break
            count++
            idx = found + q.length
        }
    }
    return count
}

private fun formatSpeedLabel(speed: Float): String {
    return if (speed == speed.toInt().toFloat()) {
        "${speed.toInt()}.0x"
    } else {
        "${speed}x"
    }
}
