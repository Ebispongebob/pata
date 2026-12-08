package com.pata.android.feature.search

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import com.pata.android.core.model.SearchResultItem
import java.time.LocalDate

/**
 * 全局混合搜索占位实现（归后续 feature-search-settings 战线完善，保留上次搜索词）。
 */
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
    var results by remember { mutableStateOf<List<SearchResultItem>>(emptyList()) }

    LaunchedEffect(query) {
        results = if (query.isBlank()) emptyList() else vaultEngine.searchAll(query)
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(text = "全局搜索", style = MaterialTheme.typography.headlineSmall)
        OutlinedTextField(
            value = query,
            onValueChange = onQueryChange,
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            placeholder = { Text("搜索任务、笔记、草稿、活动或文件名…") }
        )
        Text(
            text = "命中 ${results.size} 条（占位视图）",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
