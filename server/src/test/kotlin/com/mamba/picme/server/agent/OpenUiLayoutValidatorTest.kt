package com.mamba.picme.server.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * OpenUI 布局结构门禁测试：R1~R4 规则 + ChartGrid + 黄金程序零误伤 + 节点数护栏。
 */
class OpenUiLayoutValidatorTest {

    @Test
    fun `all golden programs pass layout gate`() {
        listOf(
            OpenUiPromptAssets.GOLDEN_STATS_PROGRAM,
            OpenUiPromptAssets.GOLDEN_MIXED_PROGRAM,
            OpenUiPromptAssets.GOLDEN_INTERACTIVE_PROGRAM,
            OpenUiPromptAssets.GOLDEN_REPORT_PROGRAM,
            OpenUiPromptAssets.GOLDEN_STAT_TILE_PROGRAM,
            OpenUiPromptAssets.GOLDEN_LAYOUT_PROGRAM,
            OpenUiPromptAssets.GOLDEN_PHOTO_TEXT_PROGRAM,
            OpenUiPromptAssets.GOLDEN_CLASSIC_PROGRAM,
            OpenUiPromptAssets.GOLDEN_PHOTO_PROGRAM,
            OpenUiPromptAssets.GOLDEN_COMPARE_PROGRAM,
            OpenUiPromptAssets.GOLDEN_TIMELINE_PROGRAM,
            OpenUiPromptAssets.GOLDEN_FOLLOWUP_PROGRAM,
            OpenUiPromptAssets.GOLDEN_ALBUM_STATS,
        ).forEach { golden ->
            assertEquals(golden, emptyList<String>(), OpenUiLayoutValidator.validate(golden))
        }
    }

    @Test
    fun `r1 to r4 and chartgrid rules enforce layout constraints`() {
        // Valid boundaries
        listOf(
            "root = Card([Card([Text(\"ok\")])])",
            "root = Card([Row([Column([Row([Column([Text(\"合法\")])])])])])",
            "root = Card([ChartGrid([BarChart(\"a\", []), PieChart(\"b\", [])])])",
        ).forEach { ok ->
            assertEquals("应放行: $ok", emptyList<String>(), OpenUiLayoutValidator.validate(ok))
        }

        // R1 triple card & 5-level container chain + SUBHEAD Text wording
        val cardDepth = OpenUiLayoutValidator.validate("root = Card([Card([Card([Text(\"c\")])])])")
            .single { it.contains("Card 嵌套") }
        assertTrue(cardDepth.contains("内层分区用 Text(\"分区标题\", \"SUBHEAD\")"))
        assertTrue(cardDepth.contains("CardHeader 只用于带尾部动作位的分组标题"))
        assertTrue(!cardDepth.contains("内层分区用 CardHeader"))

        val chain = OpenUiLayoutValidator.validate("root = Card([Row([Column([Row([Column([Row([Text(\"深\")])])])])])])")
            .single { it.contains("容器嵌套链") }
        assertTrue(chain.contains("用平铺 + Text(\"分区标题\", \"SUBHEAD\") 分区替代层层包裹"))
        assertTrue(!chain.contains("CardHeader(\"分区标题\")"))

        // R2, R3, R4, ChartGrid violations
        val violations = listOf(
            "r2 duplicate Banner" to ("root = Card([Banner(\"a\"), Banner(\"b\")])" to "Banner"),
            "r3 chart beside sibling" to ("root = Card([Row([BarChart(\"t\", []), Text(\"侧栏\")])])" to "图表不可横向分栏"),
            "r4 grid of images" to ("root = Card([Grid([Image(photos[0].id), Image(photos[1].id)], columns = 2)])" to "PhotoGrid"),
            "chartgrid non-chart" to ("root = Card([ChartGrid([BarChart(\"a\", []), Text(\"混入\")])])" to "ChartGrid 只装图表"),
        )
        violations.forEach { (label, pair) ->
            val actual = OpenUiLayoutValidator.validate(pair.first)
            assertTrue("[$label] 实际：$actual", actual.any { it.contains(pair.second) })
        }
    }

    @Test
    fun `node count guard enforces exact boundary at sixty`() {
        val atLimit = "root = Card([" + (1..59).joinToString(", ") { "Text(\"$it\")" } + "])"
        assertEquals(emptyList<String>(), OpenUiLayoutValidator.validate(atLimit))

        val overLimit = "root = Card([" + (1..61).joinToString(", ") { "Text(\"$it\")" } + "])"
        assertTrue(OpenUiLayoutValidator.validate(overLimit).any { it.contains("组件节点") })
    }
}
