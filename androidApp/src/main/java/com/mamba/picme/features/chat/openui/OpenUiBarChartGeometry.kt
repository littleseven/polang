package com.mamba.picme.features.chat.openui

import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/**
 * 柱状图几何 / 柱态助手（自 features.chat.a2ui.PolangBarChartComponent 迁入，2026-11-05 A2UI 退役；
 * OpenUI BarChart/ColumnChart 渲染器共用，行为与旧 A2UI 侧逐项对齐）。
 */

/**
 * 柱高公式（2026-10-24 标签裁剪事故修复）：满高柱 = 绘图区高，标签预留高不计入柱高。
 * 内层 Column = 柱 Box + 轴标签，Row 定高「绘图区高 + `A2uiCardTokens.barLabelHeight`」——柱若顶满
 * 整个 Row 高，标签会被挤出 Row 边界裁掉（单桶图退化为无标签纯色块）。柱高只占绘图区后
 * 柱+标签恒不超高，任何桶的标签都可见。
 *
 * v14（2026-11-29，spec《openui-card-refinement-design》§4 BarChart（单系列））：绘图区高改由
 * [OpenUiCardTokens.barPlotHeight]（72dp）定义，不再从 A2UI 的 barAreaHeight（120dp）减标签带推出
 * （原 100dp）；调用侧 Row 高须同步取 barLabelHeight + barPlotHeight（120 → 92dp）。只服务单系列
 * buckets 形态（OpenUiBarChart）——多系列 / 官方形态（OpenUiSeriesBarChart）仍走 A2uiCardTokens 不变。
 */
internal fun barChartBarHeight(count: Int, maxCount: Int): Dp {
    val plotHeight = OpenUiCardTokens.barPlotHeight
    return plotHeight * count.coerceAtLeast(0) / maxCount.coerceAtLeast(1)
}

/**
 * 单系列柱压暗判定（v14 spec §10 D1：柱色统一 colorScheme.primary，选中态只靠未选中柱压暗区分，
 * 不再整图压暗）：无选中态（[hasSelection] = false）全部实色；有选中态时仅未选中柱压到
 * `OpenUiCardTokens.barUnselectedAlpha`（v16：0.30）。纯函数供单测钉住；颜色本身由渲染侧取主题 primary。
 */
internal fun isBarChartBarDimmed(isSelected: Boolean, hasSelection: Boolean): Boolean = hasSelection && !isSelected

/**
 * 单系列柱图「有无选中态」判定（v14 评审修复 B）：[selected] 非空**且命中任一桶标签**才算有选中态。
 * 失配的 selected（state 残留 / LLM 预选写错 / 桶集换掉）原按 `!= null` 判有选中态 → 没有一根柱
 * isSelected、整图全部压暗；现在视同无选中，全部实色。纯函数供单测钉住；调用侧把结果喂
 * [isBarChartBarDimmed] 的 hasSelection。
 */
internal fun hasBarChartSelection(selected: String?, labels: List<String>): Boolean =
    selected != null && labels.any { label -> label == selected }

/**
 * 标签抽稀间隔（2026-10-24 all_years 事故修复）：桶数超过 [MAX_UNTHINNED_LABELS] 后按
 * 「可见标签 ≤ [MAX_VISIBLE_LABELS]」取间隔，每第 N 桶才渲染标签（选中桶恒显示）。
 * 12 桶及以内（典型单年逐月图）行为不变；80 桶（全部年份逐月）从 80 坨叠字降到 8 个标签。
 */
internal fun barChartLabelInterval(bucketCount: Int): Int {
    if (bucketCount <= MAX_UNTHINNED_LABELS) return 1
    return (bucketCount + MAX_VISIBLE_LABELS - 1) / MAX_VISIBLE_LABELS
}

private const val MAX_UNTHINNED_LABELS = 12
private const val MAX_VISIBLE_LABELS = 8

/** 桶数阈值：超过后柱区切横滑（weight 分列在时间距吃光宽度后会归零——2026-10-24 all_years 二次事故）。 */
internal const val BAR_CHART_SCROLL_THRESHOLD = 24

