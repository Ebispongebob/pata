package com.pata.android.core.engine

import android.media.AudioAttributes
import android.media.MediaPlayer
import com.pata.android.core.contract.AudioPlayer
import com.pata.android.core.model.AudioPlaybackState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File

/**
 * 基于 Android 原生 MediaPlayer 的轻量逐字稿音频播放器（阶段 11）。
 * 支持 MP3 加载、播放/暂停、毫秒级 seekTo、进度流更新与资源释放。
 */
class AndroidAudioPlayer : AudioPlayer {
    private val _playbackState = MutableStateFlow(AudioPlaybackState())
    override val playbackState: StateFlow<AudioPlaybackState> = _playbackState.asStateFlow()

    private val lock = Any()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var mediaPlayer: MediaPlayer? = null
    private var progressJob: Job? = null
    private var isPrepared: Boolean = false

    override fun load(audioAbsolutePath: String) {
        synchronized(lock) {
            stopProgressTickerLocked()
            releasePlayerLocked()

            val file = File(audioAbsolutePath)
            if (!file.exists() || !file.isFile) {
                _playbackState.value = AudioPlaybackState(
                    audioPath = audioAbsolutePath,
                    isPlaying = false,
                    positionMs = 0L,
                    durationMs = 0L,
                    error = "音频文件不存在：${file.name}"
                )
                return
            }

            try {
                val player = MediaPlayer().apply {
                    setAudioAttributes(
                        AudioAttributes.Builder()
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .build()
                    )
                    setDataSource(file.absolutePath)
                    setOnCompletionListener {
                        synchronized(lock) {
                            stopProgressTickerLocked()
                            val current = _playbackState.value
                            _playbackState.value = current.copy(
                                isPlaying = false,
                                positionMs = current.durationMs
                            )
                        }
                    }
                    setOnErrorListener { _, what, extra ->
                        synchronized(lock) {
                            stopProgressTickerLocked()
                            isPrepared = false
                            _playbackState.value = _playbackState.value.copy(
                                isPlaying = false,
                                error = "音频播放异常 (code=$what/$extra)"
                            )
                        }
                        true
                    }
                    prepare()
                }
                mediaPlayer = player
                isPrepared = true
                _playbackState.value = AudioPlaybackState(
                    audioPath = audioAbsolutePath,
                    isPlaying = false,
                    positionMs = 0L,
                    durationMs = player.duration.toLong().coerceAtLeast(0L),
                    error = null
                )
            } catch (e: Exception) {
                releasePlayerLocked()
                _playbackState.value = AudioPlaybackState(
                    audioPath = audioAbsolutePath,
                    isPlaying = false,
                    positionMs = 0L,
                    durationMs = 0L,
                    error = "无法加载音频文件：${e.message ?: "未知错误"}"
                )
            }
        }
    }

    override fun togglePlayPause() {
        val playing = synchronized(lock) { _playbackState.value.isPlaying }
        if (playing) pause() else play()
    }

    override fun play() {
        synchronized(lock) {
            val player = mediaPlayer
            if (player == null || !isPrepared) return
            try {
                if (!player.isPlaying) {
                    player.start()
                }
                _playbackState.value = _playbackState.value.copy(
                    isPlaying = true,
                    error = null
                )
                startProgressTickerLocked()
            } catch (e: Exception) {
                _playbackState.value = _playbackState.value.copy(
                    isPlaying = false,
                    error = "播放失败：${e.message ?: "未知错误"}"
                )
            }
        }
    }

    override fun pause() {
        synchronized(lock) {
            val player = mediaPlayer
            stopProgressTickerLocked()
            if (player != null && isPrepared) {
                try {
                    if (player.isPlaying) {
                        player.pause()
                    }
                    _playbackState.value = _playbackState.value.copy(
                        isPlaying = false,
                        positionMs = player.currentPosition.toLong().coerceAtLeast(0L)
                    )
                } catch (_: Exception) {
                    _playbackState.value = _playbackState.value.copy(isPlaying = false)
                }
            } else {
                _playbackState.value = _playbackState.value.copy(isPlaying = false)
            }
        }
    }

    override fun seekTo(positionMs: Long, autoPlay: Boolean) {
        synchronized(lock) {
            val player = mediaPlayer
            if (player == null || !isPrepared) return
            val duration = _playbackState.value.durationMs
            val clamped = if (duration > 0L) {
                positionMs.coerceIn(0L, duration)
            } else {
                positionMs.coerceAtLeast(0L)
            }
            try {
                player.seekTo(clamped.toInt())
                _playbackState.value = _playbackState.value.copy(
                    positionMs = clamped,
                    error = null
                )
                if (autoPlay && !player.isPlaying) {
                    player.start()
                    _playbackState.value = _playbackState.value.copy(isPlaying = true)
                    startProgressTickerLocked()
                }
            } catch (e: Exception) {
                _playbackState.value = _playbackState.value.copy(
                    error = "定位播放进度失败：${e.message ?: "未知错误"}"
                )
            }
        }
    }

    override fun release() {
        synchronized(lock) {
            stopProgressTickerLocked()
            releasePlayerLocked()
            _playbackState.value = AudioPlaybackState()
        }
    }

    private fun startProgressTickerLocked() {
        progressJob?.cancel()
        progressJob = scope.launch {
            while (isActive) {
                delay(100L)
                synchronized(lock) {
                    val player = mediaPlayer
                    if (player == null || !isPrepared || !player.isPlaying) {
                        return@launch
                    }
                    val pos = runCatching { player.currentPosition.toLong() }.getOrDefault(0L)
                    _playbackState.value = _playbackState.value.copy(
                        positionMs = pos.coerceAtLeast(0L)
                    )
                }
            }
        }
    }

    private fun stopProgressTickerLocked() {
        progressJob?.cancel()
        progressJob = null
    }

    private fun releasePlayerLocked() {
        isPrepared = false
        val player = mediaPlayer
        mediaPlayer = null
        if (player != null) {
            runCatching {
                if (player.isPlaying) player.stop()
            }
            runCatching { player.reset() }
            runCatching { player.release() }
        }
    }
}
