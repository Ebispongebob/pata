package com.pata.android.feature.today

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
import java.time.LocalDate

/**
 * Today 主视图占位实现（归后续 feature-today 战线完善）。
 */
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
    val tasks by vaultEngine.tasks.collectAsState()

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = "Today · $selectedDate",
            style = MaterialTheme.typography.headlineSmall
        )
        Text(
            text = "今日计划与当日时间线占位视图（当前任务数：${tasks.size}）",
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
                    if (task.description.isNotBlank()) {
                        Text(
                            text = task.description,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}
