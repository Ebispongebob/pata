package com.pata.android.ui.theme

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * 啪嗒品牌三层卡片 Logo 矢量占位组件（D21）：
 * 粉紫色底层 + 橙黄色中层 + 白色翻折顶层 + 右上角三道黄色光芒。
 */
@Composable
fun PataLogo(
    modifier: Modifier = Modifier,
    size: Dp = 28.dp
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val radius = CornerRadius(w * 0.08f, h * 0.08f)

        // 粉紫色底层卡片（轻微旋转）
        rotate(degrees = -10f, pivot = Offset(w * 0.5f, h * 0.58f)) {
            drawRoundRect(
                color = PataColors.LogoBottomCard,
                topLeft = Offset(w * 0.18f, h * 0.30f),
                size = Size(w * 0.56f, h * 0.54f),
                cornerRadius = radius
            )
        }

        // 橙黄色中层卡片
        rotate(degrees = -3f, pivot = Offset(w * 0.5f, h * 0.55f)) {
            drawRoundRect(
                color = PataColors.LogoMiddleCard,
                topLeft = Offset(w * 0.16f, h * 0.28f),
                size = Size(w * 0.56f, h * 0.54f),
                cornerRadius = radius
            )
        }

        // 白色翻折顶层卡片
        val topCard = Path().apply {
            moveTo(w * 0.22f, h * 0.22f)
            lineTo(w * 0.62f, h * 0.22f)
            lineTo(w * 0.74f, h * 0.34f)
            lineTo(w * 0.74f, h * 0.76f)
            lineTo(w * 0.22f, h * 0.76f)
            close()
        }
        drawPath(path = topCard, color = PataColors.LogoTopCard)

        // 翻折角阴影
        val fold = Path().apply {
            moveTo(w * 0.62f, h * 0.22f)
            lineTo(w * 0.62f, h * 0.34f)
            lineTo(w * 0.74f, h * 0.34f)
            close()
        }
        drawPath(path = fold, color = Color(0xFFE4E7E3))

        // 右上角三道黄色光芒
        val stroke = w * 0.05f
        drawLine(
            color = PataColors.LogoSpark,
            start = Offset(w * 0.74f, h * 0.20f),
            end = Offset(w * 0.85f, h * 0.11f),
            strokeWidth = stroke,
            cap = StrokeCap.Round
        )
        drawLine(
            color = PataColors.LogoSpark,
            start = Offset(w * 0.80f, h * 0.29f),
            end = Offset(w * 0.92f, h * 0.24f),
            strokeWidth = stroke,
            cap = StrokeCap.Round
        )
        drawLine(
            color = PataColors.LogoSpark,
            start = Offset(w * 0.65f, h * 0.15f),
            end = Offset(w * 0.69f, h * 0.05f),
            strokeWidth = stroke,
            cap = StrokeCap.Round
        )
    }
}
