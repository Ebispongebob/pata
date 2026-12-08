package com.pata.android.app

import android.net.Uri

/**
 * 严格遵守 Pata 产品不可破坏规则：
 * 仅 Today / Tasks / Notes 三个主导航（底部导航栏）；
 * Activity 不独立设入口，Files 不独立设导航。
 */
enum class MainTab(val route: String, val label: String) {
    TODAY("today", "Today"),
    TASKS("tasks", "Tasks"),
    NOTES("notes", "Notes")
}

/**
 * 辅助路由（非主导航栏项，从顶栏搜索/设置或标签点击进入，支持返回原业务上下文）。
 */
object PataRoutes {
    const val SEARCH = "search"
    const val SETTINGS = "settings"
    const val TAG_PATTERN = "tag/{tagName}"

    fun tag(tagName: String): String = "tag/${Uri.encode(tagName)}"
}
