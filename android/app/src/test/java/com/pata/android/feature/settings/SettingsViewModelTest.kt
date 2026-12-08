package com.pata.android.feature.settings

import com.pata.android.core.contract.FakeVaultEngine
import com.pata.android.core.contract.SettingsStore
import com.pata.android.core.contract.VaultEngine
import com.pata.android.core.model.AppSettings
import com.pata.android.core.model.DanglingRef
import com.pata.android.core.model.EntityType
import com.pata.android.core.model.ThemeMode
import com.pata.android.core.model.VaultHealth
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModelTest {

    @Test
    fun themeModeTriStateIsAppliedAndPersisted() = runTest {
        val store = InMemorySettingsStore()
        val viewModel = createViewModel(store = store, dispatcher = StandardTestDispatcher(testScheduler))
        runCurrent()

        viewModel.setThemeMode(ThemeMode.DARK)
        runCurrent()
        assertEquals(ThemeMode.DARK, store.settings.value.themeMode)
        assertEquals(ThemeMode.DARK, viewModel.uiState.value.themeMode)

        viewModel.setThemeMode(ThemeMode.LIGHT)
        runCurrent()
        assertEquals(ThemeMode.LIGHT, store.settings.value.themeMode)

        viewModel.setThemeMode(ThemeMode.SYSTEM)
        runCurrent()
        assertEquals(ThemeMode.SYSTEM, store.settings.value.themeMode)
    }

    @Test
    fun dynamicColorSwitchUsesSystemAccentOrPataTealFallback() = runTest {
        val store = InMemorySettingsStore()
        val viewModel = createViewModel(store = store, dispatcher = StandardTestDispatcher(testScheduler))
        runCurrent()
        assertTrue(viewModel.uiState.value.dynamicColorEnabled)

        viewModel.setDynamicColorEnabled(false)
        runCurrent()
        assertEquals("#27836B", store.settings.value.accentColorHex)
        assertFalse(viewModel.uiState.value.dynamicColorEnabled)

        viewModel.setDynamicColorEnabled(true)
        runCurrent()
        assertNull(store.settings.value.accentColorHex)
        assertTrue(viewModel.uiState.value.dynamicColorEnabled)
    }

    @Test
    fun vaultSwitchPersistsPathAndRescanReportsHealthDetails() = runTest {
        val store = InMemorySettingsStore()
        val engine = ControllableVaultEngine()
        val viewModel = createViewModel(store = store, vaultEngine = engine, dispatcher = StandardTestDispatcher(testScheduler))
        runCurrent()

        viewModel.switchVault("/tmp/pata-vault")
        runCurrent()

        assertEquals(listOf("/tmp/pata-vault"), engine.openedPaths)
        assertEquals("/tmp/pata-vault", store.settings.value.vaultPath)
        assertEquals("/tmp/pata-vault", viewModel.uiState.value.vaultPath)

        engine.emitHealth(
            VaultHealth(
                vaultPath = "/tmp/pata-vault",
                isConfigured = true,
                parseErrors = listOf("notes/broken.md · YAML frontmatter 非法"),
                danglingRefs = listOf(
                    DanglingRef(
                        sourceType = EntityType.TASK,
                        sourceId = "t-1",
                        sourcePath = "tasks/t-1.md",
                        targetType = EntityType.NOTE,
                        targetId = "n-missing",
                        reason = "引用的笔记不存在"
                    )
                )
            )
        )
        runCurrent()

        assertEquals(2, viewModel.uiState.value.healthIssueCount)
        assertTrue(viewModel.uiState.value.parseErrors.first().contains("notes/broken.md"))
        assertTrue(viewModel.uiState.value.danglingRefs.first().reason.contains("不存在"))

        viewModel.rescanVault()
        runCurrent()
        assertEquals(1, engine.rescanCount)
    }

    @Test
    fun apiKeyValidationSaveAndClearNeverExposePlaintextInUiState() = runTest {
        val store = InMemorySettingsStore()
        val viewModel = createViewModel(store = store, dispatcher = StandardTestDispatcher(testScheduler))
        runCurrent()
        val secret = "sk-secret-123456"

        viewModel.saveApiKey("")
        runCurrent()
        assertEquals("API Key 不能为空", viewModel.uiState.value.apiKeyError)
        assertFalse(store.settings.value.asrApiKeyConfigured)

        viewModel.saveApiKey("not-a-key")
        runCurrent()
        assertTrue(viewModel.uiState.value.apiKeyError.orEmpty().contains("sk-"))

        viewModel.saveApiKey(secret)
        runCurrent()
        assertTrue(store.settings.value.asrApiKeyConfigured)
        assertTrue(viewModel.uiState.value.asrApiKeyConfigured)
        assertNull(viewModel.uiState.value.apiKeyError)
        assertFalse(viewModel.uiState.value.toString().contains(secret))

        viewModel.clearApiKey()
        runCurrent()
        assertNull(store.readAsrApiKeyInternal().getOrThrow())
        assertFalse(store.settings.value.asrApiKeyConfigured)
        assertFalse(viewModel.uiState.value.asrApiKeyConfigured)
        assertFalse(viewModel.uiState.value.toString().contains(secret))
    }

    @Test
    fun apiKeyValidatorRejectsWhitespaceAndIncompleteKeys() {
        assertEquals("API Key 不能为空", AsrApiKeyValidator.validate("   "))
        assertEquals("API Key 不能包含空白字符", AsrApiKeyValidator.validate("sk-abc def"))
        assertEquals("API Key 应以 sk- 开头", AsrApiKeyValidator.validate("key-abcdef"))
        assertEquals("API Key 格式不完整", AsrApiKeyValidator.validate("sk-a"))
        assertNull(AsrApiKeyValidator.validate("sk-valid-key"))
    }

    private fun createViewModel(
        store: InMemorySettingsStore,
        vaultEngine: VaultEngine = ControllableVaultEngine(),
        dispatcher: kotlinx.coroutines.CoroutineDispatcher
    ): SettingsViewModel {
        return SettingsViewModel(
            settingsStore = store,
            vaultEngine = vaultEngine,
            asrApiKeyClearer = store,
            dispatcher = dispatcher
        )
    }
}

