package com.pata.android.feature.search

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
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
import com.pata.android.core.model.TagAggregateResult
import java.time.LocalDate

/**
 * 全局标签聚合占位实现（依次聚合 Task / Note / Activity，Task Activity 动态继承 Task 标签）。
 */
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
    var aggregate by remember(tagName) { mutableStateOf<TagAggregateResult?>(null) }

    LaunchedEffect(tagName) {
        aggregate = vaultEngine.listByTag(tagName)
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(text = "#$tagName", style = MaterialTheme.typography.headlineSmall)
        val data = aggregate
        Text(
            text = if (data == null) {
                "加载中…"
            } else {
                "Tasks ${data.tasks.size} · Notes ${data.notes.size} · Activities ${data.activities.size}"
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
