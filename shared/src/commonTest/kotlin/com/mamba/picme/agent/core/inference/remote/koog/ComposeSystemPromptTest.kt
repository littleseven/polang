package com.mamba.picme.agent.core.inference.remote.koog

import com.mamba.picme.agent.core.inference.remote.tool.MemoryContextProvider
import kotlin.test.Test
import kotlin.test.assertEquals

class ComposeSystemPromptTest {

    @Test
    fun `composeSystemPrompt appends only non-blank memory snapshots`() {
        assertEquals("BASE", composeSystemPrompt("BASE", null))
        assertEquals("BASE", composeSystemPrompt("BASE", stub("")))
        assertEquals("BASE", composeSystemPrompt("BASE", stub("   ")))
        assertEquals("BASE\n\nMEM", composeSystemPrompt("BASE", stub("MEM")))
    }

    private fun stub(value: String): MemoryContextProvider = object : MemoryContextProvider {
        override fun snapshot(): String = value
    }
}
