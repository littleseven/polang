package com.mamba.picme.features.chat.openui

import com.mamba.picme.domain.chat.openui.OpenUiAction
import com.mamba.picme.domain.chat.openui.OpenUiValue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenUiLabeledActionTest {

    @Test
    fun `labeledActionsOrDefault prefers explicit action and synthesizes ToAssistant fallback`() {
        assertTrue(labeledActionsOrDefault(null, "最近月份", emptyList()).isEmpty())

        val explicit = listOf(OpenUiAction("Set", listOf(OpenUiValue.Str("x")), target = "s"))
        assertEquals(explicit, labeledActionsOrDefault("查看全部", "最近月份", explicit))

        val withTitle = labeledActionsOrDefault("查看全部", "最近月份", emptyList())
        assertEquals(1, withTitle.size)
        assertEquals("ToAssistant", withTitle[0].name)
        assertEquals("查看全部：最近月份", (withTitle[0].args[0] as OpenUiValue.Str).v)

        val bare = labeledActionsOrDefault("查看全部", null, emptyList())
        assertEquals("查看全部", (bare[0].args[0] as OpenUiValue.Str).v)
    }
}
