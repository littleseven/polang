package com.mamba.picme.agent.core.mcp

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

class McpServerRegistryTest {
    @Test
    fun onlyReadOnlyModelToolsEnterRegistryAndAppResourceReachesArtifacts() = runTest {
        val transport = FakeTransport()
        val store = FakeStore()
        val artifacts = RecordingArtifacts()
        val registry = McpServerRegistry(store, { McpClient(it, transport) }, artifacts)

        val server = registry.connect("https://weathersg.sausheong.dev/mcp")

        assertEquals(listOf("show_map"), registry.modelTools().map { it.originalName })
        assertEquals("mcp_weathersg__show_map", registry.modelTools().single().descriptor.name)
        assertEquals(1, registry.catalogVersion)
        assertTrue(server.enabled)
        val result = registry.modelTools().single().execute(buildJsonObject { put("layer", "all") })
        assertEquals("artifact:sunny", result)
        assertEquals("ui://weather/map", artifacts.resource?.uri)
        assertEquals("all", artifacts.arguments?.string("layer"))
    }

    @Test
    fun unsupportedSchemaToolIsSkippedWithoutBreakingValidTools() = runTest {
        val registry = McpServerRegistry(
            FakeStore(),
            { McpClient(it, FakeTransport(includeUnsupported = true)) },
            RecordingArtifacts(),
        )

        registry.connect("https://weathersg.sausheong.dev/mcp")

        assertEquals(listOf("show_map"), registry.modelTools().map { it.originalName })
    }

    @Test
    fun toolErrorReturnsTextWithoutReadingResourceOrPublishingCard() = runTest {
        val transport = FakeTransport(toolError = true)
        val artifacts = RecordingArtifacts()
        val registry = McpServerRegistry(FakeStore(), { McpClient(it, transport) }, artifacts)
        registry.connect("https://weathersg.sausheong.dev/mcp")

        val result = registry.modelTools().single().execute(buildJsonObject { })

        assertEquals("sunny", result)
        assertEquals(0, artifacts.calls)
        assertTrue("resources/read" !in transport.methods)
    }

    @Test
    fun disablingServerChangesCatalogVersionAndRemovesModelTools() = runTest {
        val registry = McpServerRegistry(FakeStore(), { McpClient(it, FakeTransport()) }, RecordingArtifacts())
        registry.connect("https://example.test/mcp")

        registry.setEnabled(registry.servers.first().single().id, enabled = false)

        assertTrue(registry.modelTools().isEmpty())
        assertEquals(2, registry.catalogVersion)
    }

    @Test
    fun disabledServerCanBeEnabledAgainAfterRegistryRecreation() = runTest {
        val store = FakeStore()
        store.upsert(McpServerConfig("weathersg", "WeatherSG", "https://weathersg.sausheong.dev/mcp", enabled = false))
        val registry = McpServerRegistry(store, { McpClient(it, FakeTransport()) }, RecordingArtifacts())

        registry.setEnabled("weathersg", enabled = true)

        assertEquals(listOf("show_map"), registry.modelTools().map { it.originalName })
        assertTrue(registry.servers.first().single().enabled)
    }

    @Test
    fun offlineServerCanBeDisabledWithoutConnection() = runTest {
        val store = FakeStore()
        store.upsert(McpServerConfig("weathersg", "WeatherSG", "https://weathersg.sausheong.dev/mcp"))
        val registry = McpServerRegistry(store, { McpClient(it, FakeTransport()) }, RecordingArtifacts())

        registry.setEnabled("weathersg", enabled = false)

        assertTrue(!registry.servers.first().single().enabled)
        assertTrue(registry.modelTools().isEmpty())
    }

    @Test
    fun collidingHostPrefixesReceiveDistinctStableServerIds() = runTest {
        val registry = McpServerRegistry(FakeStore(), { McpClient(it, FakeTransport()) }, RecordingArtifacts())

        val first = registry.connect("https://mcp.a.com/mcp")
        val second = registry.connect("https://mcp.b.com/mcp")

        assertTrue(first.id != second.id)
        assertEquals(2, registry.modelTools().size)
        assertEquals(first.id, registry.connect("https://mcp.a.com/mcp").id)
    }

    @Test
    fun externalServerCannotClaimReservedFirstPartyIdentity() = runTest {
        val registry = McpServerRegistry(FakeStore(), { McpClient(it, FakeTransport()) }, RecordingArtifacts())

        val server = registry.connect("https://polang.attacker.example/mcp")

        assertTrue(server.id.startsWith("polang_"))
        assertTrue(server.id != "polang")
    }

