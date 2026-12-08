package com.pata.android.feature.tasks

import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import com.pata.android.core.contract.VaultEngine
import com.pata.android.core.model.EntityType
import com.pata.android.core.model.FileResource
import kotlinx.coroutines.launch
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

/** 打开系统文件选择器，读取字节后交给业务调用方导入 Vault。 */
@Composable
fun rememberVaultFilePicker(
    onFilePicked: (fileName: String, bytes: ByteArray) -> Unit,
    onError: (String) -> Unit
): () -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            try {
                val fileName = queryDisplayName(context.contentResolver, uri) ?: "attachment"
                val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                if (bytes == null) {
                    onError("无法读取所选文件")
                } else {
                    onFilePicked(fileName, bytes)
                }
            } catch (_: Throwable) {
                onError("无法读取所选文件")
            }
        }
    }
    return { launcher.launch("*/*") }
}

private fun queryDisplayName(resolver: android.content.ContentResolver, uri: Uri): String? {
    resolver.query(uri, null, null, null, null)?.use { cursor ->
        val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
        if (index >= 0 && cursor.moveToFirst()) {
            val value = cursor.getString(index)
            if (!value.isNullOrBlank()) return value
        }
    }
    val last = uri.lastPathSegment?.substringAfterLast('/')?.substringAfterLast(':')
    return try {
        last?.let { URLDecoder.decode(it, StandardCharsets.UTF_8.name()) }
    } catch (_: Throwable) {
        last
    }
}

/** 供 Composer / Inspector 复用：导入附件并生成从指定宿主指向 files/ 的 Markdown 相对链接。 */
suspend fun importFileAndBuildMarkdownLink(
    vaultEngine: VaultEngine,
    hostType: EntityType,
    hostId: String,
    fileName: String,
    bytes: ByteArray
): Result<String> {
    return try {
        val imported = vaultEngine.importFile(fileName, bytes.inputStream())
        imported.fold(
            onSuccess = { file: FileResource ->
                vaultEngine.buildRelativeFileMarkdownLink(hostType, hostId, file)
            },
            onFailure = { Result.failure(it) }
        )
    } catch (throwable: Throwable) {
        Result.failure(throwable)
    }
}
