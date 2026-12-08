package com.pata.android.app

import android.content.Context
import com.pata.android.core.contract.AsrEngine
import com.pata.android.core.contract.AudioPlayer
import com.pata.android.core.contract.FakeAsrEngine
import com.pata.android.core.contract.FakeAudioPlayer
import com.pata.android.core.contract.FakeSettingsStore
import com.pata.android.core.contract.FakeVaultEngine
import com.pata.android.core.contract.SettingsStore
import com.pata.android.core.contract.VaultEngine

/**
 * 简洁手写依赖容器（不引入 Hilt/Dagger 复杂度）。
 * 后续 `core-engine` 战线只需在此替换默认工厂，将 Fake 实现切换为真实引擎实现。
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

        private fun createDefault(@Suppress("UNUSED_PARAMETER") appContext: Context): PataContainer {
            return PataContainer(
                vaultEngine = FakeVaultEngine(seedSampleData = true),
                settingsStore = FakeSettingsStore(),
                asrEngine = FakeAsrEngine(),
                audioPlayer = FakeAudioPlayer()
            )
        }
    }
}
