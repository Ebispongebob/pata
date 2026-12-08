package com.pata.android.core.engine

import com.pata.android.core.model.EntityType
import com.pata.android.core.model.Note
import com.pata.android.core.model.Task
import java.security.SecureRandom
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/**
 * 单调递增 128-bit 小写 ULID 生成器与实体文件名规范工具。
 * 与 macOS `Sources/PataCore/ULID.swift` 完全对齐（Crockford Base32 小写字符集）。
 */
object UlidGenerator {
    private val base32Alphabet = "0123456789abcdefghjkmnpqrstvwxyz".toCharArray()
    private val random = SecureRandom()
    private val lock = Any()
    private var lastTimeMs: Long = 0L
    private val lastEntropy = ByteArray(10)

    private val invalidPathChars = Regex("[/\\\\:*?\"<>|\\x00-\\x1f]")

    fun generate(): String = synchronized(lock) {
        var nowMs = System.currentTimeMillis()
        if (nowMs <= lastTimeMs) {
            nowMs = lastTimeMs
            var carry = 1
            for (i in 9 downTo 0) {
                val sum = (lastEntropy[i].toInt() and 0xFF) + carry
                lastEntropy[i] = (sum and 0xFF).toByte()
                carry = sum ushr 8
                if (carry == 0) break
            }
        } else {
            lastTimeMs = nowMs
            random.nextBytes(lastEntropy)
        }

        val bytes = ByteArray(16)
        bytes[0] = ((nowMs ushr 40) and 0xFF).toByte()
        bytes[1] = ((nowMs ushr 32) and 0xFF).toByte()
        bytes[2] = ((nowMs ushr 24) and 0xFF).toByte()
        bytes[3] = ((nowMs ushr 16) and 0xFF).toByte()
        bytes[4] = ((nowMs ushr 8) and 0xFF).toByte()
        bytes[5] = (nowMs and 0xFF).toByte()
        System.arraycopy(lastEntropy, 0, bytes, 6, 10)

        val out = CharArray(26)
        val bitLengths = intArrayOf(
            3, 5, 5, 5, 5, 5, 5, 5, 5, 5, 5, 5, 5,
            5, 5, 5, 5, 5, 5, 5, 5, 5, 5, 5, 5, 5
        )
        var bitOffset = 0
        for (idx in bitLengths.indices) {
            val len = bitLengths[idx]
            var value = 0
            for (b in 0 until len) {
                val byteIdx = (bitOffset + b) / 8
                val bitInByte = 7 - ((bitOffset + b) % 8)
                val bitVal = (bytes[byteIdx].toInt() ushr bitInByte) and 1
                value = (value shl 1) or bitVal
            }
            bitOffset += len
            out[idx] = base32Alphabet[value]
        }
        String(out)
    }

    fun generateTaskId(): String = "t-${generate()}"
    fun generateNoteId(): String = "n-${generate()}"
    fun generateActivityId(): String = "a-${generate()}"

    fun generateEntityId(type: EntityType): String = when (type) {
        EntityType.TASK -> generateTaskId()
        EntityType.NOTE -> generateNoteId()
        EntityType.ACTIVITY -> generateActivityId()
        EntityType.DAY_PLAN -> LocalDate.now().format(DateTimeFormatter.ISO_LOCAL_DATE)
        EntityType.FILE -> generate()
    }

    fun sanitizeSlug(title: String): String {
        val trimmed = title.trim()
        if (trimmed.isEmpty()) return "untitled"
        val cleaned = invalidPathChars.replace(trimmed, "-")
        val sb = StringBuilder()
        var lastWasDash = false
        for (ch in cleaned) {
            if (ch.isWhitespace() || ch == '-' || ch == '_') {
                if (!lastWasDash && sb.isNotEmpty()) {
                    sb.append('-')
                    lastWasDash = true
                }
            } else {
                sb.append(ch)
                lastWasDash = false
            }
        }
        val result = sb.toString().trim('-', '.', ' ')
        return result.ifEmpty { "untitled" }
    }

    fun formatTaskFilename(task: Task): String = "${sanitizeSlug(task.title)}_${task.id}.md"

    fun formatNoteFilename(note: Note): String {
        if (note.draft) return "${note.id}.md"
        return "${sanitizeSlug(note.title)}_${note.id}.md"
    }

    fun formatDayPlanFilename(date: LocalDate): String =
        "${date.format(DateTimeFormatter.ISO_LOCAL_DATE)}.md"
}
