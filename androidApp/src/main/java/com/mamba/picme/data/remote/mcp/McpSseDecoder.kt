package com.mamba.picme.data.remote.mcp

import com.mamba.picme.agent.core.mcp.McpException
import com.mamba.picme.agent.core.mcp.jsonObjectOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject

object McpSseDecoder {
    private val json = Json { ignoreUnknownKeys = true }

    fun decode(body: String): JsonObject {
        if (body.isBlank()) return buildJsonObject { }
        val payload = if (body.lineSequence().any { it.startsWith("data:") }) {
            body.split(Regex("\\r?\\n\\r?\\n")).mapNotNull { block ->
                block.lineSequence().filter { it.startsWith("data:") }
                    .joinToString("\n") { it.removePrefix("data:").trim() }
                    .takeIf { it.isNotBlank() }
            }.lastOrNull()
        } else {
            body
        } ?: throw McpException(-32603, "Empty MCP SSE response")
        val message = try {
            json.parseToJsonElement(payload) as? JsonObject
        } catch (error: Throwable) {
            throw McpException(-32603, "Invalid MCP JSON response")
        } ?: throw McpException(-32603, "Invalid MCP JSON response")
        return message.jsonObjectOrNull("result") ?: message
    }
}
