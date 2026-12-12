package com.mamba.picme.agent.core.mcp

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

class McpClientTest {

    @Test
    fun nestedUiMetadataControlsResourceAndVisibility() {
        val tool = McpTool(
            name = "show_map",
            description = "map",
            inputSchema = buildJsonObject { },
            meta = buildJsonObject {
                putJsonObject("ui") {
                    put("resourceUri", "ui://weather/map")
                    putJsonArray("visibility") { add("app") }
                }
            },
            annotations = buildJsonObject {
                put("readOnlyHint", true)
                put("destructiveHint", false)
            },
        )

        assertEquals("ui://weather/map", tool.resourceUri)
        assertFalse(tool.visibleToModel)
        assertTrue(tool.visibleToApp)
        assertTrue(tool.readOnly)
    }

    @Test
    fun deprecatedResourceKeyAndDefaultVisibilityRemainCompatible() {
        val tool = McpTool(
            name = "show_map",
            inputSchema = buildJsonObject { },
            meta = buildJsonObject { put("ui/resourceUri", "ui://legacy/map") },
        )

        assertEquals("ui://legacy/map", tool.resourceUri)
        assertTrue(tool.visibleToModel)
        assertTrue(tool.visibleToApp)
        assertFalse(tool.readOnly)
    }

    @Test
    fun malformedVisibilityFailsClosed() {
        val tool = McpTool(
            name = "app_only",
            inputSchema = buildJsonObject { },
            meta = buildJsonObject {
                putJsonObject("ui") { put("visibility", "app") }
            },
        )

        assertFalse(tool.visibleToModel)
        assertFalse(tool.visibleToApp)
    }

    @Test
    fun repeatedOrBlankPaginationCursorIsRejected() = runTest {
        val transport = FakeMcpTransport()
        transport.responses["tools/list"] = mutableListOf(
            json("""{"tools":[],"nextCursor":"next"}"""),
            json("""{"tools":[],"nextCursor":"next"}"""),
        )
        val client = McpClient("https://example.test/mcp", transport)

        assertFailsWith<McpException> { client.listTools() }
    }

    @Test
    fun connectAdvertisesAppsAndListsEveryToolPage() = runTest {
        val transport = FakeMcpTransport()
        transport.responses["tools/list"] = mutableListOf(
            json("""{"tools":[],"nextCursor":"next"}"""),
            json("""{"tools":[{"name":"show_map","inputSchema":{"type":"object"}}]}"""),
        )
        val client = McpClient("https://example.test/mcp", transport)

        client.connect()
        val tools = client.listTools()

        assertEquals(listOf(null, "next"), transport.listCursors)
        val initialize = transport.requests.first { it.string("method") == "initialize" }
        val extensions = initialize.jsonObject("params")
            .jsonObject("capabilities")
            .jsonObject("extensions")
        assertTrue("io.modelcontextprotocol/ui" in extensions)
        assertEquals(
            "text/html;profile=mcp-app",
            extensions.jsonObject("io.modelcontextprotocol/ui")
                .jsonArray("mimeTypes")
                .single()
                .string(),
        )
        assertEquals(listOf("show_map"), tools.map { it.name })
        assertTrue(transport.requests.any { it.string("method") == "notifications/initialized" })
    }

    @Test
    fun callToolPreservesStructuredResult() = runTest {
        val transport = FakeMcpTransport()
        transport.responses["tools/call"] = mutableListOf(
            json("""{"content":[{"type":"text","text":"sunny"}],"structuredContent":{"temperature":26}}"""),
        )
        val client = McpClient("https://example.test/mcp", transport)

        val result = client.callTool("weather", buildJsonObject { put("city", "Singapore") })

        assertEquals("sunny", result.modelText())
        assertEquals(26, result.jsonObject("structuredContent").int("temperature"))
        assertEquals("Singapore", transport.requests.last().jsonObject("params").jsonObject("arguments").string("city"))
    }

    @Test
    fun resourceRequiresUiSchemeAndAppsMime() = runTest {
        val transport = FakeMcpTransport()
        transport.responses["resources/read"] = mutableListOf(
            json("""{"contents":[{"uri":"ui://weather/map","mimeType":"text/html","text":"<html/>"}]}"""),
        )
        val client = McpClient("https://example.test/mcp", transport)

        assertFailsWith<McpException> { client.readResource("ui://weather/map") }
    }

    @Test
    fun jsonRpcErrorBecomesMcpException() = runTest {
        val transport = FakeMcpTransport()
        transport.responses["tools/call"] = mutableListOf(
            json("""{"error":{"code":-32601,"message":"unknown tool"}}"""),
        )
        val client = McpClient("https://example.test/mcp", transport)

        val error = assertFailsWith<McpException> { client.callTool("missing", buildJsonObject { }) }
        assertEquals(-32601, error.code)
        assertEquals("unknown tool", error.message)
    }

    private class FakeMcpTransport : McpTransport {
        val requests = mutableListOf<JsonObject>()
        val listCursors = mutableListOf<String?>()
        val responses = mutableMapOf<String, MutableList<JsonObject>>()

        override suspend fun post(request: JsonObject): JsonObject {
            requests += request
            val method = request.string("method")
            if (method == "tools/list") {
                listCursors += request.jsonObject("params").stringOrNull("cursor")
            }
            return responses[method]?.removeFirstOrNull() ?: buildJsonObject { }
        }

        override suspend fun close() = Unit
    }
}

private fun json(text: String): JsonObject =
    kotlinx.serialization.json.Json.parseToJsonElement(text).jsonObject
