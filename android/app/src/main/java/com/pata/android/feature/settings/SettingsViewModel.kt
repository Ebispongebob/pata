package com.pata.android.feature.settings

import android.content.Context
import androidx.lifecycle.ViewModel
import com.pata.android.core.contract.SettingsStore
import com.pata.android.core.contract.VaultEngine
import com.pata.android.core.model.DanglingRef
import com.pata.android.core.model.ThemeMode
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

interface AsrApiKeyClearer {
    suspend fun clearAsrApiKey(): Result<Unit>
}

class FileBackedAsrApiKeyClearer(context: Context) : AsrApiKeyClearer {
    private val appContext = context.applicationContext

    override suspend fun clearAsrApiKey(): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val keyFile = File(appContext.filesDir, ASR_FILE_NAME)
            if (keyFile.exists() && !keyFile.delete()) {
                throw IOException("无法删除本机密钥文件")
            }
        }
    }

    private companion object {
        const val ASR_FILE_NAME = "asr.json"
    }
}

object AsrApiKeyValidator {
    fun normalize(input: String): String = input.trim()

    fun validate(input: String): String? {
        val normalized = normalize(input)
        return when {
            normalized.isEmpty() -> "API Key 不能为空"
            normalized.any { it.isWhitespace() } -> "API Key 不能包含空白字符"
            !normalized.startsWith("sk-") -> "API Key 应以 sk- 开头"
            normalized.length < 8 -> "API Key 格式不完整"
            else -> null
        }
    }
}

data class SettingsUiState(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val dynamicColorEnabled: Boolean = true,
    val vaultPath: String? = null,
    val vaultConfigured: Boolean = false,
    val parseErrors: List<String> = emptyList(),
    val danglingRefs: List<DanglingRef> = emptyList(),
    val isSwitchingVault: Boolean = false,
    val isRescanning: Boolean = false,
    val asrApiKeyConfigured: Boolean = false,
    val isSavingApiKey: Boolean = false,
    val isClearingApiKey: Boolean = false,
    val apiKeyError: String? = null
) {
    val healthIssueCount: Int get() = parseErrors.size + danglingRefs.size
    val vaultHealthy: Boolean get() = healthIssueCount == 0
}

sealed interface SettingsUiEvent {
    data class Message(val text: String) : SettingsUiEvent
    data object ApiKeySaved : SettingsUiEvent
    data object ApiKeyCleared : SettingsUiEvent
}

private data class SettingsOperationState(
    val isSwitchingVault: Boolean = false,
    val isRescanning: Boolean = false,
    val isSavingApiKey: Boolean = false,
    val isClearingApiKey: Boolean = false,
    val apiKeyError: String? = null
)

