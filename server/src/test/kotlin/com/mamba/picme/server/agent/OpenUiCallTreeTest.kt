package com.mamba.picme.server.agent

import com.mamba.picme.domain.chat.openui.OpenUiCallTree
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenUiCallTreeTest {

    @Test
    fun `parses nested calls, spans, comments, whitespace before paren, and all golden programs`() {
        val program = """
            photos = Query("local_handle", { handle: "local://scan/f9d33db29ed6#photos" }, [])
            root = Card([Text("标题", "HEADLINE"),
                Row([Image(photos[0].id), Column([Text("海边日落"), Text("2026-07-18", "CAPTION")])],
                    weights = [1, 2], align = "center")])
        """.trimIndent()
        val roots = OpenUiCallTree.parse(program)!!
        assertEquals(listOf("Query", "Card"), roots.map { it.name })
        val card = roots.last()
        assertEquals(listOf("Text", "Row"), OpenUiCallTree.componentChildren(card).map { it.name })
        assertEquals('C', program[card.spanStart])
        assertEquals(')', program[card.spanEnd - 1])
        assertEquals('(', program[card.argsStart - 1])
        assertEquals(')', program[card.argsEnd])
        assertEquals(listOf("Image", "Column"), OpenUiCallTree.componentChildren(OpenUiCallTree.componentChildren(card).last()).map { it.name })

        val actionCard = OpenUiCallTree.parse("root = Card([Button(\"查看\", @OpenUrl(\"https://x.com\")), Text(\"hi\")])")!!.last()
        assertEquals(listOf("Button", "Text"), OpenUiCallTree.componentChildren(actionCard).map { it.name })

        val commentCard = OpenUiCallTree.parse("root = Card([Text(\"a\"), // )\nText(\"b\") # )\n])")!!.last()
        assertEquals(listOf("Text", "Text"), OpenUiCallTree.componentChildren(commentCard).map { it.name })

        val spaced = "root = Card ([Text(\"a\")])"
        val spacedCard = OpenUiCallTree.parse(spaced)!!.last()
        assertEquals('C', spaced[spacedCard.spanStart])
        assertEquals('T', spaced[OpenUiCallTree.componentChildren(spacedCard).first().spanStart])
        assertEquals(')', spaced[spacedCard.spanEnd - 1])

        listOf(
            OpenUiPromptAssets.GOLDEN_STATS_PROGRAM,
            OpenUiPromptAssets.GOLDEN_MIXED_PROGRAM,
            OpenUiPromptAssets.GOLDEN_INTERACTIVE_PROGRAM,
            OpenUiPromptAssets.GOLDEN_REPORT_PROGRAM,
            OpenUiPromptAssets.GOLDEN_STAT_TILE_PROGRAM,
            OpenUiPromptAssets.GOLDEN_PHOTO_TEXT_PROGRAM,
            OpenUiPromptAssets.GOLDEN_LAYOUT_PROGRAM,
            OpenUiPromptAssets.GOLDEN_CLASSIC_PROGRAM,
            OpenUiPromptAssets.GOLDEN_PHOTO_PROGRAM,
            OpenUiPromptAssets.GOLDEN_COMPARE_PROGRAM,
            OpenUiPromptAssets.GOLDEN_TIMELINE_PROGRAM,
            OpenUiPromptAssets.GOLDEN_ALBUM_STATS,
        ).forEach { golden ->
            assertTrue(golden, OpenUiCallTree.parse(golden) != null)
        }
    }

    @Test
    fun `returns null on unbalanced or unterminated programs`() {
        listOf(
            "root = Card([Text(\"截断\"",
            "root = Card([Text(\"未闭串\\\")])",
            "root = Card([foo(1), Text(\"a\")",
            ") root = Card([Text(\"a\")])",
        ).forEach { bad ->
            assertNull("应返回 null: $bad", OpenUiCallTree.parse(bad))
        }
    }
}
