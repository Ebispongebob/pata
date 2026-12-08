package com.pata.android.feature.settings

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.pata.android.core.contract.SettingsStore
import com.pata.android.core.contract.VaultEngine
import com.pata.android.core.model.AsrConstants
import com.pata.android.core.model.ThemeMode
import com.pata.android.ui.theme.PataColors
import com.pata.android.ui.theme.PataLogo
import java.io.File

@Composable
fun SettingsScreen(
    settingsStore: SettingsStore,
    vaultEngine: VaultEngine,
    onBack: () -> Unit,
    onShowMessage: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val keyClearer = remember(settingsStore) {
        (settingsStore as? AsrApiKeyClearer) ?: FileBackedAsrApiKeyClearer(context)
    }
    val settingsViewModel: SettingsViewModel = viewModel(
        key = "settings",
        factory = viewModelFactory {
            initializer {
                SettingsViewModel(
                    settingsStore = settingsStore,
                    vaultEngine = vaultEngine,
                    asrApiKeyClearer = keyClearer
                )
            }
        }
    )
    val state by settingsViewModel.uiState.collectAsState()

    var apiKeyInput by remember { mutableStateOf("") }
    var showCustomVaultDialog by rememberSaveable { mutableStateOf(false) }
    var customVaultPath by rememberSaveable { mutableStateOf("") }
    var showClearKeyConfirm by rememberSaveable { mutableStateOf(false) }
    var healthExpanded by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(settingsViewModel) {
        settingsViewModel.events.collect { event ->
            when (event) {
                is SettingsUiEvent.Message -> onShowMessage(event.text)
                SettingsUiEvent.ApiKeySaved -> {
                    apiKeyInput = ""
                    onShowMessage("API Key 已保存")
                }
                SettingsUiEvent.ApiKeyCleared -> {
                    apiKeyInput = ""
                    onShowMessage("API Key 已清除")
                }
            }
        }
    }

    val documentTreeLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            persistTreePermission(context, uri)
            settingsViewModel.switchVault(uri.toString())
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        AppearanceSection(
            state = state,
            onThemeModeSelected = settingsViewModel::setThemeMode,
            onDynamicColorChanged = settingsViewModel::setDynamicColorEnabled
        )

        StorageSection(
            state = state,
            healthExpanded = healthExpanded,
            onToggleHealthExpanded = { healthExpanded = !healthExpanded },
            onChooseDocumentTree = { documentTreeLauncher.launch(null) },
            onEnterCustomPath = { showCustomVaultDialog = true },
            onUseDefaultVault = {
                val defaultVault = File(context.filesDir, "vault")
                runCatching { defaultVault.mkdirs() }
                settingsViewModel.switchVault(defaultVault.absolutePath)
            },
            onRescan = settingsViewModel::rescanVault
        )

        AsrSection(
            state = state,
            apiKeyInput = apiKeyInput,
            onApiKeyInputChange = {
                apiKeyInput = it
                settingsViewModel.clearApiKeyError()
            },
            onSaveApiKey = { settingsViewModel.saveApiKey(apiKeyInput) },
            onRequestClearApiKey = { showClearKeyConfirm = true },
            onOpenApiKeyHelp = { openApiKeyHelp(context) }
        )
    }

    if (showCustomVaultDialog) {
        AlertDialog(
            onDismissRequest = { showCustomVaultDialog = false },
            title = { Text("输入 Vault 路径") },
            text = {
                OutlinedTextField(
                    value = customVaultPath,
                    onValueChange = { customVaultPath = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    placeholder = { Text("/storage/emulated/0/Documents/PataVault") }
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        settingsViewModel.switchVault(customVaultPath)
                        showCustomVaultDialog = false
                    }
                ) {
                    Text("切换")
                }
            },
            dismissButton = {
                TextButton(onClick = { showCustomVaultDialog = false }) {
                    Text("取消")
                }
            }
        )
    }

    if (showClearKeyConfirm) {
        AlertDialog(
            onDismissRequest = { showClearKeyConfirm = false },
            title = { Text("清除 API Key？") },
            text = { Text("只会删除本机保存的语音转写凭证，不影响 Vault 内容。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        settingsViewModel.clearApiKey()
                        showClearKeyConfirm = false
                    }
                ) {
                    Text("清除", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearKeyConfirm = false }) {
                    Text("取消")
                }
            }
        )
    }
}

