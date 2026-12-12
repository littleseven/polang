package com.mamba.picme.features.chat.mcp

import com.mamba.picme.agent.core.mcp.McpArtifactHandler
import com.mamba.picme.agent.core.mcp.McpResource
import com.mamba.picme.agent.core.mcp.McpServerConfig
import com.mamba.picme.agent.core.mcp.McpTool
import com.mamba.picme.data.repository.PhotoMapBuild
import com.mamba.picme.data.repository.PhotoMapArtifactSource
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotoMapKoogToolTest {
    @Test
    fun validBuildPublishesLocalArtifactWithoutExposingCoordinates() = runTest {
        val artifacts = RecordingArtifacts()
        val tool = PhotoMapKoogTool(FakeSource(resource = mapResource()), artifacts)

        val result = tool.execute(JsonObject(emptyMap()))

        assertEquals("published", result)
        assertEquals("polang", artifacts.server?.id)
        assertEquals("local://polang", artifacts.server?.endpoint)
        assertFalse(artifacts.resultText.contains("1.002"))
        assertFalse(artifacts.resultText.contains("mediaIds"))
    }

    @Test
    fun emptyRegionsReturnOnlyCountText() = runTest {
        val artifacts = RecordingArtifacts()
        val tool = PhotoMapKoogTool(FakeSource(resource = null), artifacts)

        val result = tool.execute(JsonObject(emptyMap()))

        assertEquals("0 geotagged photos in 0 regions; 4 photos have no location.", result)
        assertEquals(0, artifacts.calls)
    }

    @Test
    fun nonemptyArgumentsAreRejected() = runTest {
        val tool = PhotoMapKoogTool(FakeSource(resource = mapResource()), RecordingArtifacts())

        val error = runCatching { tool.execute(buildJsonObject { put("region", "cell") }) }

        assertTrue(error.isFailure)
    }

    private class FakeSource(resource: McpResource?) : PhotoMapArtifactSource {
        private val resource = resource
        override suspend fun build(): PhotoMapBuild = PhotoMapBuild(
            resource = resource,
            result = buildJsonObject {
                put("content", kotlinx.serialization.json.JsonArray(listOf(buildJsonObject {
                    put("type", "text")
                    put("text", if (resource == null) {
                        "0 geotagged photos in 0 regions; 4 photos have no location."
                    } else {
                        "2 geotagged photos in 1 region; 4 photos have no location."
                    })
                })))
                put("structuredContent", buildJsonObject {
                    put("regions", kotlinx.serialization.json.JsonArray(emptyList()))
                    put("unlocatedCount", 4)
                })
            },
        )
    }

    private class RecordingArtifacts : McpArtifactHandler {
        var server: McpServerConfig? = null
        var resultText = ""
        var calls = 0
        override suspend fun onResult(
            server: McpServerConfig,
            tool: McpTool,
            arguments: JsonObject,
            resource: McpResource?,
            result: JsonObject,
        ): String {
            calls += 1
            this.server = server
            resultText = result.toString()
            return "published"
        }
    }
}

private fun mapResource() = McpResource(
    uri = "ui://polang/photo-map/v1.html",
    mimeType = "text/html;profile=mcp-app",
    text = "<html>map</html>",
)
