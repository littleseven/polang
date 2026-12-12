package com.mamba.picme.agent.core.mcp

import ai.koog.agents.core.tools.Tool
import ai.koog.serialization.typeToken
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject

interface McpArtifactHandler {
    suspend fun onResult(
        server: McpServerConfig,
        tool: McpTool,
        arguments: JsonObject,
        resource: McpResource?,
        result: JsonObject,
    ): String
}

class McpKoogTool(
    private val server: McpServerConfig,
    private val definition: McpTool,
    private val client: McpClient,
    private val artifacts: McpArtifactHandler,
) : Tool<JsonObject, String>(
    argsType = typeToken<JsonObject>(),
    resultType = typeToken<String>(),
    descriptor = McpToolSchemaMapper.map(definition, McpToolNaming.internal(server.id, definition.name)),
) {
    val originalName: String get() = definition.name

    override suspend fun execute(args: JsonObject): String {
        require(definition.readOnly) { "approval_required" }
        require(args.toString().encodeToByteArray().size <= MAX_ARGUMENT_BYTES) { "arguments_too_large" }
        val result = client.callTool(originalName, args)
        if (result.boolOrNull("isError") == true) return result.modelText()
        val resource = definition.resourceUri?.let { uri ->
            runCatching { client.readResource(uri) }
                .onFailure { error -> if (error is CancellationException) throw error }
                .getOrNull()
        }
        return artifacts.onResult(server, definition, args, resource, result)
    }
}

object McpToolNaming {
    fun internal(serverId: String, toolName: String): String {
        val raw = "mcp_${sanitize(serverId)}__${sanitize(toolName)}"
        if (raw.length <= 64) return raw
        val suffix = raw.hashCode().toUInt().toString(16)
        return raw.take(64 - suffix.length - 1) + "_" + suffix
    }

    fun serverId(endpoint: String): String {
        val withoutScheme = endpoint.substringAfter("://", endpoint)
        val host = withoutScheme.substringBefore('/').substringBefore(':')
        return sanitize(host.substringBefore('.')).ifBlank { "server" }
    }

    fun origin(endpoint: String): String {
        val scheme = endpoint.substringBefore("://", "https")
        val authority = endpoint.substringAfter("://", endpoint)
            .substringBefore('/').substringBefore('?').substringBefore('#')
        return "$scheme://$authority"
    }

    private fun sanitize(value: String): String = buildString(value.length) {
        value.lowercase().forEach { char -> append(if (char.isLetterOrDigit() || char == '_') char else '_') }
    }.trim('_').ifBlank { "tool" }
}

private const val MAX_ARGUMENT_BYTES = 64 * 1024
