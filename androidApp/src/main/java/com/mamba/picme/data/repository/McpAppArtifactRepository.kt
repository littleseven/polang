package com.mamba.picme.data.repository

import android.content.Context
import com.mamba.picme.agent.core.mcp.McpArtifactHandler
import com.mamba.picme.agent.core.mcp.McpResource
import com.mamba.picme.agent.core.mcp.McpServerConfig
import com.mamba.picme.agent.core.mcp.McpTool
import com.mamba.picme.agent.core.mcp.McpToolNaming
import com.mamba.picme.agent.core.mcp.modelText
import com.mamba.picme.data.local.ChatMessageDao
import com.mamba.picme.data.local.decodeParts
import com.mamba.picme.data.local.insertPartsMessage
import com.mamba.picme.data.local.replacePartsMessage
import com.mamba.picme.domain.chat.McpAppDisplayMode
import com.mamba.picme.domain.chat.MessagePart
import com.mamba.picme.domain.chat.ModelInputRole
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

const val MAX_MCP_RESOURCE_BYTES = 8 * 1024 * 1024
private const val MAX_MCP_RESULT_BYTES = 4 * 1024 * 1024
private const val MAX_MCP_CACHE_BYTES = 64L * 1024 * 1024
private const val MAX_MODEL_RESULT_CHARS = 32_000
private const val SUMMARY_MAX_CHARS = 200

class McpResourceException(message: String) : Exception(message)

class McpAppArtifactRepository(
    context: Context,
    private val dao: ChatMessageDao,
    private val resourceReader: suspend (serverId: String, uri: String) -> McpResource,
    private val sessionId: () -> String,
) : McpArtifactHandler {
    private val root = File(context.filesDir, "mcp_apps")
    private val resources = File(root, "resources")
    private val results = File(root, "results")
    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun onResult(
        server: McpServerConfig,
        tool: McpTool,
        arguments: kotlinx.serialization.json.JsonObject,
        resource: McpResource?,
        result: JsonObject,
    ): String = withContext(Dispatchers.IO) {
        val modelText = result.modelText().take(MAX_MODEL_RESULT_CHARS)
        if (resource == null) return@withContext modelText
        val resultText = result.toString()
        if (resultText.encodeToByteArray().size > MAX_MCP_RESULT_BYTES) {
            throw McpResourceException("MCP tool result is too large")
        }
        val hash = cacheResource(server.id, resource)
        results.mkdirs()
        val snapshotId = "${server.id}-${UUID.randomUUID()}"
        atomicWrite(File(results, "$snapshotId.json"), resultText)
        val part = MessagePart.InteractiveApp(
            partId = "p0",
            toolCallId = "mcp-${UUID.randomUUID()}",
            serverId = server.id,
            toolName = tool.name,
            internalToolName = McpToolNaming.internal(server.id, tool.name),
            resourceUri = resource.uri,
            resourceHash = hash,
            argumentsJson = arguments.toString(),
            inputSchemaJson = tool.inputSchema.toString(),
            resultText = modelText,
            resultSnapshotId = snapshotId,
            summary = modelText.lineSequence().firstOrNull()?.take(SUMMARY_MAX_CHARS),
        )
        dao.insertPartsMessage(sessionId(), ModelInputRole.ASSISTANT, listOf(part))
        trimCache()
        modelText
    }

    suspend fun readResource(part: MessagePart.InteractiveApp): McpResource = withContext(Dispatchers.IO) {
        val base = "${part.serverId}-${part.resourceHash}"
        val html = File(resources, "$base.html")
        if (!html.isFile) throw McpResourceException("MCP App resource is unavailable")
        val meta = File(resources, "$base.meta.json").takeIf { it.isFile }?.readText().orEmpty()
        McpResource(
            uri = part.resourceUri,
            mimeType = "text/html;profile=mcp-app",
            text = html.readText(),
            meta = if (meta.isBlank()) null else json.parseToJsonElement(meta) as JsonObject,
        )
    }

    suspend fun readResult(part: MessagePart.InteractiveApp): JsonObject = withContext(Dispatchers.IO) {
        val file = File(results, "${part.resultSnapshotId}.json")
        if (!file.isFile) throw McpResourceException("MCP tool result snapshot is unavailable")
        json.parseToJsonElement(file.readText()) as JsonObject
    }

    suspend fun reloadResource(part: MessagePart.InteractiveApp): MessagePart.InteractiveApp =
        withContext(Dispatchers.IO) {
            val resource = resourceReader(part.serverId, part.resourceUri)
            if (resource.uri != part.resourceUri) throw McpResourceException("MCP App resource URI changed")
            val updated = part.copy(resourceHash = cacheResource(part.serverId, resource))
            val existing = dao.getAllMessages().firstOrNull { row ->
                row.type == "tool_interactive_app" && row.decodeParts().any { candidate ->
                    candidate is MessagePart.InteractiveApp &&
                        candidate.partId == part.partId && candidate.toolCallId == part.toolCallId
                }
            } ?: throw McpResourceException("MCP App message is unavailable")
            val parts = existing.decodeParts().map { candidate ->
                if (candidate is MessagePart.InteractiveApp &&
                    candidate.partId == part.partId && candidate.toolCallId == part.toolCallId
                ) {
                    updated
                } else {
                    candidate
                }
            }
            dao.replacePartsMessage(existing, parts)
            trimCache()
            updated
        }

    suspend fun updateDisplay(
        messageId: String,
        partId: String,
        displayMode: McpAppDisplayMode,
        measuredHeightPx: Int?,
    ) = withContext(Dispatchers.IO) {
        val existing = dao.getMessageById(messageId) ?: return@withContext
        val parts = existing.decodeParts().map { part ->
            if (part is MessagePart.InteractiveApp && part.partId == partId) {
                part.copy(displayMode = displayMode, measuredHeightPx = measuredHeightPx)
            } else {
                part
            }
        }
        dao.replacePartsMessage(existing, parts)
    }

    fun deleteServer(serverId: String) {
        resources.listFiles()?.forEach { if (it.name.startsWith("$serverId-")) it.delete() }
        results.listFiles()?.forEach { if (it.name.startsWith("$serverId-")) it.delete() }
    }

    private fun cacheResource(serverId: String, resource: McpResource): String {
        val htmlBytes = resource.text.encodeToByteArray()
        if (htmlBytes.size > MAX_MCP_RESOURCE_BYTES) throw McpResourceException("MCP App resource is too large")
        resources.mkdirs()
        val hash = sha256(htmlBytes)
        val base = "$serverId-$hash"
        atomicWrite(File(resources, "$base.html"), resource.text)
        atomicWrite(File(resources, "$base.meta.json"), resource.meta?.toString().orEmpty())
        return hash
    }

    private fun atomicWrite(file: File, text: String) {
        if (file.isFile && file.length() == text.encodeToByteArray().size.toLong()) return
        val temp = File(file.parentFile, "${file.name}.tmp")
        temp.writeText(text)
        if (!temp.renameTo(file)) {
            temp.delete()
            throw McpResourceException("Unable to cache MCP App artifact")
        }
    }

    private fun trimCache() {
        val files = (resources.listFiles().orEmpty().toList() + results.listFiles().orEmpty().toList())
            .filter { it.isFile }
            .sortedByDescending { it.lastModified() }
        var total = files.sumOf { it.length() }
        files.forEach { file ->
            if (total <= MAX_MCP_CACHE_BYTES) return@forEach
            total -= file.length()
            file.delete()
        }
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
