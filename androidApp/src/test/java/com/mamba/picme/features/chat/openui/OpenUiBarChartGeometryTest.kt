package com.mamba.picme.features.chat.openui

import androidx.compose.ui.unit.dp
import com.mamba.picme.core.designsystem.A2uiCardTokens
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 单系列柱图几何 / 柱态纯函数钉值（v14 Task 6，2026-11-29，spec《openui-card-refinement-design》§4
 * 「BarChart（单系列）」+ §10 D1）：满高柱 = [OpenUiCardTokens.barPlotHeight]（72dp，原 barAreaHeight −
 * barLabelHeight = 100dp），轴标签带 [A2uiCardTokens.barLabelHeight] 不变（Row 高 = 轴标签带 + 柱区
 * 120 → 92dp，渲染侧取同一组 token）；抽稀规则 [barChartLabelInterval] 本批不动，一并钉住防回归；
 * 柱色统一 primary，选中态只压暗未选中柱（[isBarChartBarDimmed]）。皮肤本身（去柱道 / primary /
 * 次级色的取色）由 OpenUiBarChart 接线，真机截图验收。
 */
class OpenUiBarChartGeometryTest {

    @Test
    fun `tallest bar is barPlotHeight tall instead of barAreaHeight minus barLabelHeight`() {
        val plotHeight = OpenUiCardTokens.barPlotHeight
        assertEquals(72.dp, plotHeight)
        assertEquals(plotHeight, barChartBarHeight(count = 1, maxCount = 1))
        assertEquals(plotHeight, barChartBarHeight(count = 10, maxCount = 10))
    }

    @Test
    fun `bar height scales with the plot height and keeps the existing clamps`() {
        assertEquals(36.dp, barChartBarHeight(count = 5, maxCount = 10))
        assertEquals(18.dp, barChartBarHeight(count = 1, maxCount = 4))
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
        assertEquals(0.45f, A2uiCardTokens.barUnselectedAlpha, 0f)
    }

    @Test
    fun `bars are solid without a selection and only unselected bars dim with one`() {
        // 无选中态（spec §10 D1）：全部实色 primary，不再整图压暗（原色板蓝 × 0.45）
        assertFalse(isBarChartBarDimmed(isSelected = false, hasSelection = false))
        // 有选中态：选中柱实色、未选中柱压到 barUnselectedAlpha
        assertFalse(isBarChartBarDimmed(isSelected = true, hasSelection = true))
        assertTrue(isBarChartBarDimmed(isSelected = false, hasSelection = true))
    }
}
