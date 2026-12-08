package com.pata.android.core.engine

import org.snakeyaml.engine.v2.api.Load
import org.snakeyaml.engine.v2.api.LoadSettings

/**
 * 轻量 RFC 8259 JSON 编解码工具：
 * - 解析复用已预装的 snakeyaml-engine（YAML 1.2 为 JSON 严格超集），在 Android 与纯 JVM 单测环境行为完全一致，避免 android.jar 中 org.json stub 报错。
 * - 序列化严格遵循标准 JSON 字符串转义。
 */
internal object JsonUtil {
    private val settings = LoadSettings.builder().build()

    fun parseObject(raw: String): Map<String, Any?> {
        val parsed = Load(settings).loadFromString(raw)
        @Suppress("UNCHECKED_CAST")
        val map = parsed as? Map<*, *>
            ?: throw IllegalArgumentException("JSON 根节点必须为对象")
        val out = linkedMapOf<String, Any?>()
        for ((k, v) in map) {
            if (k != null) out[k.toString()] = v
        }
        return out
    }

    fun toJson(value: Any?, pretty: Boolean = false, indent: Int = 0): String {
        return when (value) {
            null -> "null"
            is Boolean -> if (value) "true" else "false"
            is Number -> value.toString()
            is String -> quoteString(value)
            is Map<*, *> -> {
                if (value.isEmpty()) return "{}"
                val entries = value.entries.toList()
                val sb = StringBuilder()
                sb.append('{')
                if (pretty) sb.append('\n')
                val childIndent = indent + 2
                for ((i, entry) in entries.withIndex()) {
                    if (pretty) sb.append(" ".repeat(childIndent))
                    sb.append(quoteString(entry.key.toString()))
                    sb.append(if (pretty) ": " else ":")
                    sb.append(toJson(entry.value, pretty, childIndent))
                    if (i < entries.lastIndex) sb.append(',')
                    if (pretty) sb.append('\n')
                }
                if (pretty) sb.append(" ".repeat(indent))
                sb.append('}')
                sb.toString()
            }
            is Iterable<*> -> {
                val items = value.toList()
                if (items.isEmpty()) return "[]"
                val sb = StringBuilder()
                sb.append('[')
                if (pretty) sb.append('\n')
                val childIndent = indent + 2
                for ((i, item) in items.withIndex()) {
                    if (pretty) sb.append(" ".repeat(childIndent))
                    sb.append(toJson(item, pretty, childIndent))
                    if (i < items.lastIndex) sb.append(',')
                    if (pretty) sb.append('\n')
                }
                if (pretty) sb.append(" ".repeat(indent))
                sb.append(']')
                sb.toString()
            }
            else -> quoteString(value.toString())
        }
    }

    private fun quoteString(str: String): String {
        val sb = StringBuilder(str.length + 2)
        sb.append('"')
        for (ch in str) {
            when (ch) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> {
                    if (ch.code < 0x20) {
                        sb.append(String.format("\\u%04x", ch.code))
                    } else {
                        sb.append(ch)
                    }
                }
            }
        }
        sb.append('"')
        return sb.toString()
    }
}
