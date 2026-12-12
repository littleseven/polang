package com.mamba.picme.agent.core.mcp

import kotlinx.serialization.json.JsonObject

interface McpTransport {
    suspend fun post(request: JsonObject): JsonObject
    suspend fun close()
}

fun interface McpTransportFactory {
    fun create(endpoint: String): McpTransport
}
