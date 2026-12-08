package com.pata.android.core.contract

import com.pata.android.core.model.AsrTaskStatus
import kotlinx.coroutines.flow.StateFlow

/**
 * 本地 MP3 异步语音转写引擎契约（阶段 11）。
 * 唯一供应商：阿里云百炼；唯一地域：华北2（北京）；唯一模型：qwen-audio-3.1-asr-flash-filetrans。
 */
interface AsrEngine {
    /** 当前进程内各 Note 的转写状态映射（noteId -> AsrTaskStatus）。 */
    val taskStatuses: StateFlow<Map<String, AsrTaskStatus>>

    /**
     * 启动首次转写或重新转写。
     * - isRetranscribe == false：成功后直接安全写入 Note 只读正文
     * - isRetranscribe == true：成功后进入 PENDING_CONFIRMATION，待用户确认后替换旧稿
     */
    suspend fun startTranscription(noteId: String, isRetranscribe: Boolean = false): Result<Unit>

    /** 用户确认替换旧逐字稿正文。 */
    suspend fun confirmReplaceTranscript(noteId: String): Result<Unit>

    /** 用户取消替换，保留原逐字稿正文。 */
    suspend fun dismissPendingReplacement(noteId: String)

    /** 取消正在执行的本地轮询等待（不删除 Note 与原 MP3）。 */
    suspend fun cancelTranscription(noteId: String)
}
