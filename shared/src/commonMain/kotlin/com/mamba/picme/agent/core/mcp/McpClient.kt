package com.mamba.picme.agent.core.mcp

import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

@OptIn(ExperimentalAtomicApi::class)
class McpClient(
    private val endpoint: String,
    private val transport: McpTransport,
) {
    private val nextId = AtomicInt(1)
    private val codec = Json { ignoreUnknownKeys = true }

    suspend fun connect(): JsonObject {
        val result = request(
            "initialize",
            buildJsonObject {
                put("protocolVersion", "2026-01-26")
                putJsonObject("capabilities") {
                    putJsonObject("extensions") {
                        putJsonObject("io.modelcontextprotocol/ui") {
                            putJsonArray("mimeTypes") { add("text/html;profile=mcp-app") }
                        }
                    }
                }
                putJsonObject("clientInfo") {
                    put("name", "polang")
                    put("version", "1.0")
                }
            },
        )
        notify("notifications/initialized")
        return result
    }

    suspend fun listTools(): List<McpTool> {
        val tools = mutableListOf<McpTool>()
        val cursors = mutableSetOf<String>()
        var cursor: String? = null
        var pages = 0
        do {
            if (++pages > MAX_TOOL_PAGES) throw McpException(-32603, "Too many tools/list pages")
            val result = request(
                "tools/list",
                buildJsonObject { cursor?.let { put("cursor", it) } },
            )
            val page = result.jsonArray("tools").map { codec.decodeFromJsonElement(McpTool.serializer(), it) }
            tools += page
            cursor = result.stringOrNull("nextCursor")
            if (cursor != null && (cursor.isBlank() || !cursors.add(cursor))) {
                throw McpException(-32603, "Invalid tools/list cursor")
            }
        } while (cursor != null)
        return tools
    }

    suspend fun callTool(name: String, arguments: JsonObject): JsonObject = request(
        "tools/call",
        buildJsonObject {
            put("name", name)
            put("arguments", arguments)
        },
    )

    suspend fun readResource(uri: String): McpResource {
        val result = request(
            "resources/read",
            buildJsonObject { put("uri", uri) },
        )
        val content = result.jsonArray("contents").firstOrNull {
            (it as? JsonObject)?.stringOrNull("uri") == uri
        } as? JsonObject ?: throw McpException(-32603, "Resource not returned: $uri")
        val mimeType = content.string("mimeType")
        if (!uri.startsWith("ui://") || mimeType != "text/html;profile=mcp-app") {
            throw McpException(-32603, "Unsupported MCP App resource: $uri ($mimeType)")
        }
        val text = content.stringOrNull("text")
            ?: throw McpException(-32603, "MCP App HTML text is missing; decode blob before the common client")
        if (text.isBlank()) throw McpException(-32603, "MCP App HTML is blank")
        return McpResource(uri, mimeType, text, content.jsonObjectOrNull("_meta"))
    }

    suspend fun close() = transport.close()

    private suspend fun request(method: String, params: JsonObject): JsonObject {
        val id = nextId.addAndFetch(1) - 1
        val response = transport.post(buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", id)
            put("method", method)
            put("params", params)
        })
        response.jsonObjectOrNull("error")?.let { error ->
            throw McpException(error.int("code"), error.string("message"))
        }
        return response
    }

    private companion object {
        const val MAX_TOOL_PAGES = 50
    }

    private suspend fun notify(method: String) {
        transport.post(buildJsonObject {
            put("jsonrpc", "2.0")
            put("method", method)
            putJsonObject("params") { }
        })
    }
}
