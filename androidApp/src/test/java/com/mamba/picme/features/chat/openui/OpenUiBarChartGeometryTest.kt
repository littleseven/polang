package com.mamba.picme.features.chat.openui

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenUiBarChartGeometryTest {

    @Test
    fun `bar height scaling label thinning and selection dimming contracts`() {
        val plotHeight = OpenUiCardTokens.barPlotHeight
        assertEquals(plotHeight, barChartBarHeight(count = 1, maxCount = 1))
        assertEquals(plotHeight, barChartBarHeight(count = 10, maxCount = 10))
        assertEquals(42.dp, barChartBarHeight(count = 5, maxCount = 10))
        assertEquals(21.dp, barChartBarHeight(count = 1, maxCount = 4))
        assertEquals(0.dp, barChartBarHeight(count = 0, maxCount = 10))
        assertEquals(0.dp, barChartBarHeight(count = -3, maxCount = 10))
        assertEquals(plotHeight, barChartBarHeight(count = 1, maxCount = 0))

        mapOf(1 to 1, 12 to 1, 13 to 2, 16 to 2, 17 to 3, 24 to 3, 80 to 10).forEach { (buckets, expected) ->
            assertEquals("buckets=$buckets", expected, barChartLabelInterval(bucketCount = buckets))
        }

        assertFalse(isBarChartBarDimmed(isSelected = false, hasSelection = false))
        assertFalse(isBarChartBarDimmed(isSelected = true, hasSelection = true))
        assertTrue(isBarChartBarDimmed(isSelected = false, hasSelection = true))
        assertFalse(isBarChartBarDimmed(isSelected = true, hasSelection = false))

        assertFalse(hasBarChartSelection(selected = null, labels = listOf("1月", "2月")))
        listOf("1月", "2月", "3月").forEach { sel ->
            assertTrue(hasBarChartSelection(selected = sel, labels = listOf("1月", "2月", "3月")))
        }
        assertFalse(hasBarChartSelection(selected = "去年11月", labels = listOf("1月", "2月", "3月")))
        assertFalse(hasBarChartSelection(selected = "1月", labels = emptyList()))
        assertFalse(hasBarChartSelection(selected = "", labels = listOf("1月", "2月")))
    }

    private fun inset(index: Int, count: Int, column: Float = 20f, label: Float = 68f, gap: Float = 6f): Float =
        barChartLabelEdgeInset(index = index, bucketCount = count, columnWidth = column, labelWidth = label, gap = gap)

    @Test
    fun `thinned edge labels inset on narrow columns and stay centered on wide or out-of-range`() {
        assertEquals(24f, inset(index = 0, count = 14), 0.001f)
        assertEquals(0f, inset(index = 1, count = 14), 0.001f)
        assertEquals(0f, inset(index = 6, count = 14), 0.001f)
        assertEquals(0f, inset(index = 12, count = 14), 0.001f)
        assertEquals(-24f, inset(index = 13, count = 14), 0.001f)

        assertEquals(28f, inset(index = 0, count = 80, column = 12f), 0.001f)
        assertEquals(10f, inset(index = 1, count = 80, column = 12f), 0.001f)
        assertEquals(0f, inset(index = 2, count = 80, column = 12f), 0.001f)
        assertEquals(-28f, inset(index = 79, count = 80, column = 12f), 0.001f)

        assertEquals(0f, inset(index = 0, count = 14, column = 68f), 0.001f)
        assertEquals(0f, inset(index = 13, count = 14, column = 90f), 0.001f)
        assertEquals(0f, inset(index = 0, count = 0, column = 12f), 0.001f)
        assertEquals(0f, inset(index = 14, count = 14, column = 12f), 0.001f)
    }
}
