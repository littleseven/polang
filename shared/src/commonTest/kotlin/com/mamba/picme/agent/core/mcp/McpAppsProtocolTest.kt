package com.mamba.picme.agent.core.mcp

import com.mamba.picme.domain.chat.McpAppDisplayMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

class McpAppsProtocolTest {
    @Test
    fun toolInputAndResultWaitForInitializedAndArriveOnceInOrder() {
        val protocol = protocol()

        protocol.onMessage(json("""{"jsonrpc":"2.0","id":1,"method":"ui/initialize","params":{"appCapabilities":{"availableDisplayModes":["inline","fullscreen"]}}}"""))
        assertTrue(protocol.outbound.none { it is McpAppEffect.SendToView && it.message.stringOrNull("method") == "ui/notifications/tool-input" })

        protocol.onMessage(json("""{"jsonrpc":"2.0","method":"ui/notifications/initialized"}"""))
        protocol.onMessage(json("""{"jsonrpc":"2.0","method":"ui/notifications/initialized"}"""))

        val methods = protocol.outbound.filterIsInstance<McpAppEffect.SendToView>().mapNotNull { it.message.stringOrNull("method") }
        assertEquals(listOf("ui/notifications/tool-input", "ui/notifications/tool-result"), methods)
    }

    @Test
    fun sizeAndDisplayModeAreClampedToHostCapabilities() {
        val protocol = protocol()
        protocol.onMessage(json("""{"jsonrpc":"2.0","id":1,"method":"ui/initialize","params":{"appCapabilities":{"availableDisplayModes":["inline","fullscreen"]}}}"""))

        protocol.onMessage(json("""{"jsonrpc":"2.0","method":"ui/notifications/size-changed","params":{"height":5000}}"""))
        protocol.onMessage(json("""{"jsonrpc":"2.0","id":2,"method":"ui/request-display-mode","params":{"mode":"pip"}}"""))
        protocol.onMessage(json("""{"jsonrpc":"2.0","id":3,"method":"ui/request-display-mode","params":{"mode":"fullscreen"}}"""))

        assertEquals(1200, protocol.outbound.filterIsInstance<McpAppEffect.Resize>().single().heightPx)
        assertEquals(listOf(McpAppDisplayMode.INLINE, McpAppDisplayMode.FULLSCREEN), protocol.outbound.filterIsInstance<McpAppEffect.SetDisplayMode>().map { it.mode })
    }

    @Test
    fun displayModeRequestWithoutDeclaredModesUsesHostDecision() {
        val protocol = protocol()
        protocol.onMessage(json("""{"jsonrpc":"2.0","id":1,"method":"ui/initialize","params":{"appCapabilities":{}}}"""))

        protocol.onMessage(json("""{"jsonrpc":"2.0","id":2,"method":"ui/request-display-mode","params":{"mode":"fullscreen"}}"""))

        assertEquals(McpAppDisplayMode.FULLSCREEN, protocol.outbound.filterIsInstance<McpAppEffect.SetDisplayMode>().single().mode)
    }

    @Test
    fun openLinkOnlyAllowsWebUrlsAndUnsupportedToolsAreRejected() {
        val protocol = protocol()

        protocol.onMessage(json("""{"jsonrpc":"2.0","id":4,"method":"ui/open-link","params":{"url":"https://weather.com"}}"""))
        protocol.onMessage(json("""{"jsonrpc":"2.0","id":5,"method":"ui/open-link","params":{"url":"file:///private"}}"""))
        protocol.onMessage(json("""{"jsonrpc":"2.0","id":6,"method":"tools/call","params":{"name":"other"}}"""))
        protocol.onMessage(json("""{"jsonrpc":"2.0","id":7,"method":"ui/open-link","params":{"url":"http://127.0.0.1/admin"}}"""))
        protocol.onMessage(json("""{"jsonrpc":"2.0","id":8,"method":"ui/open-link","params":{"url":"https://user@evil.test"}}"""))
        protocol.onMessage(json("""{"jsonrpc":"2.0","id":9,"method":"ui/open-link","params":{"url":"https://localhost/admin"}}"""))
        protocol.onMessage(json("""{"jsonrpc":"2.0","id":10,"method":"ui/open-link","params":{"url":"https://evil.invalid/phish"}}"""))
        protocol.onMessage(json("""{"jsonrpc":"2.0","id":11,"method":"ui/open-link","params":{"url":"https://gallery.polang.invalid/regions/cell:100:200"}}"""))

        assertEquals(
            listOf("https://weather.com", "https://gallery.polang.invalid/regions/cell:100:200"),
            protocol.outbound.filterIsInstance<McpAppEffect.OpenLink>().map { it.url },
        )
        assertEquals(listOf("5", "6", "7", "8", "9", "10"), protocol.outbound.filterIsInstance<McpAppEffect.Reject>().map { it.id.toString() })
    }

    @Test
    fun stringJsonRpcIdsAndRealToolCallIdArePreserved() {
        val protocol = protocol()

        protocol.onMessage(json("""{"jsonrpc":"2.0","id":"init-1","method":"ui/initialize","params":{}}"""))
        protocol.onMessage(json("""{"jsonrpc":"2.0","id":"ping-1","method":"ping"}"""))

        val responses = protocol.outbound.filterIsInstance<McpAppEffect.SendToView>().map { it.message }
        assertEquals("init-1", responses[0].string("id"))
        assertEquals("tool-call-1", responses[0].jsonObject("result").jsonObject("hostContext")
            .jsonObject("toolInfo").string("id"))
        assertEquals("ping-1", responses[1].string("id"))
    }

    private fun protocol(): McpAppsProtocol {
        val tool = McpTool(name = "show_map", description = "map", inputSchema = JsonObject(emptyMap()))
        return McpAppsProtocol(
            tool = tool,
            arguments = json("""{"layer":"all"}"""),
            result = json("""{"content":[{"type":"text","text":"sunny"}]}"""),
            toolCallId = "tool-call-1",
        )
    }
}

private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject
