package com.mamba.picme.agent.core.inference.remote.prompt

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * [ChatPromptRules] 分节结构单测：锁死规则节集合、首尾空白不变量与拼装顺序。
 */
class ChatPromptRulesTest {

    @Test
    fun `sections have unique ids trimmed non-blank bodies and render in declared order`() {
        val expectedIds = listOf(
            "chart_rules",
            "gallery_script_overview",
            "memory_tools",
            "capability_dispatch",
            "chart_tool_note",
            "html_card_rules",
            "script_vs_tool",
            "browser_rules",
            "image_edit",
            "refinement_rules",
            "convergence_rules",
        )
        val ids = ChatPromptRules.sections.map { it.id }
        assertEquals(expectedIds, ids)
        assertEquals(ids.size, ids.toSet().size)

        ChatPromptRules.sections.forEach { section ->
            assertTrue(section.body.isNotBlank(), "section ${section.id} body must not be blank")
            assertFalse(section.body.startsWith("\n"), "section ${section.id} must not start with newline")
            assertFalse(section.body.endsWith("\n"), "section ${section.id} must not end with newline")
        }

        val rendered = ChatPromptRules.render()
        assertEquals(ChatPromptRules.sections.joinToString("\n\n") { it.body }, rendered)
        assertFalse(rendered.endsWith("\n"))
    }

    @Test
    fun `photo browsing never instructs the model to render html`() {
        val rendered = ChatPromptRules.render()
        assertFalse(rendered.contains("看照片的交付物是 render_html"))
        assertFalse(rendered.contains("看照片/图集 → render_html"))
    }
}
