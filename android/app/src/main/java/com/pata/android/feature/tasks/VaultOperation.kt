package com.pata.android.feature.tasks

import com.pata.android.core.model.VaultException

/** 轻量封装 Vault 写操作结果，避免 UI 静默吞掉冲突与校验失败。 */
data class VaultOperation<T>(
    val value: T? = null,
    val error: Throwable? = null
) {
    val isSuccess: Boolean get() = error == null
    val isConflict: Boolean get() = error is VaultException.FileConflict

    val message: String?
        get() = error?.let { vaultErrorMessage(it) }

    companion object {
        fun <T> success(value: T): VaultOperation<T> = VaultOperation(value = value)
        fun <T> failure(error: Throwable): VaultOperation<T> = VaultOperation(error = error)
    }
}

suspend fun <T> vaultOperation(block: suspend () -> Result<T>): VaultOperation<T> {
    return try {
        block().fold(
            onSuccess = { VaultOperation.success(it) },
            onFailure = { VaultOperation.failure(it) }
        )
    } catch (throwable: Throwable) {
        VaultOperation.failure(throwable)
    }
}

fun vaultErrorMessage(error: Throwable): String = when (error) {
    is VaultException.FileConflict -> "文件已被外部修改。当前草稿已保留，可重新加载或重试保存。"
    is VaultException.ValidationError -> error.message ?: "输入内容不符合要求"
    is VaultException.EntityNotFound -> error.message ?: "目标内容不存在或已被删除"
    is VaultException.ParseError -> "Markdown 解析失败：${error.message}"
    is VaultException.VaultNotConfigured -> error.message ?: "尚未配置 Vault"
    is VaultException.PathEscape -> error.message ?: "文件路径越界"
    is VaultException.ReadOnlyTranscript -> error.message ?: "逐字稿正文为只读"
    else -> error.message ?: "操作失败，请稍后重试"
}
