package com.mamba.picme.features.chat.openui

import androidx.compose.ui.unit.dp
import com.mamba.picme.core.designsystem.A2uiCardTokens
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 单系列柱图几何 / 柱态纯函数钉值（v14 Task 6，2026-11-29，spec《openui-card-refinement-design》§4
 * 「BarChart（单系列）」+ §10 D1）：满高柱 = [OpenUiCardTokens.barPlotHeight]（v16 84dp，原 barAreaHeight −
 * barLabelHeight = 100dp），轴标签带 [A2uiCardTokens.barLabelHeight] 不变（Row 高 = 轴标签带 + 柱区
 * 120 → 92dp，渲染侧取同一组 token）；抽稀规则 [barChartLabelInterval] 本批不动，一并钉住防回归；
 * 柱色统一 primary，选中态只压暗未选中柱（[isBarChartBarDimmed]）；抽稀标签首尾越界内收量
 * [barChartLabelEdgeInset]（v14 评审修复）。皮肤本身（去柱道 / primary /
 * 次级色的取色）由 OpenUiBarChart 接线，真机截图验收。
 */
class OpenUiBarChartGeometryTest {

    @Test
    fun `tallest bar is barPlotHeight tall instead of barAreaHeight minus barLabelHeight`() {
        val plotHeight = OpenUiCardTokens.barPlotHeight
        assertEquals(84.dp, plotHeight)
        assertEquals(plotHeight, barChartBarHeight(count = 1, maxCount = 1))
        assertEquals(plotHeight, barChartBarHeight(count = 10, maxCount = 10))
    }

    @Test
    fun `bar height scales with the plot height and keeps the existing clamps`() {
        assertEquals(42.dp, barChartBarHeight(count = 5, maxCount = 10)) // 84dp × 1/2（v16）
        assertEquals(21.dp, barChartBarHeight(count = 1, maxCount = 4)) // 84dp × 1/4
        assertEquals(0.dp, barChartBarHeight(count = 0, maxCount = 10))
        // 负计数钳制为 0（渲染侧已钳，这里钉公式自身的防御）
        assertEquals(0.dp, barChartBarHeight(count = -3, maxCount = 10))
        // maxCount ≤ 0 视作 1（现状语义不变）
        assertEquals(OpenUiCardTokens.barPlotHeight, barChartBarHeight(count = 1, maxCount = 0))
    }

    @Test
    fun `label interval keeps the thinning rule unchanged`() {
        // ≤ 12 桶全显示
        assertEquals(1, barChartLabelInterval(bucketCount = 1))
        assertEquals(1, barChartLabelInterval(bucketCount = 12))
        // 超过 12 桶：ceil(n / 8)，可见标签 ≤ 8（all_years ~80 桶 → 8 个标签）
        assertEquals(2, barChartLabelInterval(bucketCount = 13))
        assertEquals(2, barChartLabelInterval(bucketCount = 16))
        assertEquals(3, barChartLabelInterval(bucketCount = 17))
        assertEquals(3, barChartLabelInterval(bucketCount = 24))
        assertEquals(10, barChartLabelInterval(bucketCount = 80))
    }

    @Test
    fun `bar corner radius label band and unselected alpha are pinned`() {
        assertEquals(4.dp, OpenUiCardTokens.barCornerRadius)
        assertEquals(20.dp, A2uiCardTokens.barLabelHeight)
        assertEquals(0.3f, OpenUiCardTokens.barUnselectedAlpha, 0f)
    }

    @Test
    fun `bars are solid without a selection and only unselected bars dim with one`() {
        // 无选中态（spec §10 D1）：全部实色 primary，不再整图压暗（原色板蓝 × 0.45）
        assertFalse(isBarChartBarDimmed(isSelected = false, hasSelection = false))
        // 有选中态：选中柱实色、未选中柱压到 barUnselectedAlpha
        assertFalse(isBarChartBarDimmed(isSelected = true, hasSelection = true))
        assertTrue(isBarChartBarDimmed(isSelected = false, hasSelection = true))
        // 名义选中（isSelected）但无有效选中态：不压暗——hasSelection 只在 selected 命中某桶时为 true，
        // 该组合在渲染侧不会出现，钉住 isBarChartBarDimmed 不自行推断选中态（v14 评审修复 B）
        assertFalse(isBarChartBarDimmed(isSelected = true, hasSelection = false))
    }

