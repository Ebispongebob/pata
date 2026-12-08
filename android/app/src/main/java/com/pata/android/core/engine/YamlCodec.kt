package com.pata.android.core.engine

import com.pata.android.core.model.VaultException
import org.snakeyaml.engine.v2.api.Dump
import org.snakeyaml.engine.v2.api.DumpSettings
import org.snakeyaml.engine.v2.api.Load
import org.snakeyaml.engine.v2.api.LoadSettings
import org.snakeyaml.engine.v2.common.FlowStyle
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException

/**
 * 基于 snakeyaml-engine 的 YAML 1.2 编解码与 RFC 3339 / YYYY-MM-DD 时间工具。
 */
object YamlCodec {
    private val loadSettings = LoadSettings.builder()
        .setAllowDuplicateKeys(false)
        .build()

    private val dumpSettings = DumpSettings.builder()
        .setDefaultFlowStyle(FlowStyle.BLOCK)
        .setIndent(2)
        .setWidth(Int.MAX_VALUE)
        .setSplitLines(false)
        .build()

    fun loadMap(yaml: String, filePath: String): Map<String, Any?> {
        if (yaml.isBlank()) return emptyMap()
        val parsed = try {
            Load(loadSettings).loadFromString(yaml)
        } catch (e: Exception) {
            throw VaultException.ParseError(filePath, "YAML 解析失败: ${e.message}")
        }
        if (parsed == null) return emptyMap()
        @Suppress("UNCHECKED_CAST")
        val rawMap = parsed as? Map<*, *>
            ?: throw VaultException.ParseError(filePath, "YAML 根节点必须为映射对象")
        val result = linkedMapOf<String, Any?>()
        for ((k, v) in rawMap) {
            if (k != null) {
                result[k.toString()] = v
            }
        }
        return result
    }

    fun loadFragment(yamlFragment: String): Any? {
        return try {
            Load(loadSettings).loadFromString(yamlFragment)
        } catch (_: Exception) {
            yamlFragment
        }
    }

    fun dumpFragment(value: Any?): String {
        return Dump(dumpSettings).dumpToString(value)
    }

    fun dumpMap(map: Map<String, Any?>): String {
        val dumped = Dump(dumpSettings).dumpToString(map)
        return if (dumped.endsWith("\n")) dumped else "$dumped\n"
    }

    fun formatRfc3339(dateTime: OffsetDateTime): String =
        dateTime.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)

    fun parseRfc3339(raw: Any?): OffsetDateTime? {
        val text = when (raw) {
            null -> return null
            is String -> raw.trim()
            else -> raw.toString().trim()
        }
        if (text.isEmpty()) return null
        return try {
            OffsetDateTime.parse(text, DateTimeFormatter.ISO_OFFSET_DATE_TIME)
        } catch (_: DateTimeParseException) {
            null
        }
    }

    fun parseLocalDate(raw: Any?): LocalDate? {
        val text = when (raw) {
            null -> return null
            is String -> raw.trim()
            else -> raw.toString().trim()
        }
        if (text.length != 10) return null
        return try {
            val parsed = LocalDate.parse(text, DateTimeFormatter.ISO_LOCAL_DATE)
            if (parsed.format(DateTimeFormatter.ISO_LOCAL_DATE) == text) parsed else null
        } catch (_: DateTimeParseException) {
            null
        }
    }

    fun formatLocalDate(date: LocalDate): String =
        date.format(DateTimeFormatter.ISO_LOCAL_DATE)
}
