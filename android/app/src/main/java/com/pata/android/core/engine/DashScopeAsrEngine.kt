package com.pata.android.core.engine

import com.pata.android.core.contract.AsrEngine
import com.pata.android.core.contract.SettingsStore
import com.pata.android.core.contract.VaultEngine
import com.pata.android.core.model.AsrConstants
import com.pata.android.core.model.AsrFormatter
import com.pata.android.core.model.AsrSentence
import com.pata.android.core.model.AsrTaskState
import com.pata.android.core.model.AsrTaskStatus
import com.pata.android.core.model.EntityType
import com.pata.android.core.model.VaultException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.IOException
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * 阿里云百炼 DashScope 异步语音转写引擎（阶段 10 / 11）。
 * - 固定北京地域：https://dashscope.aliyuncs.com
 * - 固定模型：qwen-audio-3.1-asr-flash-filetrans
 * - 完整实现：获取临时 OSS 上传策略 -> 上传 MP3 -> 提交异步转写任务 -> 轮询状态 -> 下载解析毫秒时间戳与说话人 -> 生成标准逐字稿 Markdown
 */
class DashScopeAsrEngine(
    private val vaultEngine: VaultEngine,
    private val settingsStore: SettingsStore,
    private val httpClient: OkHttpClient = defaultHttpClient(),
    private val baseUrl: String = AsrConstants.BASE_URL,
    private val model: String = AsrConstants.MODEL_NAME,
    private val pollIntervalMs: Long = 2_000L,
    private val maxPollAttempts: Int = 180,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
) : AsrEngine {

    private data class UploadPolicy(
        val policy: String,
        val signature: String,
        val uploadDir: String,
        val uploadHost: String,
        val ossAccessKeyId: String,
        val xOssObjectAcl: String,
        val xOssForbidOverwrite: String
    )

    private data class PollResult(
        val status: String,
        val transcriptionUrl: String?,
        val errorMessage: String?
    )

    private val _taskStatuses = MutableStateFlow<Map<String, AsrTaskStatus>>(emptyMap())
    override val taskStatuses: StateFlow<Map<String, AsrTaskStatus>> = _taskStatuses.asStateFlow()

    private val activeJobs = ConcurrentHashMap<String, Job>()

    override suspend fun startTranscription(noteId: String, isRetranscribe: Boolean): Result<Unit> {
        val apiKey = settingsStore.readAsrApiKeyInternal().getOrElse { err ->
            val msg = err.message ?: "读取本机 API Key 失败，请在设置中重新配置"
            updateStatus(noteId, AsrTaskState.FAILED, "转写失败", error = msg)
            return Result.failure(IllegalStateException(msg))
        }
        if (apiKey.isNullOrBlank()) {
            val msg = "尚未配置阿里云百炼 API Key，请先前往设置页配置"
            updateStatus(noteId, AsrTaskState.FAILED, "未配置 API Key", error = msg)
            return Result.failure(VaultException.ValidationError("apiKey", msg))
        }

        val note = vaultEngine.getNote(noteId)
            ?: return Result.failure(VaultException.EntityNotFound(EntityType.NOTE, noteId))
        val audioRelPath = note.audioFile?.trim().orEmpty()
        if (audioRelPath.isEmpty()) {
            val msg = "当前笔记未关联有效的音频文件"
            updateStatus(noteId, AsrTaskState.FAILED, "缺少音频文件", error = msg)
            return Result.failure(VaultException.ValidationError("audio_file", msg))
        }

        val audioFile = resolveAudioFile(audioRelPath).getOrElse { err ->
            val msg = err.message ?: "无法定位音频文件"
            updateStatus(noteId, AsrTaskState.FAILED, "音频路径无效", error = msg)
            return Result.failure(err)
        }
        if (!audioFile.exists() || !audioFile.isFile) {
            val msg = "音频文件不存在：${audioFile.name}"
            updateStatus(noteId, AsrTaskState.FAILED, "音频文件不存在", error = msg)
            return Result.failure(IOException(msg))
        }

        activeJobs.remove(noteId)?.cancel()

        val job = scope.launch {
            runTranscriptionPipeline(
                noteId = noteId,
                audioFile = audioFile,
                apiKey = apiKey,
                isRetranscribe = isRetranscribe
            )
        }
        activeJobs[noteId] = job
        return Result.success(Unit)
    }

    override suspend fun confirmReplaceTranscript(noteId: String): Result<Unit> {
        val pending = _taskStatuses.value[noteId]
        val candidate = pending?.candidateTranscript
        if (pending == null || pending.state != AsrTaskState.PENDING_CONFIRMATION || candidate == null) {
            return Result.failure(VaultException.ValidationError("transcript", "没有待确认替换的逐字稿结果"))
        }
        updateStatus(noteId, AsrTaskState.WRITING, "正在写入新逐字稿…")
        return vaultEngine.writeTranscriptBody(noteId, candidate).map {
            updateStatus(noteId, AsrTaskState.COMPLETED, "已替换逐字稿正文")
        }.onFailure { err ->
            updateStatus(
                noteId,
                AsrTaskState.FAILED,
                "写入逐字稿失败",
                error = err.message ?: "写入文件失败，请重试"
            )
        }
    }

    override suspend fun dismissPendingReplacement(noteId: String) {
        _taskStatuses.update { it - noteId }
    }

    override suspend fun cancelTranscription(noteId: String) {
        activeJobs.remove(noteId)?.cancel()
        _taskStatuses.update { it - noteId }
    }

    private suspend fun runTranscriptionPipeline(
        noteId: String,
        audioFile: File,
        apiKey: String,
        isRetranscribe: Boolean
    ) {
        try {
            updateStatus(noteId, AsrTaskState.UPLOADING, "正在获取临时上传凭证…")
            val policy = getUploadPolicy(apiKey)

            updateStatus(noteId, AsrTaskState.UPLOADING, "正在上传音频至临时存储…")
            val ossUrl = uploadToOss(policy, audioFile)

            updateStatus(noteId, AsrTaskState.TRANSCRIBING, "正在提交阿里云百炼转写任务…")
            val taskId = submitTask(ossUrl, apiKey)

            var transcriptionUrl: String? = null
            for (attempt in 1..maxPollAttempts) {
                updateStatus(noteId, AsrTaskState.TRANSCRIBING, "正在云端转写（第 $attempt 次查询）…")
                val poll = pollTaskStatus(taskId, apiKey)
                when (poll.status.uppercase()) {
                    "SUCCEEDED" -> {
                        transcriptionUrl = poll.transcriptionUrl
                        break
                    }
                    "FAILED", "CANCELED", "UNKNOWN" -> {
                        val reason = poll.errorMessage?.ifBlank { null } ?: "云端转写任务失败（${poll.status}）"
                        throw IOException(reason)
                    }
                    else -> {
                        delay(pollIntervalMs)
                    }
                }
            }

            val resultUrl = transcriptionUrl
                ?: throw IOException("转写超时或未返回结果链接，请稍后重试")

            updateStatus(noteId, AsrTaskState.TRANSCRIBING, "正在下载并整理逐字稿…")
            val sentences = fetchTranscriptionResult(resultUrl)
            val markdown = AsrFormatter.formatTranscript(sentences)

            if (isRetranscribe) {
                _taskStatuses.update { current ->
                    current + (
                        noteId to AsrTaskStatus(
                            noteId = noteId,
                            state = AsrTaskState.PENDING_CONFIRMATION,
                            stageMessage = "新逐字稿已生成，请确认是否替换旧稿",
                            candidateTranscript = markdown
                        )
                    )
                }
            } else {
                updateStatus(noteId, AsrTaskState.WRITING, "正在写入逐字稿正文…")
                vaultEngine.writeTranscriptBody(noteId, markdown).getOrThrow()
                updateStatus(noteId, AsrTaskState.COMPLETED, "转写完成")
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            val safeError = sanitizeErrorMessage(e.message ?: "语音转写失败，请检查网络或 API Key 配置", apiKey)
            updateStatus(noteId, AsrTaskState.FAILED, "转写失败", error = safeError)
        } finally {
            activeJobs.remove(noteId)
        }
    }

    private suspend fun getUploadPolicy(apiKey: String): UploadPolicy = withContext(Dispatchers.IO) {
        val encodedModel = URLEncoder.encode(model, StandardCharsets.UTF_8.name())
        val url = "${baseUrl.trimEnd('/')}/api/v1/uploads?action=getPolicy&model=$encodedModel"
        val request = Request.Builder()
            .url(url)
            .get()
            .header("Authorization", "Bearer $apiKey")
            .header("Content-Type", "application/json")
            .build()

        httpClient.newCall(request).execute().use { resp ->
            val bodyStr = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IOException("获取上传策略失败（HTTP ${resp.code}）：${bodyStr.take(200)}")
            }
            val root = JsonUtil.parseObject(bodyStr)
            @Suppress("UNCHECKED_CAST")
            val data = root["data"] as? Map<String, Any?>
                ?: throw IOException("上传策略响应缺少 data 字段")
            UploadPolicy(
                policy = data["policy"]?.toString().orEmpty(),
                signature = data["signature"]?.toString().orEmpty(),
                uploadDir = data["upload_dir"]?.toString().orEmpty(),
                uploadHost = data["upload_host"]?.toString().orEmpty(),
                ossAccessKeyId = data["oss_access_key_id"]?.toString().orEmpty(),
                xOssObjectAcl = data["x_oss_object_acl"]?.toString() ?: "private",
                xOssForbidOverwrite = data["x_oss_forbid_overwrite"]?.toString() ?: "true"
            )
        }
    }

    private suspend fun uploadToOss(policy: UploadPolicy, audioFile: File): String = withContext(Dispatchers.IO) {
        val fileSize = audioFile.length()
        if (fileSize <= 0L) {
            throw IOException("音频文件为空（0 字节）")
        }
        val maxLimit = 1024L * 1024L * 1024L
        if (fileSize > maxLimit) {
            throw IOException("音频文件大小超过允许的最大限制（1GB）")
        }

        val cleanDir = policy.uploadDir.trim('/')
        val ossKey = if (cleanDir.isEmpty()) audioFile.name else "$cleanDir/${audioFile.name}"
        val mime = if (audioFile.extension.equals("m4a", ignoreCase = true)) "audio/mp4" else "audio/mpeg"

        val multipart = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("OSSAccessKeyId", policy.ossAccessKeyId)
            .addFormDataPart("policy", policy.policy)
            .addFormDataPart("Signature", policy.signature)
            .addFormDataPart("key", ossKey)
            .addFormDataPart("x-oss-object-acl", policy.xOssObjectAcl)
            .addFormDataPart("x-oss-forbid-overwrite", policy.xOssForbidOverwrite)
            .addFormDataPart("success_action_status", "200")
            .addFormDataPart("file", audioFile.name, audioFile.asRequestBody(mime.toMediaType()))
            .build()

        val request = Request.Builder()
            .url(policy.uploadHost)
            .post(multipart)
            .build()

        httpClient.newCall(request).execute().use { resp ->
            if (resp.code != 200 && resp.code != 204) {
                val errBody = resp.body?.string().orEmpty()
                throw IOException("上传音频至 OSS 失败（HTTP ${resp.code}）：${errBody.take(200)}")
            }
        }
        "oss://$ossKey"
    }

    private suspend fun submitTask(ossUrl: String, apiKey: String): String = withContext(Dispatchers.IO) {
        val url = "${baseUrl.trimEnd('/')}/api/v1/services/audio/asr/transcription"
        val payload = mapOf(
            "model" to model,
            "input" to mapOf("file_urls" to listOf(ossUrl)),
            "parameters" to mapOf(
                "channel_id" to listOf(0),
                "diarization_enabled" to true
            )
        )
        val jsonBody = JsonUtil.toJson(payload)
        val request = Request.Builder()
            .url(url)
            .post(jsonBody.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .header("Authorization", "Bearer $apiKey")
            .header("X-DashScope-OssResourceResolve", "enable")
            .header("X-DashScope-Async", "enable")
            .build()

        httpClient.newCall(request).execute().use { resp ->
            val bodyStr = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IOException("提交转写任务失败（HTTP ${resp.code}）：${bodyStr.take(200)}")
            }
            val root = JsonUtil.parseObject(bodyStr)
            @Suppress("UNCHECKED_CAST")
            val output = root["output"] as? Map<String, Any?>
            val taskId = output?.get("task_id")?.toString()?.trim().orEmpty()
            if (taskId.isEmpty()) {
                throw IOException("提交转写任务未返回 task_id")
            }
            taskId
        }
    }

    private suspend fun pollTaskStatus(taskId: String, apiKey: String): PollResult = withContext(Dispatchers.IO) {
        val url = "${baseUrl.trimEnd('/')}/api/v1/tasks/$taskId"
        val request = Request.Builder()
            .url(url)
            .get()
            .header("Authorization", "Bearer $apiKey")
            .build()

        httpClient.newCall(request).execute().use { resp ->
            val bodyStr = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IOException("查询转写进度失败（HTTP ${resp.code}）：${bodyStr.take(200)}")
            }
            val root = JsonUtil.parseObject(bodyStr)
            @Suppress("UNCHECKED_CAST")
            val output = root["output"] as? Map<String, Any?>
                ?: throw IOException("任务状态响应缺少 output 字段")

            val taskStatus = output["task_status"]?.toString().orEmpty()
            var transcriptionUrl = output["transcription_url"]?.toString()
            var errMsg = output["message"]?.toString() ?: root["message"]?.toString()

            val results = output["results"] as? List<*>
            val firstSub = results?.firstOrNull() as? Map<*, *>
            if (firstSub != null) {
                if (transcriptionUrl.isNullOrBlank()) {
                    transcriptionUrl = firstSub["transcription_url"]?.toString()
                }
                val subMsg = firstSub["message"]?.toString()
                if (!subMsg.isNullOrBlank()) {
                    errMsg = subMsg
                }
            }

            PollResult(
                status = taskStatus,
                transcriptionUrl = transcriptionUrl?.ifBlank { null },
                errorMessage = errMsg?.ifBlank { null }
            )
        }
    }

    private suspend fun fetchTranscriptionResult(resultUrl: String): List<AsrSentence> = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(resultUrl).get().build()
        httpClient.newCall(request).execute().use { resp ->
            val bodyStr = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IOException("下载转写结果失败（HTTP ${resp.code}）")
            }
            parseTranscriptionJson(bodyStr)
        }
    }

    internal fun parseTranscriptionJson(rawJson: String): List<AsrSentence> {
        val root = JsonUtil.parseObject(rawJson)
        val transcripts = root["transcripts"] as? List<*> ?: return emptyList()
        val sentences = mutableListOf<AsrSentence>()
        for (tItem in transcripts) {
            val tMap = tItem as? Map<*, *> ?: continue
            val sList = tMap["sentences"] as? List<*> ?: continue
            for (sItem in sList) {
                val sMap = sItem as? Map<*, *> ?: continue
                val beginMs = (sMap["begin_time"] as? Number)?.toLong() ?: 0L
                val endMs = (sMap["end_time"] as? Number)?.toLong() ?: beginMs
                val text = sMap["text"]?.toString().orEmpty().trim()
                val speakerId = (sMap["speaker_id"] as? Number)?.toInt() ?: 1
                if (text.isNotEmpty()) {
                    sentences.add(
                        AsrSentence(
                            beginTimeMs = beginMs,
                            endTimeMs = endMs,
                            text = text,
                            speakerId = speakerId
                        )
                    )
                }
            }
        }
        return sentences.sortedBy { it.beginTimeMs }
    }

    private fun resolveAudioFile(audioRelPath: String): Result<File> {
        if (vaultEngine is FileVaultEngine) {
            return vaultEngine.resolveVaultFile(audioRelPath)
        }
        val vaultPath = vaultEngine.health.value.vaultPath
            ?: return Result.failure(VaultException.VaultNotConfigured())
        return runCatching {
            FileSafety.safeResolveVaultPath(File(vaultPath), audioRelPath).first
        }
    }

    private fun updateStatus(
        noteId: String,
        state: AsrTaskState,
        stageMessage: String,
        error: String? = null
    ) {
        _taskStatuses.update { current ->
            current + (
                noteId to AsrTaskStatus(
                    noteId = noteId,
                    state = state,
                    stageMessage = stageMessage,
                    error = error
                )
            )
        }
    }

    private fun sanitizeErrorMessage(message: String, apiKey: String): String {
        if (apiKey.isBlank()) return message
        return message.replace(apiKey, "***")
    }

    companion object {
        private fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .writeTimeout(120, TimeUnit.SECONDS)
            .build()
    }
}
