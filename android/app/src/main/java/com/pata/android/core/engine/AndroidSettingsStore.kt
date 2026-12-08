package com.pata.android.core.engine

import android.content.Context
import android.content.SharedPreferences
import com.pata.android.core.contract.SettingsStore
import com.pata.android.core.model.AppSettings
import com.pata.android.core.model.ThemeMode
import com.pata.android.core.model.VaultException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 真实 SettingsStore 实现：
 * - 主题三态、强调色/动态色偏好、Vault 目录路径与上次搜索关键词保存在应用私有持久化
 * - 阿里云百炼 API Key 独立保存在 `filesDir/asr.json`（权限 0600、同目录临时文件 + fsync + 原子替换）
 * - 绝不将明文 Key 写入 Vault、Markdown 或日志
 */
class AndroidSettingsStore private constructor(
    private val prefsBackend: PrefsBackend,
    val asrCredentialFile: File
) : SettingsStore {

    internal interface PrefsBackend {
        fun getString(key: String): String?
        fun putString(key: String, value: String?)
    }

    private class SharedPrefsBackend(private val prefs: SharedPreferences) : PrefsBackend {
        override fun getString(key: String): String? = prefs.getString(key, null)
        override fun putString(key: String, value: String?) {
            prefs.edit().apply {
                if (value == null) remove(key) else putString(key, value)
            }.apply()
        }
    }

    private class FilePrefsBackend(private val file: File) : PrefsBackend {
        private val lock = Any()
        private val data = linkedMapOf<String, String>()

        init {
            if (file.exists()) {
                try {
                    val map = JsonUtil.parseObject(file.readText(Charsets.UTF_8))
                    for ((k, v) in map) {
                        if (v != null) data[k] = v.toString()
                    }
                } catch (_: Exception) {
                    // 损坏偏好文件时回退为空默认值
                }
            }
        }

        override fun getString(key: String): String? = synchronized(lock) { data[key] }

        override fun putString(key: String, value: String?) {
            synchronized(lock) {
                if (value == null) {
                    data.remove(key)
                } else {
                    data[key] = value
                }
                val json = JsonUtil.toJson(data, pretty = true) + "\n"
                FileSafety.safeWrite(
                    targetFile = file,
                    bytes = json.toByteArray(Charsets.UTF_8),
                    baseline = if (file.exists()) FileSafety.readBaseline(file).first else null
                )
            }
        }
    }

    companion object {
        private const val PREFS_NAME = "pata_app_settings"
        private const val KEY_THEME_MODE = "theme_mode"
        private const val KEY_ACCENT_COLOR = "accent_color_hex"
        private const val KEY_VAULT_PATH = "vault_path"
        private const val KEY_LAST_SEARCH_QUERY = "last_search_query"

        private val hexColorRegex = Regex("^#[0-9A-Fa-f]{6}$")

        fun create(context: Context): AndroidSettingsStore {
            val appCtx = context.applicationContext
            val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val asrFile = File(appCtx.filesDir, "asr.json")
            return AndroidSettingsStore(SharedPrefsBackend(prefs), asrFile)
        }

        /** 供纯 JVM 单元测试与无 Android Context 场景使用。 */
        fun createForDirectory(privateDir: File): AndroidSettingsStore {
            privateDir.mkdirs()
            val prefsFile = File(privateDir, "settings.json")
            val asrFile = File(privateDir, "asr.json")
            return AndroidSettingsStore(FilePrefsBackend(prefsFile), asrFile)
        }
    }

    private val mutex = Mutex()

    private val _settings = MutableStateFlow(loadInitialSettings())
    override val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    private fun loadInitialSettings(): AppSettings {
        val theme = ThemeMode.fromRaw(prefsBackend.getString(KEY_THEME_MODE))
        val accent = prefsBackend.getString(KEY_ACCENT_COLOR)?.trim()?.ifEmpty { null }
        val vaultPath = prefsBackend.getString(KEY_VAULT_PATH)?.trim()?.ifEmpty { null }
        val hasKey = runCatching { readAsrApiKeySync() != null }.getOrDefault(false)
        return AppSettings(
            themeMode = theme,
            accentColorHex = accent,
            vaultPath = vaultPath,
            asrApiKeyConfigured = hasKey
        )
    }

    override suspend fun setThemeMode(mode: ThemeMode): Result<Unit> = withContext(Dispatchers.IO) {
        mutex.withLock {
            runCatching {
                prefsBackend.putString(KEY_THEME_MODE, mode.rawValue)
                _settings.value = _settings.value.copy(themeMode = mode)
            }
        }
    }

    override suspend fun setAccentColorHex(hex: String?): Result<Unit> = withContext(Dispatchers.IO) {
        mutex.withLock {
            runCatching {
                val normalized = hex?.trim()?.ifEmpty { null }
                if (normalized != null && !hexColorRegex.matches(normalized)) {
                    throw VaultException.ValidationError("accentColorHex", "强调色必须为 6 位 HEX（如 #27836B）")
                }
                prefsBackend.putString(KEY_ACCENT_COLOR, normalized)
                _settings.value = _settings.value.copy(accentColorHex = normalized)
            }
        }
    }

    override suspend fun setVaultPath(path: String?): Result<Unit> = withContext(Dispatchers.IO) {
        mutex.withLock {
            runCatching {
                val normalized = path?.trim()?.ifEmpty { null }
                prefsBackend.putString(KEY_VAULT_PATH, normalized)
                _settings.value = _settings.value.copy(vaultPath = normalized)
            }
        }
    }

    fun getLastSearchQuery(): String = prefsBackend.getString(KEY_LAST_SEARCH_QUERY).orEmpty()

    suspend fun setLastSearchQuery(query: String): Result<Unit> = withContext(Dispatchers.IO) {
        mutex.withLock {
            runCatching {
                prefsBackend.putString(KEY_LAST_SEARCH_QUERY, query)
            }
        }
    }

    override suspend fun saveAsrApiKey(apiKey: String): Result<Unit> = withContext(Dispatchers.IO) {
        mutex.withLock {
            runCatching {
                val trimmed = apiKey.trim()
                if (trimmed.isEmpty()) {
                    throw VaultException.ValidationError("apiKey", "API Key 不能为空")
                }
                val json = JsonUtil.toJson(mapOf("apiKey" to trimmed)) + "\n"
                val baseline = if (asrCredentialFile.exists()) {
                    FileSafety.readBaseline(asrCredentialFile).first
                } else {
                    null
                }
                FileSafety.safeWrite(
                    targetFile = asrCredentialFile,
                    bytes = json.toByteArray(Charsets.UTF_8),
                    baseline = baseline,
                    posixMode0600 = true
                )
                _settings.value = _settings.value.copy(asrApiKeyConfigured = true)
            }
        }
    }

    suspend fun clearAsrApiKey(): Result<Unit> = withContext(Dispatchers.IO) {
        mutex.withLock {
            runCatching {
                FileSafety.withFileLock(asrCredentialFile) {
                    if (asrCredentialFile.exists() && !asrCredentialFile.delete()) {
                        throw java.io.IOException("无法清除本机 ASR 密钥文件")
                    }
                }
                _settings.value = _settings.value.copy(asrApiKeyConfigured = false)
            }
        }
    }

    override suspend fun readAsrApiKeyInternal(): Result<String?> = withContext(Dispatchers.IO) {
        mutex.withLock {
            runCatching {
                readAsrApiKeySync()
            }
        }
    }

    private fun readAsrApiKeySync(): String? {
        if (!asrCredentialFile.exists()) return null
        val content = FileSafety.withFileLock(asrCredentialFile) {
            asrCredentialFile.readText(Charsets.UTF_8)
        }
        val map = try {
            JsonUtil.parseObject(content)
        } catch (_: Exception) {
            throw VaultException.ValidationError("apiKey", "ASR 密钥文件格式无效，请在设置中重新保存 API Key")
        }
        val key = (map["apiKey"] as? String)?.trim()
        return key?.ifEmpty { null }
    }
}
