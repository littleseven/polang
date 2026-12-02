package com.mamba.picme.features.common.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.Dp

/**
 * Ardot 线性图标构造 helper（IconSet 自定义线性图标；底栏 `MainNavIcons` 与顶栏 `TopBarIcons` 共用）。
 * 路径来自 Ardot `export_nodes` SVG 按**实例尺寸**平移归一后的绝对坐标，描边 1.6 已转轮廓填充；
 * SVG `<circle stroke>` 用贝塞尔近似圆 + 1.6 描边。视口与默认尺寸均为调用方传入的 [size]
 * （图标实例放大时整体缩放而描边保持 1.6，须按新尺寸重导出，不能只改渲染尺寸）。单色黑填充，
 * 颜色由调用方 tint 决定。
 */
internal const val LINE_ICON_STROKE_WIDTH = 1.6f
private const val CIRCLE_KAPPA = 0.552284749831f

internal fun lineIcon(name: String, size: Dp, block: ImageVector.Builder.() -> Unit): ImageVector =
    ImageVector.Builder(
        name = name,
        defaultWidth = size,
        defaultHeight = size,
        viewportWidth = size.value,
        viewportHeight = size.value,
    ).apply(block).build()

internal fun ImageVector.Builder.fillPath(data: String) {
    addPath(pathData = addPathNodes(data), fill = SolidColor(Color.Black))
}

/** SVG `<circle stroke>` 等价：四次贝塞尔近似圆 + 设计稿描边值。 */
internal fun ImageVector.Builder.strokeCircle(cx: Float, cy: Float, r: Float) {
    val k = CIRCLE_KAPPA * r
    addPath(
        fill = null,
        stroke = SolidColor(Color.Black),
        strokeLineWidth = LINE_ICON_STROKE_WIDTH,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round,
        pathData = addPathNodes(
            "M${cx + r},${cy} C${cx + r},${cy + k} ${cx + k},${cy + r} ${cx},${cy + r} " +
                "C${cx - k},${cy + r} ${cx - r},${cy + k} ${cx - r},${cy} " +
                "C${cx - r},${cy - k} ${cx - k},${cy - r} ${cx},${cy - r} " +
                "C${cx + k},${cy - r} ${cx + r},${cy - k} ${cx + r},${cy} Z",
        ),
    )
}