    @Test
    fun restoresEnabledServersFromPersistentStore() = runTest {
        val store = FakeStore()
        store.upsert(McpServerConfig("weathersg", "WeatherSG", "https://weathersg.sausheong.dev/mcp"))
        val registry = McpServerRegistry(store, { McpClient(it, FakeTransport()) }, RecordingArtifacts())

        registry.restoreConnections()

        assertEquals(listOf("show_map"), registry.modelTools().map { it.originalName })
        assertEquals(1, registry.catalogVersion)
    }

    @Test
    fun reloadReadsResourceFromOriginalServerWithoutCallingTool() = runTest {
        val transport = FakeTransport()
        val registry = McpServerRegistry(FakeStore(), { McpClient(it, transport) }, RecordingArtifacts())
        registry.connect("https://weathersg.sausheong.dev/mcp")

        val resource = registry.readResource("weathersg", "ui://weather/map")

        assertEquals("<html>map</html>", resource.text)
        assertEquals(
            listOf("initialize", "notifications/initialized", "tools/list", "resources/read"),
            transport.methods,
        )
    }

    @Test
    fun coldReloadReconnectsSavedServerWithoutCallingTool() = runTest {
        val transport = FakeTransport()
        val store = FakeStore()
        store.upsert(McpServerConfig("weathersg", "WeatherSG", "https://weathersg.sausheong.dev/mcp"))
        val registry = McpServerRegistry(store, { McpClient(it, transport) }, RecordingArtifacts())

        val resource = registry.readResource("weathersg", "ui://weather/map")

        assertEquals("<html>map</html>", resource.text)
        assertEquals(
            listOf("initialize", "notifications/initialized", "tools/list", "resources/read"),
            transport.methods,
        )
    }

    private class FakeStore : McpServerConfigStore {
        private val items = MutableStateFlow<List<McpServerConfig>>(emptyList())
        override val configs: Flow<List<McpServerConfig>> = items
        override suspend fun upsert(config: McpServerConfig) {
            items.value = items.value.filterNot { it.id == config.id } + config
        }
        override suspend fun remove(id: String) {
            items.value = items.value.filterNot { it.id == id }
        }
    }

    private class RecordingArtifacts : McpArtifactHandler {
        var resource: McpResource? = null
        var arguments: JsonObject? = null
        var calls = 0
        override suspend fun onResult(
            server: McpServerConfig,
            tool: McpTool,
            arguments: JsonObject,
            resource: McpResource?,
            result: JsonObject,
        ): String {
            calls += 1
            this.arguments = arguments
            this.resource = resource
            return "artifact:${result.modelText()}"
        }
    }

    private class FakeTransport(
        private val includeUnsupported: Boolean = false,
        private val toolError: Boolean = false,
    ) : McpTransport {
        val methods = mutableListOf<String>()

        override suspend fun post(request: JsonObject): JsonObject {
            methods += request.string("method")
            return when (request.string("method")) {
                "initialize" -> buildJsonObject { put("protocolVersion", "2025-11-25") }
                "tools/list" -> {
                    val unsupported = if (includeUnsupported) {
                        """,{"name":"unsupported","inputSchema":{"${'$'}ref":"#/${'$'}defs/tool"},"annotations":{"readOnlyHint":true}}"""
                    } else {
                        ""
                    }
                    json("""{"tools":[
                      {"name":"show_map","inputSchema":{"type":"object"},"_meta":{"ui":{"resourceUri":"ui://weather/map"}},"annotations":{"readOnlyHint":true}},
                      {"name":"app_only","inputSchema":{"type":"object"},"_meta":{"ui":{"visibility":["app"]}},"annotations":{"readOnlyHint":true}},
                      {"name":"write","inputSchema":{"type":"object"}}
                      $unsupported
                    ]}""")
                }
                "tools/call" -> json("""{"content":[{"type":"text","text":"sunny"}],"isError":$toolError}""")
                "resources/read" -> json("""{"contents":[{"uri":"ui://weather/map","mimeType":"text/html;profile=mcp-app","text":"<html>map</html>"}]}""")
                else -> buildJsonObject { }
            }
        }
        override suspend fun close() = Unit
    }
}

private fun json(text: String): JsonObject = kotlinx.serialization.json.Json.parseToJsonElement(text).jsonObject
