package com.mamba.picme.features.settings

import com.mamba.picme.data.remote.mcp.McpEndpointPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class McpServerSettingsReducerTest {
    @Test
    fun endpointPolicyAllowsWeatherSgAndDebugLoopbackOnly() {
        assertTrue(McpEndpointPolicy.isAllowed("https://weathersg.sausheong.dev/mcp", debug = false))
        assertFalse(McpEndpointPolicy.isAllowed("http://example.com/mcp", debug = false))
        assertFalse(McpEndpointPolicy.isAllowed("https://user:secret@example.com/mcp", debug = false))
        assertTrue(McpEndpointPolicy.isAllowed("http://127.0.0.1:3001/mcp", debug = true))
    }

    @Test
    fun connectLifecycleExposesBusyAndErrorStates() {
        val initial = McpServerConnectionUiState()
        val connecting = McpServerSettingsReducer.started(initial)
        val connected = McpServerSettingsReducer.succeeded(connecting)
        val failed = McpServerSettingsReducer.failed(connecting, "HTTP 401")

        assertTrue(connecting.connecting)
        assertNull(connecting.error)
        assertFalse(connected.connecting)
        assertEquals("HTTP 401", failed.error)
        assertFalse(failed.connecting)
    }
}
