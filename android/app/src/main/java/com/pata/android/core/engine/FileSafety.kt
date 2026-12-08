package com.pata.android.core.engine

import com.pata.android.core.model.FileBaseline
import com.pata.android.core.model.VaultException
import java.io.File
import java.io.FileOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermission
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * 单文件串行锁、原子替换（临时文件 + fsync + rename）、基线冲突检测与 Vault 路径越界防护。
 */
object FileSafety {
    private val fileLocks = ConcurrentHashMap<String, ReentrantLock>()

    fun <T> withFileLock(file: File, block: () -> T): T {
        val key = file.toPath().toAbsolutePath().normalize().toString()
        val lock = fileLocks.computeIfAbsent(key) { ReentrantLock() }
        return lock.withLock(block)
    }

    fun computeSha256(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) {
            sb.append(String.format("%02x", b))
        }
        return sb.toString()
    }

    fun readBaseline(file: File): Pair<FileBaseline, ByteArray> {
        val absFile = file.toPath().toAbsolutePath().normalize().toFile()
        val bytes = absFile.readBytes()
        val hash = computeSha256(bytes)
        return FileBaseline(
            path = absFile.absolutePath,
            hash = hash,
            modTimeMillis = absFile.lastModified()
        ) to bytes
    }

    /**
     * 单文件锁串行 + 同目录临时文件 + fsync + 原子替换 + FileBaseline 乐观冲突检测。
     */
    fun safeWrite(
        targetFile: File,
        bytes: ByteArray,
        baseline: FileBaseline? = null,
        posixMode0600: Boolean = false
    ): FileBaseline = withFileLock(targetFile) {
        val absPath = targetFile.toPath().toAbsolutePath().normalize()
        val absFile = absPath.toFile()
        val parentDir = absFile.parentFile
            ?: throw VaultException.ValidationError("path", "无效的目标文件路径: ${targetFile.path}")
        if (!parentDir.exists() && !parentDir.mkdirs() && !parentDir.exists()) {
            throw java.io.IOException("无法创建目录: ${parentDir.path}")
        }

        val newHash = computeSha256(bytes)

        // 乐观并发基线校验
        if (absFile.exists()) {
            val diskBytes = absFile.readBytes()
            val diskHash = computeSha256(diskBytes)
            if (baseline != null) {
                if (baseline.hash != diskHash && newHash != diskHash) {
                    throw VaultException.FileConflict(
                        path = absFile.absolutePath,
                        message = "文件已被外部修改（${absFile.name}），请刷新后重试"
                    )
                }
            } else {
                if (newHash != diskHash) {
                    throw VaultException.FileConflict(
                        path = absFile.absolutePath,
                        message = "目标文件已存在且内容不一致（${absFile.name}）"
                    )
                }
            }
        } else if (baseline != null) {
            throw VaultException.FileConflict(
                path = absFile.absolutePath,
                message = "文件已被外部删除（${absFile.name}），请刷新后重试"
            )
        }

        val tmpFile = File(parentDir, ".pata_tmp_${UUID.randomUUID()}")
        var moved = false
        try {
            FileOutputStream(tmpFile).use { fos ->
                fos.write(bytes)
                fos.flush()
                fos.fd.sync()
            }
            if (posixMode0600) {
                applyPosixMode0600(tmpFile)
            }

            try {
                Files.move(
                    tmpFile.toPath(),
                    absPath,
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(
                    tmpFile.toPath(),
                    absPath,
                    StandardCopyOption.REPLACE_EXISTING
                )
            }
            moved = true

            if (posixMode0600) {
                applyPosixMode0600(absFile)
            }

            FileBaseline(
                path = absFile.absolutePath,
                hash = newHash,
                modTimeMillis = absFile.lastModified()
            )
        } finally {
            if (!moved) {
                tmpFile.delete()
            }
        }
    }

    fun applyPosixMode0600(file: File) {
        try {
            Files.setPosixFilePermissions(
                file.toPath(),
                setOf(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE)
            )
        } catch (_: UnsupportedOperationException) {
            file.setReadable(false, false)
            file.setWritable(false, false)
            file.setExecutable(false, false)
            file.setReadable(true, true)
            file.setWritable(true, true)
        }
    }

    /**
     * 安全解析目标路径，确保严格位于 Vault 根目录内部，阻止 `..` 与符号链接逃逸。
     * 返回 `(绝对 File, 相对 Vault 的 POSIX 风格路径)`。
     */
    fun safeResolveVaultPath(vaultRoot: File, targetPath: String): Pair<File, String> {
        val cleanTarget = targetPath.trim().replace('\\', '/')
        if (cleanTarget.isEmpty() || cleanTarget.contains('\u0000')) {
            throw VaultException.PathEscape(targetPath, "目标路径无效")
        }

        val rootPath: Path = vaultRoot.toPath().toAbsolutePath().normalize()
        val candidatePath: Path = if (File(cleanTarget).isAbsolute) {
            File(cleanTarget).toPath().toAbsolutePath().normalize()
        } else {
            rootPath.resolve(cleanTarget).normalize()
        }

        if (candidatePath != rootPath && !candidatePath.startsWith(rootPath)) {
            throw VaultException.PathEscape(targetPath, "路径越界，禁止访问 Vault 外部路径: $targetPath")
        }

        // 符号链接逃逸检查
        val realRoot: Path = if (Files.exists(rootPath)) rootPath.toRealPath() else rootPath
        if (Files.exists(candidatePath) || Files.isSymbolicLink(candidatePath)) {
            val realCandidate = try {
                candidatePath.toRealPath()
            } catch (e: Exception) {
                // 悬空符号链接也拒绝越界
                throw VaultException.PathEscape(targetPath, "符号链接目标无效或越界: $targetPath")
            }
            if (realCandidate != realRoot && !realCandidate.startsWith(realRoot)) {
                throw VaultException.PathEscape(targetPath, "符号链接逃逸到 Vault 外部: $targetPath")
            }
        } else {
            var ancestor: Path? = candidatePath.parent
            while (ancestor != null) {
                if (Files.exists(ancestor)) {
                    val realAncestor = ancestor.toRealPath()
                    if (realAncestor != realRoot && !realAncestor.startsWith(realRoot)) {
                        throw VaultException.PathEscape(targetPath, "父目录符号链接逃逸到 Vault 外部: $targetPath")
                    }
                    break
                }
                ancestor = ancestor.parent
            }
        }

        val relPath = if (candidatePath == rootPath) {
            ""
        } else {
            rootPath.relativize(candidatePath).toString().replace('\\', '/')
        }
        return candidatePath.toFile() to relPath
    }
}
