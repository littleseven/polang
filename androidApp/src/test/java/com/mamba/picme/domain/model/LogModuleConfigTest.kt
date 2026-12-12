package com.mamba.picme.domain.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LogModuleConfigTest {

    @Test
    fun `LogModule resolves chat tags and LogModuleConfig toggles enablement`() {
        assertEquals(LogModule.CHAT, LogModule.fromTag("ChatViewModel"))
        assertEquals(LogModule.CHAT, LogModule.fromTag("ChatScreen"))

        val config = LogModuleConfig.default()
        assertTrue(config.isEnabled(LogModule.CHAT))
        assertTrue(config.isTagEnabled("ChatViewModel"))
        assertFalse(config.toggle(LogModule.CHAT, false).isTagEnabled("ChatViewModel"))
    }
}
