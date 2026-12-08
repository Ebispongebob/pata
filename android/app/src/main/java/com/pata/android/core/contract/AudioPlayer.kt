package com.pata.android.core.contract

import com.pata.android.core.model.AudioPlaybackState
import kotlinx.coroutines.flow.StateFlow

/**
 * 逐字稿 Note 顶部轻量音频播放器契约（阶段 11）。
 * 所有进度均以毫秒（Long）为基准，支持点击时间戳跳播与拖动松开定位。
 */
interface AudioPlayer {
    val playbackState: StateFlow<AudioPlaybackState>

    fun load(audioAbsolutePath: String)
    fun togglePlayPause()
    fun play()
    fun pause()
    fun seekTo(positionMs: Long, autoPlay: Boolean = false)
    fun release()
}
