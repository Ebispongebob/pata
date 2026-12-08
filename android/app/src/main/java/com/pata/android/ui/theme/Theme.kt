package com.pata.android.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.pata.android.core.model.ThemeMode

/**
 * Pata 语义 Design Tokens（对齐 docs/01-validate/ui.md 与阶段 10 强调色规范）。
 * 品牌森林绿仅用于品牌识别；交互强调色优先跟随系统 Accent 或用户自定义色；成功/警告/错误各自独立。
 */
object PataColors {
    // 基础中性面
    val LightBackground = Color(0xFFFAFAF8)
    val LightNavSurface = Color(0xFFF4F4F1)
    val LightCardSurface = Color(0xFFFFFFFF)
    val LightTextPrimary = Color(0xFF242624)
    val LightTextSecondary = Color(0xFF7B817A)

    val DarkBackground = Color(0xFF161816)
    val DarkNavSurface = Color(0xFF1D201D)
    val DarkCardSurface = Color(0xFF232623)
    val DarkTextPrimary = Color(0xFFECEEEB)
    val DarkTextSecondary = Color(0xFFA0A79F)

    // 品牌与预设强调色
    val BrandForestGreen = Color(0xFF47715A)
    val PresetAccentTeal = Color(0xFF27836B)

    // 独立语义色（不随强调色覆盖）
    val SemanticSuccess = Color(0xFF2E7D32)
    val SemanticWarning = Color(0xFFED6C02)
    val SemanticError = Color(0xFFC62828)

    // 品牌三层卡片 Logo 色板（D21）
    val LogoBottomCard = Color(0xFFC66BB5)
    val LogoMiddleCard = Color(0xFFF5A623)
    val LogoTopCard = Color(0xFFFFFFFF)
    val LogoSpark = Color(0xFFF7C948)

    val AccentPresets: List<Pair<String, String>> = listOf(
        "青绿" to "#27836B",
        "海蓝" to "#2563EB",
        "靛紫" to "#6D28D9",
        "暖橙" to "#D97706",
        "绯红" to "#DC2626",
        "石墨" to "#4B5563"
    )
}

private val PataTypography = Typography(
    headlineSmall = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 20.sp,
        lineHeight = 28.sp
    ),
    titleMedium = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 22.sp
    ),
    bodyLarge = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 22.sp
    ),
    bodyMedium = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp
    ),
    labelMedium = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp
    )
)

fun parseHexColorOrNull(hex: String?): Color? {
    if (hex.isNullOrBlank()) return null
    val cleaned = hex.trim().removePrefix("#")
    if (cleaned.length != 6) return null
    val rgb = cleaned.toLongOrNull(16) ?: return null
    return Color((0xFF000000L or rgb).toInt())
}

private fun buildLightScheme(accent: Color): ColorScheme = lightColorScheme(
    primary = accent,
    onPrimary = Color.White,
    secondary = PataColors.BrandForestGreen,
    onSecondary = Color.White,
    background = PataColors.LightBackground,
    onBackground = PataColors.LightTextPrimary,
    surface = PataColors.LightCardSurface,
    onSurface = PataColors.LightTextPrimary,
    surfaceVariant = PataColors.LightNavSurface,
    onSurfaceVariant = PataColors.LightTextSecondary,
    error = PataColors.SemanticError,
    onError = Color.White
)

private fun buildDarkScheme(accent: Color): ColorScheme = darkColorScheme(
    primary = accent,
    onPrimary = Color.White,
    secondary = PataColors.BrandForestGreen,
    onSecondary = Color.White,
    background = PataColors.DarkBackground,
    onBackground = PataColors.DarkTextPrimary,
    surface = PataColors.DarkCardSurface,
    onSurface = PataColors.DarkTextPrimary,
    surfaceVariant = PataColors.DarkNavSurface,
    onSurfaceVariant = PataColors.DarkTextSecondary,
    error = PataColors.SemanticError,
    onError = Color.White
)

@Composable
fun PataTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    accentColorHex: String? = null,
    content: @Composable () -> Unit
) {
    val darkTheme = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val customAccent = parseHexColorOrNull(accentColorHex)
    val context = LocalContext.current

    val colorScheme = when {
        customAccent != null -> if (darkTheme) buildDarkScheme(customAccent) else buildLightScheme(customAccent)
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            if (darkTheme) {
                dynamicDarkColorScheme(context).copy(
                    background = PataColors.DarkBackground,
                    surface = PataColors.DarkCardSurface,
                    surfaceVariant = PataColors.DarkNavSurface
                )
            } else {
                dynamicLightColorScheme(context).copy(
                    background = PataColors.LightBackground,
                    surface = PataColors.LightCardSurface,
                    surfaceVariant = PataColors.LightNavSurface
                )
            }
        }
        else -> if (darkTheme) {
            buildDarkScheme(PataColors.PresetAccentTeal)
        } else {
            buildLightScheme(PataColors.PresetAccentTeal)
        }
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = PataTypography,
        content = content
    )
}
