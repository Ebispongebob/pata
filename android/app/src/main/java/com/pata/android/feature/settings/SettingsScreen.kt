package com.pata.android.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.pata.android.core.contract.SettingsStore
import com.pata.android.core.contract.VaultEngine
import com.pata.android.core.model.AsrConstants

/**
 * 单页设置占位实现（阶段 10 规范：纵向「外观 / 存储 / 语音转写」三分区，无二级导航）。
 */
@Composable
fun SettingsScreen(
    settingsStore: SettingsStore,
    vaultEngine: VaultEngine,
    onBack: () -> Unit,
    onShowMessage: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val settings by settingsStore.settings.collectAsState()
    val health by vaultEngine.health.collectAsState()

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text(text = "设置", style = MaterialTheme.typography.headlineSmall)
        Text(
            text = "外观：主题 ${settings.themeMode.rawValue} · 强调色 ${settings.accentColorHex ?: "跟随系统"}",
            style = MaterialTheme.typography.bodyLarge
        )
        Text(
            text = "存储：${health.vaultPath ?: "未配置 Vault"}",
            style = MaterialTheme.typography.bodyLarge
        )
        Text(
            text = "语音转写：${AsrConstants.PROVIDER_NAME} · ${AsrConstants.MODEL_NAME} · ${AsrConstants.REGION_NAME}（${if (settings.asrApiKeyConfigured) "已配置" else "未配置"}）",
            style = MaterialTheme.typography.bodyLarge
        )
    }
}
