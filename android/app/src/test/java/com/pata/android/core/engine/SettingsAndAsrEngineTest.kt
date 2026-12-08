package com.pata.android.core.engine

import com.pata.android.core.model.AsrTaskState
import com.pata.android.core.model.ThemeMode
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermission
import java.util.concurrent.atomic.AtomicInteger

class SettingsAndAsrEngineTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun settingsStorePersistsPreferencesAndSecuresAsrKeyWith0600Permissions() = runTest {
        val privateDir = tempFolder.newFolder("app-private")
        val store = AndroidSettingsStore.createForDirectory(privateDir)

        assertFalse(store.settings.value.asrApiKeyConfigured)
        assertTrue(store.saveAsrApiKey("   ").isFailure)

        store.setThemeMode(ThemeMode.DARK).getOrThrow()
        store.setAccentColorHex("#27836B").getOrThrow()
        assertTrue(store.setAccentColorHex("not-a-hex").isFailure)
        store.setVaultPath("/tmp/my-vault").getOrThrow()
        store.setLastSearchQuery("架构").getOrThrow()
        store.saveAsrApiKey("sk-secret-test-key").getOrThrow()

        assertTrue(store.settings.value.asrApiKeyConfigured)
        assertEquals("sk-secret-test-key", store.readAsrApiKeyInternal().getOrThrow())

        // 验证 asr.json 权限严格为 0600
        val perms = Files.getPosixFilePermissions(store.asrCredentialFile.toPath())
        assertEquals(
            setOf(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE),
            perms
        )

        // 重建实例验证持久化恢复
        val reloaded = AndroidSettingsStore.createForDirectory(privateDir)
        assertEquals(ThemeMode.DARK, reloaded.settings.value.themeMode)
        assertEquals("#27836B", reloaded.settings.value.accentColorHex)
        assertEquals("/tmp/my-vault", reloaded.settings.value.vaultPath)
        assertEquals("架构", reloaded.getLastSearchQuery())
        assertTrue(reloaded.settings.value.asrApiKeyConfigured)

        // 清除密钥
        reloaded.clearAsrApiKey().getOrThrow()
        assertFalse(reloaded.settings.value.asrApiKeyConfigured)
        assertNull(reloaded.readAsrApiKeyInternal().getOrThrow())
        assertFalse(reloaded.asrCredentialFile.exists())
    }

    @Test
    fun dashScopeAsrEngineRunsFullPipelineAndRetranscribeConfirmation() = runBlocking {
        val vaultDir = tempFolder.newFolder("asr-vault")
        val privateDir = tempFolder.newFolder("asr-private")
        val vaultEngine = FileVaultEngine()
        vaultEngine.openVault(vaultDir.absolutePath).getOrThrow()
        val settingsStore = AndroidSettingsStore.createForDirectory(privateDir)

        val mp3 = vaultEngine.importFile("demo.mp3", ByteArrayInputStream(byteArrayOf(0x49, 0x44, 0x33, 0x03))).getOrThrow()
        val note = vaultEngine.createAudioTranscriptNote("会议录音", mp3.path).getOrThrow()

        val pollCount = AtomicInteger(0)
        val mockClient = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                val url = req.url.toString()
                val jsonType = "application/json; charset=utf-8".toMediaType()
                when {
                    url.contains("/api/v1/uploads?action=getPolicy") -> {
                        Response.Builder()
                            .request(req)
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .body(
                                """
                                {"data":{
                                  "policy":"pol",
                                  "signature":"sig",
                                  "upload_dir":"tmp/dir",
                                  "upload_host":"https://mock-oss.local/upload",
                                  "oss_access_key_id":"ak"
                                }}
                                """.trimIndent().toResponseBody(jsonType)
                            )
                            .build()
                    }
                    url == "https://mock-oss.local/upload" -> {
                        Response.Builder()
                            .request(req)
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .body("".toResponseBody(jsonType))
                            .build()
                    }
                    url.contains("/api/v1/services/audio/asr/transcription") -> {
                        Response.Builder()
                            .request(req)
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .body("""{"output":{"task_id":"task-123"}}""".toResponseBody(jsonType))
                            .build()
                    }
                    url.contains("/api/v1/tasks/task-123") -> {
                        val attempt = pollCount.incrementAndGet()
                        val body = if (attempt == 1) {
                            """{"output":{"task_status":"RUNNING"}}"""
                        } else {
                            """{"output":{"task_status":"SUCCEEDED","results":[{"subtask_status":"SUCCEEDED","transcription_url":"https://mock-oss.local/result.json"}]}}"""
                        }
                        Response.Builder()
                            .request(req)
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .body(body.toResponseBody(jsonType))
                            .build()
                    }
                    url == "https://mock-oss.local/result.json" -> {
                        val transcriptJson = """
                            {
                              "transcripts": [
                                {
                                  "sentences": [
                                    {"begin_time": 78760, "end_time": 82000, "text": "同意简化方案。", "speaker_id": 2},
                                    {"begin_time": 65230, "end_time": 70000, "text": "先讨论技术架构。", "speaker_id": 1}
                                  ]
                                }
                              ]
                            }
                        """.trimIndent()
                        Response.Builder()
                            .request(req)
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .body(transcriptJson.toResponseBody(jsonType))
                            .build()
                    }
                    else -> {
                        Response.Builder()
                            .request(req)
                            .protocol(Protocol.HTTP_1_1)
                            .code(404)
                            .message("Not Found")
                            .body("not found".toResponseBody(jsonType))
                            .build()
                    }
                }
            })
            .build()

        val asrEngine = DashScopeAsrEngine(
            vaultEngine = vaultEngine,
            settingsStore = settingsStore,
            httpClient = mockClient,
            pollIntervalMs = 10L
        )

        // 未配置 API Key 时返回清晰中文错误
        val noKeyRes = asrEngine.startTranscription(note.id)
        assertTrue(noKeyRes.isFailure)
        assertTrue(noKeyRes.exceptionOrNull()?.message?.contains("API Key") == true)

        // 配置 API Key 并执行首次转写
        settingsStore.saveAsrApiKey("sk-unit-test-key").getOrThrow()
        asrEngine.startTranscription(note.id, isRetranscribe = false).getOrThrow()

        // 等待异步流水线完成
        withTimeout(5_000L) {
            asrEngine.taskStatuses.first { it[note.id]?.state == AsrTaskState.COMPLETED }
        }
        assertEquals(AsrTaskState.COMPLETED, asrEngine.taskStatuses.value[note.id]?.state)

        val expectedMarkdown = """
            [00:01:05.230](#t=00:01:05.230) 说话人 1

            先讨论技术架构。

            [00:01:18.760](#t=00:01:18.760) 说话人 2

            同意简化方案。
        """.trimIndent()
        assertEquals(expectedMarkdown, vaultEngine.getNote(note.id)!!.body)

        // 重新转写应进入 PENDING_CONFIRMATION，确认后替换正文
        asrEngine.startTranscription(note.id, isRetranscribe = true).getOrThrow()
        withTimeout(5_000L) {
            asrEngine.taskStatuses.first { it[note.id]?.state == AsrTaskState.PENDING_CONFIRMATION }
        }
        val pendingStatus = asrEngine.taskStatuses.value[note.id]!!
        assertEquals(AsrTaskState.PENDING_CONFIRMATION, pendingStatus.state)
        assertEquals(expectedMarkdown, pendingStatus.candidateTranscript)

        asrEngine.confirmReplaceTranscript(note.id).getOrThrow()
        assertEquals(AsrTaskState.COMPLETED, asrEngine.taskStatuses.value[note.id]?.state)
    }
}
