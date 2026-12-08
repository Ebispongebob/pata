package com.pata.android.app

import android.content.Context
import com.pata.android.core.contract.AsrEngine
import com.pata.android.core.contract.AudioPlayer
import com.pata.android.core.contract.SettingsStore
import com.pata.android.core.contract.VaultEngine
import com.pata.android.core.engine.AndroidAudioPlayer
import com.pata.android.core.engine.AndroidSettingsStore
import com.pata.android.core.engine.DashScopeAsrEngine
import com.pata.android.core.engine.FileVaultEngine
import kotlinx.coroutines.runBlocking
import java.io.File

/**
 * 简洁手写依赖容器（不引入 Hilt/Dagger 复杂度）。
 * - 生产路径使用真实文件系统 VaultEngine、AndroidSettingsStore、DashScopeAsrEngine 与 AndroidAudioPlayer
 * - 默认 Vault 指向应用私有目录 `filesDir/pata-vault`，支持在设置页切换至用户选择的目录
 * - 保留无 Android Context 的主构造与工厂，方便纯 JVM 单元测试注入
 */
class PataContainer(
    val vaultEngine: VaultEngine,
    val settingsStore: SettingsStore,
    val asrEngine: AsrEngine,
    val audioPlayer: AudioPlayer
) {
    companion object {
        @Volatile
        private var instance: PataContainer? = null

        fun getOrCreate(appContext: Context): PataContainer {
            return instance ?: synchronized(this) {
                instance ?: createDefault(appContext).also { instance = it }
            }
        }

        private fun createDefault(appContext: Context): PataContainer {
            val appCtx = appContext.applicationContext
            val settingsStore = AndroidSettingsStore.create(appCtx)
            val vaultEngine = FileVaultEngine()
            val asrEngine = DashScopeAsrEngine(
                vaultEngine = vaultEngine,
                settingsStore = settingsStore
            )
            val audioPlayer = AndroidAudioPlayer()

            val defaultVaultDir = File(appCtx.filesDir, "pata-vault")
            val configuredPath = settingsStore.settings.value.vaultPath?.trim()?.ifEmpty { null }
            val targetVaultPath = configuredPath ?: defaultVaultDir.absolutePath

            runBlocking {
                if (configuredPath == null) {
                    settingsStore.setVaultPath(targetVaultPath)
                }
                val openResult = vaultEngine.openVault(targetVaultPath)
                if (openResult.isFailure && targetVaultPath != defaultVaultDir.absolutePath) {
                    // 若历史自定义目录不可用，回退到应用私有默认目录保证健康可启动
                    vaultEngine.openVault(defaultVaultDir.absolutePath)
                }
            }

            return PataContainer(
                vaultEngine = vaultEngine,
                settingsStore = settingsStore,
                asrEngine = asrEngine,
                audioPlayer = audioPlayer
            )
        }

        /** 供无 Android Context 的单元测试创建基于真实本地目录的容器。 */
        fun createForTesting(
            vaultDir: File,
            privateConfigDir: File,
            audioPlayer: AudioPlayer = AndroidAudioPlayer()
        ): PataContainer {
            val settingsStore = AndroidSettingsStore.createForDirectory(privateConfigDir)
            val vaultEngine = FileVaultEngine()
            val asrEngine = DashScopeAsrEngine(
                vaultEngine = vaultEngine,
                settingsStore = settingsStore
            )
            runBlocking {
                settingsStore.setVaultPath(vaultDir.absolutePath)
                vaultEngine.openVault(vaultDir.absolutePath)
            }
            return PataContainer(
                vaultEngine = vaultEngine,
                settingsStore = settingsStore,
                asrEngine = asrEngine,
                audioPlayer = audioPlayer
            )
        }
    }
}