private class InMemorySettingsStore : SettingsStore, AsrApiKeyClearer {
    private val _settings = MutableStateFlow(AppSettings())
    override val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    private var apiKey: String? = null

    override suspend fun setThemeMode(mode: ThemeMode): Result<Unit> {
        _settings.value = _settings.value.copy(themeMode = mode)
        return Result.success(Unit)
    }

    override suspend fun setAccentColorHex(hex: String?): Result<Unit> {
        _settings.value = _settings.value.copy(accentColorHex = hex?.trim()?.ifEmpty { null })
        return Result.success(Unit)
    }

    override suspend fun setVaultPath(path: String?): Result<Unit> {
        _settings.value = _settings.value.copy(vaultPath = path?.trim()?.ifEmpty { null })
        return Result.success(Unit)
    }

    override suspend fun saveAsrApiKey(apiKey: String): Result<Unit> {
        val trimmed = apiKey.trim()
        if (trimmed.isEmpty()) return Result.failure(IllegalArgumentException("API Key 不能为空"))
        this.apiKey = trimmed
        _settings.value = _settings.value.copy(asrApiKeyConfigured = true)
        return Result.success(Unit)
    }

    override suspend fun readAsrApiKeyInternal(): Result<String?> = Result.success(apiKey)

    override suspend fun clearAsrApiKey(): Result<Unit> {
        apiKey = null
        _settings.value = _settings.value.copy(asrApiKeyConfigured = false)
        return Result.success(Unit)
    }
}

private class ControllableVaultEngine(
    delegate: VaultEngine = FakeVaultEngine(seedSampleData = false)
) : VaultEngine by delegate {
    private val _health = MutableStateFlow(
        VaultHealth(vaultPath = null, isConfigured = false)
    )
    override val health: StateFlow<VaultHealth> = _health.asStateFlow()

    val openedPaths = mutableListOf<String>()
    var rescanCount = 0
        private set

    override suspend fun openVault(vaultPath: String): Result<VaultHealth> {
        openedPaths.add(vaultPath)
        val health = VaultHealth(vaultPath = vaultPath, isConfigured = true)
        _health.value = health
        return Result.success(health)
    }

    override suspend fun rescan(): Result<VaultHealth> {
        rescanCount += 1
        return Result.success(_health.value)
    }

    fun emitHealth(health: VaultHealth) {
        _health.value = health
    }
}
