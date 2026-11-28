package com.mamba.picme.features.chat.openui

import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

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
 * `A2uiCardTokens.barUnselectedAlpha`。纯函数供单测钉住；颜色本身由渲染侧取主题 primary。
 */
internal fun isBarChartBarDimmed(isSelected: Boolean, hasSelection: Boolean): Boolean = hasSelection && !isSelected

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
 * 抽稀后的桶标签：定宽、单行、不折行、居中（柱列中心对齐由调用侧 Column 保证）。
 * [color] 缺省 [Color.Unspecified] = Text 缺省色（多系列 / 官方形态沿用现状）；v14 单系列柱图卡内传次级色。
 */
@Composable
internal fun BarChartBucketLabel(label: String, modifier: Modifier = Modifier, color: Color = Color.Unspecified) {
    Text(
        text = label,
        style = MaterialTheme.typography.labelSmall,
        color = color,
        modifier = modifier.requiredWidth(BAR_CHART_LABEL_WIDTH),
        maxLines = 1,
        softWrap = false,
        textAlign = TextAlign.Center,
    )
}
