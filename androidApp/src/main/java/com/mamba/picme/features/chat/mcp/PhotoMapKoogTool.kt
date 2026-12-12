package com.mamba.picme.features.chat.mcp

import ai.koog.agents.core.tools.Tool
import ai.koog.agents.core.tools.ToolDescriptor
import ai.koog.serialization.typeToken
import com.mamba.picme.agent.core.mcp.McpArtifactHandler
import com.mamba.picme.agent.core.mcp.McpServerConfig
import com.mamba.picme.agent.core.mcp.McpTool
import com.mamba.picme.agent.core.mcp.modelText
import com.mamba.picme.data.repository.PhotoMapArtifactSource
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

class PhotoMapKoogTool(
    private val source: PhotoMapArtifactSource,
    private val artifacts: McpArtifactHandler,
) : Tool<JsonObject, String>(
    argsType = typeToken<JsonObject>(),
    resultType = typeToken<String>(),
    descriptor = ToolDescriptor(
        name = "mcp_polang__show_photo_map",
        description = "Show all geotagged photos as an interactive local map with region filtering",
    ),
) {
    override suspend fun execute(args: JsonObject): String {
        require(args.isEmpty()) { "no_arguments_expected" }
        val build = source.build()
        if (build.resource == null) return build.result.modelText()
        return artifacts.onResult(PHOTO_MAP_SERVER, PHOTO_MAP_TOOL, args, build.resource, build.result)
    }
}

private val PHOTO_MAP_SERVER = McpServerConfig(
    id = "polang",
    name = "PoLang",
    endpoint = "local://polang",
)

private val PHOTO_MAP_TOOL = McpTool(
    name = "show_photo_map",
    description = "Show all geotagged photos on an interactive local map",
    inputSchema = buildJsonObject { put("type", "object") },
    meta = buildJsonObject {
        putJsonObject("ui") { put("resourceUri", "ui://polang/photo-map/v1.html") }
    },
    annotations = buildJsonObject {
        put("readOnlyHint", true)
        put("destructiveHint", false)
    },
)
