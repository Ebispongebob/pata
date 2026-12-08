package com.pata.android.feature.tasks

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.pata.android.core.contract.VaultEngine
import com.pata.android.core.model.Task

/**
 * 全局唯一的 Task Inspector Sheet 占位实现（遵循阶段 13 单一详情栏规则，供 Today / Tasks / Tag / Search 复用）。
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
    var task by remember(taskId) { mutableStateOf<Task?>(null) }

    LaunchedEffect(taskId) {
        task = vaultEngine.getTask(taskId)
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            val current = task
            if (current == null) {
                Text(text = "任务不存在或已删除", style = MaterialTheme.typography.titleMedium)
            } else {
                Text(text = current.title, style = MaterialTheme.typography.headlineSmall)
                Text(
                    text = "状态：${current.status.rawValue} · 标签：${current.tags.joinToString(", ").ifEmpty { "无" }}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (current.description.isNotBlank()) {
                    Text(text = current.description, style = MaterialTheme.typography.bodyLarge)
                }
                Text(
                    text = "活动记录（${current.activities.size}）",
                    style = MaterialTheme.typography.titleMedium
                )
                current.activities.forEach { act ->
                    Text(
                        text = "• ${act.body}",
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
        }
    }
}