    // v14 评审修复 B（2026-11-29）：selected 非空但与任何桶标签都不匹配（state 残留 / LLM 预选写错 /
    // 桶集换掉）时，原 `selected != null` 即判有选中态 → 整图所有柱压暗、无一实色；改为命中任一桶才算
    @Test
    fun `bar chart has a selection only when selected matches a bucket label`() {
        // 无选中（selected 为 null）→ 无选中态
        assertFalse(hasBarChartSelection(selected = null, labels = listOf("1月", "2月")))
        // 命中某一桶（首桶 / 末桶 / 中间桶均可）→ 有选中态
        assertTrue(hasBarChartSelection(selected = "1月", labels = listOf("1月", "2月", "3月")))
        assertTrue(hasBarChartSelection(selected = "2月", labels = listOf("1月", "2月", "3月")))
        assertTrue(hasBarChartSelection(selected = "3月", labels = listOf("1月", "2月", "3月")))
        // 失效选中：selected 非空但不匹配任何桶 → 无选中态（整图不再压暗）
        assertFalse(hasBarChartSelection(selected = "去年11月", labels = listOf("1月", "2月", "3月")))
        // 防御：无桶 / 空串 selected 不算命中
        assertFalse(hasBarChartSelection(selected = "1月", labels = emptyList()))
        assertFalse(hasBarChartSelection(selected = "", labels = listOf("1月", "2月")))
    }

    // v14 评审修复（2026-11-29）：抽稀轴标签定宽 [BAR_CHART_LABEL_WIDTH] 居中在窄桶列上，左右各溢出
    // (68 − 列宽) / 2，首尾附近标签因此越出图表边界（14 桶样例首标签「去年11月」被卡左内边距裁掉）
    private fun inset(index: Int, count: Int, column: Float = 20f, label: Float = 68f, gap: Float = 6f): Float =
        barChartLabelEdgeInset(index = index, bucketCount = count, columnWidth = column, labelWidth = label, gap = gap)

    @Test
    fun `thinned edge labels shift inward by exactly the overflow and land on the chart bounds`() {
        // 14 桶非横滑：列宽 20px、barGap 6px → 步距 26px，标签两侧各溢出 24px
        val column = 20f
        val label = 68f
        val gap = 6f
        val stride = column + gap
        // 首标签：左侧溢出 24px → 右移 24px；内收后标签左缘恰在图表左边界（0）
        assertEquals(24f, inset(index = 0, count = 14), 0.001f)
        assertEquals(0f, 0 * stride + (column - label) / 2f + 24f, 0.001f)
        // 第二列起离左边界 ≥ 26px > 24px：不内收
        assertEquals(0f, inset(index = 1, count = 14), 0.001f)
        // 中间标签恒居中
        assertEquals(0f, inset(index = 6, count = 14), 0.001f)
        // 14 桶抽稀的末个可见标签在 index 12：离右边界 26px > 24px，不内收（与真机「贴到右缘」一致）
        assertEquals(0f, inset(index = 12, count = 14), 0.001f)
        // 末标签：右侧溢出 24px → 左移 24px（负值）；内收后标签右缘恰在图表右边界
        assertEquals(-24f, inset(index = 13, count = 14), 0.001f)
        val chartRight = 14 * column + 13 * gap
        assertEquals(chartRight, 13 * stride + (column + label) / 2f - 24f, 0.001f)
    }

    @Test
    fun `thinned edge labels inset deeper in scroll mode and not at all on wide columns`() {
        // 横滑模式列宽 12px → 溢出 28px、步距 18px：index 1 仍越界 10px → 内收 10px；index 2 起 0
        assertEquals(28f, inset(index = 0, count = 80, column = 12f), 0.001f)
        assertEquals(10f, inset(index = 1, count = 80, column = 12f), 0.001f)
        assertEquals(0f, inset(index = 2, count = 80, column = 12f), 0.001f)
        assertEquals(-28f, inset(index = 79, count = 80, column = 12f), 0.001f)
        // 列宽 ≥ 标签宽：无溢出，全部居中
        assertEquals(0f, inset(index = 0, count = 14, column = 68f), 0.001f)
        assertEquals(0f, inset(index = 13, count = 14, column = 90f), 0.001f)
        // 防御：无桶 / 索引越界不内收
        assertEquals(0f, inset(index = 0, count = 0, column = 12f), 0.001f)
        assertEquals(0f, inset(index = 14, count = 14, column = 12f), 0.001f)
    }
}