/** 横滑模式单柱宽（间距仍走 token barGap）。 */
internal val BAR_CHART_SCROLL_BAR_WIDTH = 12.dp

/** 抽稀标签定宽：抽稀位邻居是空占位，宽出部分不重叠；不折行防逐字竖排。 */
internal val BAR_CHART_LABEL_WIDTH = 68.dp

/**
 * 抽稀轴标签的边界内收量（v14 评审修复，px 纯函数）：定宽 [BAR_CHART_LABEL_WIDTH] 的标签居中在
 * [columnWidth] 宽的桶列上，列宽不足时左右各溢出 (labelWidth − columnWidth) / 2；第 [index] 列到图表
 * 左 / 右边界的距离分别是 index × (columnWidth + gap) / (bucketCount − 1 − index) × 同值，溢出超出该
 * 距离的部分即越界量。返回标签相对桶列中心的水平平移：正值右移（首侧标签起点收进左边界）、负值
 * 左移（末侧标签终点收进右边界）、中间标签 0 保持居中；索引越界 / 无桶返回 0。
 */
internal fun barChartLabelEdgeInset(index: Int, bucketCount: Int, columnWidth: Float, labelWidth: Float, gap: Float): Float {
    if (bucketCount <= 0 || index !in 0 until bucketCount) return 0f
    val sideOverflow = ((labelWidth - columnWidth) / 2f).coerceAtLeast(0f)
    val stride = columnWidth + gap
    val startOverflow = (sideOverflow - index * stride).coerceAtLeast(0f)
    val endOverflow = (sideOverflow - (bucketCount - 1 - index) * stride).coerceAtLeast(0f)
    return startOverflow - endOverflow
}

/**
 * 抽稀轴标签边界内收修饰符：读取所在桶列宽（Column 的 weight / 定宽经交叉轴 maxWidth 约束传给子级），
 * 按 [barChartLabelEdgeInset] 把标签向图表内侧平移。标签本体仍由 [BarChartBucketLabel] 的 requiredWidth
 * 定宽居中（列窄于标签时 requiredWidth 已向父级报列宽、把文字居中溢出），本修饰符只叠加平移，列宽
 * 无界时不平移。只接单系列柱图抽稀分支。
 */
internal fun Modifier.barChartEdgeLabelInset(index: Int, bucketCount: Int, gap: Dp): Modifier =
    layout { measurable, constraints ->
        val placeable = measurable.measure(constraints)
        val inset = if (constraints.hasBoundedWidth) {
            barChartLabelEdgeInset(
                index = index,
                bucketCount = bucketCount,
                columnWidth = constraints.maxWidth.toFloat(),
                labelWidth = BAR_CHART_LABEL_WIDTH.roundToPx().toFloat(),
                gap = gap.roundToPx().toFloat(),
            )
        } else {
            0f
        }
        val width = constraints.constrainWidth(placeable.width)
        val x = ((width - placeable.width) / 2f + inset).roundToInt()
        layout(width, placeable.height) {
            placeable.placeRelative(x = x, y = 0)
        }
    }

/**
 * 抽稀后的桶标签：定宽、单行、不折行、居中（柱列中心对齐由调用侧 Column 保证），超宽省略号
 * （maxLines = 1 + softWrap = false 下 Text 缺省 Clip 会把超宽标签硬切，如 2025-01 → 202）。
 * [color] 缺省 [Color.Unspecified] = Text 缺省色、[style] 缺省主题 labelSmall（多系列 / 官方形态沿用现状）；
 * v14 单系列柱图传轴标签同一字阶（CAPTION 12sp）与颜色（卡内次级色），不再与普通轴标签两种字阶并排。
 */
@Composable
internal fun BarChartBucketLabel(
    label: String,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    style: TextStyle = MaterialTheme.typography.labelSmall,
) {
    Text(
        text = label,
        style = style,
        color = color,
        modifier = modifier.requiredWidth(BAR_CHART_LABEL_WIDTH),
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Ellipsis,
        textAlign = TextAlign.Center,
    )
}
