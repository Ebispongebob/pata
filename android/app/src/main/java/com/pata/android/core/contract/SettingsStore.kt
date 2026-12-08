package com.pata.android.core.contract

import com.pata.android.core.model.AppSettings
import com.pata.android.core.model.ThemeMode
import kotlinx.coroutines.flow.StateFlow

/**
 * 应用级偏好与本机私有 ASR 凭证存储契约（阶段 10）。
 * - 主题/强调色/Vault 路径保存在应用私有配置，与 Vault 内容解耦
 * - 阿里云百炼 API Key 仅存 Vault 外部的应用私有文件（如 context.filesDir/asr.json），
 *   绝不写入 Vault 目录、Markdown 或日志，UI 不回显完整明文 Key。
 */
interface SettingsStore {
    val settings: StateFlow<AppSettings>

    suspend fun setThemeMode(mode: ThemeMode): Result<Unit>

    /** null 或空白表示跟随系统强调色；否则为 6 位 HEX，如 "#27836B"。 */
    suspend fun setAccentColorHex(hex: String?): Result<Unit>

    suspend fun setVaultPath(path: String?): Result<Unit>

    /** 原子写入 API Key 到本机私有文件；禁止写入空白 Key，禁止记录明文到日志。 */
    suspend fun saveAsrApiKey(apiKey: String): Result<Unit>

    /** 仅限 AsrEngine 内部调用读取当前明文 Key，UI 层不得展示。 */
    suspend fun readAsrApiKeyInternal(): Result<String?>
}
