package com.mamba.picme.data.remote.mcp

import com.mamba.picme.agent.core.mcp.McpException
import com.mamba.picme.agent.core.mcp.jsonObjectOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject

object McpSseDecoder {
    private val json = Json { ignoreUnknownKeys = true }

    fun decode(body: String, expectedId: JsonElement? = null): JsonObject {
        if (body.isBlank()) return buildJsonObject { }
        val payloads = if (body.lineSequence().any { it.startsWith("data:") }) {
            body.split(Regex("\\r?\\n\\r?\\n")).mapNotNull { block ->
                block.lineSequence().filter { it.startsWith("data:") }
                    .joinToString("\n") { it.removePrefix("data:").trim() }
                    .takeIf { it.isNotBlank() }
            }
        } else {
            listOf(body)
        }
        val messages = payloads.mapNotNull { payload ->
            runCatching { json.parseToJsonElement(payload) as? JsonObject }.getOrNull()
        }
        if (messages.isEmpty()) throw McpException(CODE_INVALID_RESPONSE, "Invalid MCP JSON response")
        val message = messages.lastOrNull { expectedId != null && it["id"] == expectedId }
            ?: messages.lastOrNull { it["result"] != null || it["error"] != null }
            ?: messages.last()
        return message.jsonObjectOrNull("result") ?: message
    }
}

private const val CODE_INVALID_RESPONSE = -32603
