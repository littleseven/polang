package com.mamba.picme.features.chat.openui

import org.junit.Assert.assertEquals
import org.junit.Test

class OpenUiChartAccessibilityTest {
    @Test
    fun `summary contains title labels and real values`() {
        assertEquals(
            "按月新增, 1月 12, 2月 3.5",
            openUiChartSummary("按月新增", listOf("1月", "2月"), listOf(12.0, 3.5)),
        )
    }

    @Test
    fun `summary handles empty data and null values`() {
        assertEquals("", openUiChartSummary(null, emptyList(), emptyList()))
        assertEquals("趋势", openUiChartSummary("趋势", listOf("A"), listOf(null)))
    }
}
