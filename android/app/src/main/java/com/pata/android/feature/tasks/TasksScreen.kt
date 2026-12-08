package com.pata.android.feature.tasks

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.pata.android.core.contract.VaultEngine

/**
 * Tasks 主视图占位实现（归后续 feature-tasks 战线完善）。
 */
@Composable
fun TasksScreen(
    vaultEngine: VaultEngine,
    onOpenTaskInspector: (String) -> Unit,
    onOpenTag: (String) -> Unit,
    onShowMessage: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val tasks by vaultEngine.tasks.collectAsState()

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = "Tasks",
            style = MaterialTheme.typography.headlineSmall
        )
        Text(
            text = "全量任务池占位视图（共 ${tasks.size} 项）",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        tasks.forEach { task ->
            Card(
                onClick = { onOpenTaskInspector(task.id) },
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text(text = task.title, style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = "状态：${task.status.rawValue} · 活动：${task.activities.size}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}