@Composable
private fun SettingsSection(
    title: String,
    content: @Composable ColumnScope.() -> Unit
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.SemiBold
            )
            content()
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AppearanceSection(
    state: SettingsUiState,
    onThemeModeSelected: (ThemeMode) -> Unit,
    onDynamicColorChanged: (Boolean) -> Unit
) {
    SettingsSection(title = "外观") {
        Text(
            text = "主题",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            ThemeMode.entries.forEachIndexed { index, mode ->
                SegmentedButton(
                    selected = state.themeMode == mode,
                    onClick = { onThemeModeSelected(mode) },
                    shape = SegmentedButtonDefaults.itemShape(
                        index = index,
                        count = ThemeMode.entries.size
                    )
                ) {
                    Text(
                        when (mode) {
                            ThemeMode.SYSTEM -> "跟随系统"
                            ThemeMode.LIGHT -> "浅色"
                            ThemeMode.DARK -> "深色"
                        }
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            PataLogo(size = 42.dp)
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "系统动态色",
                    style = MaterialTheme.typography.bodyLarge
                )
                Text(
                    text = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        "随系统强调色变化（品牌卡片保留 Pata 标识）"
                    } else {
                        "当前系统使用 Pata 青绿"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(
                checked = state.dynamicColorEnabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S,
                enabled = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S,
                onCheckedChange = onDynamicColorChanged
            )
        }
    }
}

@Composable
private fun StorageSection(
    state: SettingsUiState,
    healthExpanded: Boolean,
    onToggleHealthExpanded: () -> Unit,
    onChooseDocumentTree: () -> Unit,
    onEnterCustomPath: () -> Unit,
    onUseDefaultVault: () -> Unit,
    onRescan: () -> Unit
) {
    SettingsSection(title = "存储") {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = Icons.Outlined.FolderOpen,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = state.vaultPath ?: "未配置 Vault",
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = if (state.vaultConfigured) "当前工作空间" else "尚未选择目录",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Surface(
                color = if (state.vaultHealthy) {
                    MaterialTheme.colorScheme.surfaceVariant
                } else {
                    MaterialTheme.colorScheme.errorContainer
                },
                shape = MaterialTheme.shapes.small
            ) {
                Text(
                    text = if (state.vaultHealthy) "正常" else "${state.healthIssueCount} 项异常",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (state.vaultHealthy) {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    } else {
                        MaterialTheme.colorScheme.onErrorContainer
                    },
                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                )
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = onChooseDocumentTree,
                enabled = !state.isSwitchingVault,
                modifier = Modifier.weight(1f)
            ) {
                Text(if (state.isSwitchingVault) "切换中…" else "选择文件夹")
            }
            OutlinedButton(
                onClick = onEnterCustomPath,
                enabled = !state.isSwitchingVault,
                modifier = Modifier.weight(1f)
            ) {
                Text("输入路径")
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = onUseDefaultVault,
                enabled = !state.isSwitchingVault,
                modifier = Modifier.weight(1f)
            ) {
                Text("默认 Vault")
            }
            OutlinedButton(
                onClick = onRescan,
                enabled = !state.isRescanning && state.vaultConfigured,
                modifier = Modifier.weight(1f)
            ) {
                Text(if (state.isRescanning) "重扫中…" else "立即重扫")
            }
        }

        if (!state.vaultHealthy) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.WarningAmber,
                            contentDescription = null,
                            tint = PataColors.SemanticWarning
                        )
                        Text(
                            text = "检测到损坏或隔离文件",
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = onToggleHealthExpanded) {
                            Icon(
                                imageVector = if (healthExpanded) {
                                    Icons.Outlined.ExpandLess
                                } else {
                                    Icons.Outlined.ExpandMore
                                },
                                contentDescription = if (healthExpanded) "收起详情" else "展开详情"
                            )
                        }
                    }
                    if (healthExpanded) {
                        Spacer(modifier = Modifier.height(8.dp))
                        state.parseErrors.forEach { errorText ->
                            Text(
                                text = errorText,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = 3.dp)
                            )
                        }
                        state.danglingRefs.forEach { ref ->
                            Text(
                                text = "${ref.sourcePath} · ${ref.reason}",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = 3.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AsrSection(
    state: SettingsUiState,
    apiKeyInput: String,
    onApiKeyInputChange: (String) -> Unit,
    onSaveApiKey: () -> Unit,
    onRequestClearApiKey: () -> Unit,
    onOpenApiKeyHelp: () -> Unit
) {
    SettingsSection(title = "语音转写") {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = Icons.Outlined.Key,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "${AsrConstants.PROVIDER_NAME} · ${AsrConstants.REGION_NAME}",
                    style = MaterialTheme.typography.bodyLarge
                )
            }
            Surface(
                color = if (state.asrApiKeyConfigured) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceVariant
                },
                shape = MaterialTheme.shapes.small
            ) {
                Text(
                    text = if (state.asrApiKeyConfigured) "已配置" else "未配置",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (state.asrApiKeyConfigured) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                )
            }
        }
        Text(
            text = AsrConstants.MODEL_NAME,
            style = MaterialTheme.typography.labelMedium,
            fontFamily = FontFamily.Monospace,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth()
        )

        val localValidationError = if (apiKeyInput.isBlank()) {
            null
        } else {
            AsrApiKeyValidator.validate(apiKeyInput)
        }
        val errorText = localValidationError ?: state.apiKeyError

        OutlinedTextField(
            value = apiKeyInput,
            onValueChange = onApiKeyInputChange,
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            placeholder = { Text("sk-…") },
            isError = errorText != null,
            supportingText = {
                errorText?.let { Text(it) }
            }
        )

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = onSaveApiKey,
                enabled = apiKeyInput.isNotBlank() && !state.isSavingApiKey,
                modifier = Modifier.weight(1f)
            ) {
                Text(if (state.isSavingApiKey) "保存中…" else "保存 Key")
            }
            if (state.asrApiKeyConfigured) {
                OutlinedButton(
                    onClick = onRequestClearApiKey,
                    enabled = !state.isClearingApiKey,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(if (state.isClearingApiKey) "清除中…" else "清除 Key")
                }
            } else {
                OutlinedButton(
                    onClick = onOpenApiKeyHelp,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("获取 API Key")
                }
            }
        }
    }
}

private fun persistTreePermission(context: Context, uri: Uri) {
    val readWriteFlags = Intent.FLAG_GRANT_READ_URI_PERMISSION or
        Intent.FLAG_GRANT_WRITE_URI_PERMISSION
    runCatching {
        context.contentResolver.takePersistableUriPermission(uri, readWriteFlags)
    }.onFailure {
        runCatching {
            context.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        }
    }
}

private fun openApiKeyHelp(context: Context) {
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(AsrConstants.API_KEY_HELP_URL))
    try {
        context.startActivity(intent)
    } catch (_: ActivityNotFoundException) {
    }
}
