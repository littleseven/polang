package com.mamba.picme.features.chat.mcp

import com.mamba.picme.agent.core.mcp.McpClient
import com.mamba.picme.agent.core.mcp.modelText
import com.mamba.picme.data.remote.mcp.McpOkHttpTransport
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class WeatherSgSmokeTest {
    @Test
    fun weatherMapToolReturnsTextAndInteractiveResource() = runTest {
        assumeTrue(
            "Set POLANG_MCP_WEATHERSG_SMOKE=1 to enable the public-network smoke test",
            System.getenv("POLANG_MCP_WEATHERSG_SMOKE") == "1",
        )
        val client = McpClient(ENDPOINT, McpOkHttpTransport(ENDPOINT, OkHttpClient(), debug = false))
        try {
            client.connect()
            val tool = client.listTools().single { candidate -> candidate.name == TOOL_NAME }
            assertTrue(tool.readOnly)

            val result = client.callTool(tool.name, buildJsonObject { put("layer", "all") })
            val resource = client.readResource(requireNotNull(tool.resourceUri))

            assertTrue(result.modelText().isNotBlank())
            assertTrue(resource.text.length > MIN_WEATHER_HTML_CHARS)
        } finally {
            client.close()
        }
    }

    private companion object {
        const val ENDPOINT = "https://weathersg.sausheong.dev/mcp"
        const val TOOL_NAME = "show_singapore_weather_map"
        const val MIN_WEATHER_HTML_CHARS = 875_000
    }
}
