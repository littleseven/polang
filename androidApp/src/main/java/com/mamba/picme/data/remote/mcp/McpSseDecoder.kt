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
        } ?: throw McpException(CODE_INVALID_RESPONSE, "Empty MCP SSE response")
        val message = runCatching { json.parseToJsonElement(payload) as? JsonObject }.getOrNull()
            ?: throw McpException(CODE_INVALID_RESPONSE, "Invalid MCP JSON response")
        return message.jsonObjectOrNull("result") ?: message
    }
}

private const val CODE_INVALID_RESPONSE = -32603