class SettingsViewModel(
    private val settingsStore: SettingsStore,
    private val vaultEngine: VaultEngine,
    private val asrApiKeyClearer: AsrApiKeyClearer? = null,
    dispatcher: CoroutineDispatcher = Dispatchers.Default
) : ViewModel() {
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)

    private val operationState = MutableStateFlow(SettingsOperationState())
    private val asrConfiguredOverride = MutableStateFlow<Boolean?>(null)

    private val _uiState = MutableStateFlow(SettingsUiState())
    val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()

    private val _events = MutableSharedFlow<SettingsUiEvent>(extraBufferCapacity = 8)
    val events: SharedFlow<SettingsUiEvent> = _events.asSharedFlow()

    init {
        scope.launch {
            settingsStore.settings.collect { settings ->
                val overrideValue = asrConfiguredOverride.value
                if (overrideValue != null && settings.asrApiKeyConfigured == overrideValue) {
                    asrConfiguredOverride.value = null
                }
            }
        }
        scope.launch {
            combine(
                settingsStore.settings,
                vaultEngine.health,
                operationState,
                asrConfiguredOverride
            ) { settings, health, operation, asrOverride ->
                SettingsUiState(
                    themeMode = settings.themeMode,
                    dynamicColorEnabled = settings.accentColorHex.isNullOrBlank(),
                    vaultPath = health.vaultPath ?: settings.vaultPath,
                    vaultConfigured = health.isConfigured || !settings.vaultPath.isNullOrBlank(),
                    parseErrors = health.parseErrors,
                    danglingRefs = health.danglingRefs,
                    isSwitchingVault = operation.isSwitchingVault,
                    isRescanning = operation.isRescanning,
                    asrApiKeyConfigured = asrOverride ?: settings.asrApiKeyConfigured,
                    isSavingApiKey = operation.isSavingApiKey,
                    isClearingApiKey = operation.isClearingApiKey,
                    apiKeyError = operation.apiKeyError
                )
            }.collect { state ->
                _uiState.value = state
            }
        }
    }

    fun setThemeMode(mode: ThemeMode) {
        scope.launch {
            settingsStore.setThemeMode(mode)
                .onFailure {
                    emitMessage("主题设置保存失败，请重试")
                }
        }
    }

    fun setDynamicColorEnabled(enabled: Boolean) {
        scope.launch {
            val accentHex = if (enabled) null else PATA_TEAL_ACCENT_HEX
            settingsStore.setAccentColorHex(accentHex)
                .onFailure {
                    emitMessage("强调色设置保存失败，请重试")
                }
        }
    }

    fun switchVault(rawPath: String) {
        val path = rawPath.trim()
        if (path.isEmpty()) {
            operationState.update { it.copy(apiKeyError = null) }
            scope.launch { emitMessage("Vault 路径不能为空") }
            return
        }
        scope.launch {
            operationState.update { it.copy(isSwitchingVault = true) }
            val openResult = vaultEngine.openVault(path)
            if (openResult.isSuccess) {
                val saveResult = settingsStore.setVaultPath(path)
                if (saveResult.isSuccess) {
                    emitMessage("Vault 已切换")
                } else {
                    emitMessage("Vault 已打开，但路径保存失败")
                }
            } else {
                val reason = openResult.exceptionOrNull()?.message?.takeIf { it.isNotBlank() }
                emitMessage(reason?.let { "Vault 切换失败：$it" } ?: "Vault 切换失败，请检查路径")
            }
            operationState.update { it.copy(isSwitchingVault = false) }
        }
    }

    fun rescanVault() {
        scope.launch {
            operationState.update { it.copy(isRescanning = true) }
            val result = vaultEngine.rescan()
            if (result.isSuccess) {
                emitMessage("Vault 已重新扫描")
            } else {
                val reason = result.exceptionOrNull()?.message?.takeIf { it.isNotBlank() }
                emitMessage(reason?.let { "重扫失败：$it" } ?: "Vault 重扫失败，请重试")
            }
            operationState.update { it.copy(isRescanning = false) }
        }
    }

    fun clearApiKeyError() {
        operationState.update { it.copy(apiKeyError = null) }
    }

    fun saveApiKey(input: String) {
        val normalized = AsrApiKeyValidator.normalize(input)
        val validationError = AsrApiKeyValidator.validate(normalized)
        if (validationError != null) {
            operationState.update { it.copy(apiKeyError = validationError) }
            return
        }

        scope.launch {
            operationState.update { it.copy(isSavingApiKey = true, apiKeyError = null) }
            val result = settingsStore.saveAsrApiKey(normalized)
            if (result.isSuccess) {
                asrConfiguredOverride.value = true
                _events.emit(SettingsUiEvent.ApiKeySaved)
            } else {
                operationState.update { it.copy(apiKeyError = "API Key 保存失败，请重试") }
                emitMessage("API Key 保存失败，旧配置未改变")
            }
            operationState.update { it.copy(isSavingApiKey = false) }
        }
    }

    fun clearApiKey() {
        val clearer = asrApiKeyClearer
        if (clearer == null) {
            operationState.update { it.copy(apiKeyError = "当前密钥存储暂不支持清除") }
            return
        }
        scope.launch {
            operationState.update { it.copy(isClearingApiKey = true, apiKeyError = null) }
            val result = clearer.clearAsrApiKey()
            if (result.isSuccess) {
                asrConfiguredOverride.value = false
                _events.emit(SettingsUiEvent.ApiKeyCleared)
            } else {
                operationState.update { it.copy(apiKeyError = "API Key 清除失败，请重试") }
                emitMessage("API Key 清除失败，旧配置未改变")
            }
            operationState.update { it.copy(isClearingApiKey = false) }
        }
    }

    private suspend fun emitMessage(message: String) {
        _events.emit(SettingsUiEvent.Message(message))
    }

    override fun onCleared() {
        scope.cancel()
        super.onCleared()
    }

    private companion object {
        const val PATA_TEAL_ACCENT_HEX = "#27836B"
    }
}
