package com.mamba.picme.data.repository

import com.mamba.picme.agent.core.mcp.McpArtifactDraftFactory
import com.mamba.picme.agent.core.mcp.McpArtifactHandler
import com.mamba.picme.agent.core.mcp.McpResource
import com.mamba.picme.agent.core.mcp.McpServerConfig
import com.mamba.picme.agent.core.mcp.McpTool
import com.mamba.picme.agent.core.mcp.McpToolNaming
import com.mamba.picme.agent.core.mcp.modelText
import com.mamba.picme.domain.artifact.ArtifactDraft
import com.mamba.picme.domain.chat.ConversationStore
import com.mamba.picme.domain.chat.McpAppDisplayMode
import com.mamba.picme.domain.chat.MessagePart
import com.mamba.picme.domain.chat.mcp.PhotoMapIdentity
import com.mamba.picme.domain.chat.mcp.PhotoMapRegion
import com.mamba.picme.domain.chat.mcp.PhotoMapResultCodec
import com.mamba.picme.domain.turn.TurnArtifactContext
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject

const val MAX_MCP_RESOURCE_BYTES = 8 * 1024 * 1024
internal const val MAX_MCP_RESULT_BYTES = 4 * 1024 * 1024
internal const val MAX_MCP_CACHE_BYTES = 64L * 1024 * 1024
private const val MAX_MODEL_RESULT_CHARS = 32_000
private const val SUMMARY_MAX_CHARS = 200

class McpResourceException(message: String) : IllegalStateException(message)

class McpAppArtifactRepository(
    private val resources: McpResourceStore,
    private val resourceReader: suspend (serverId: String, uri: String) -> McpResource,
    private val turnContext: TurnArtifactContext,
    private val conversationStore: ConversationStore,
) : McpArtifactHandler {
    private val pendingDrafts = ConcurrentHashMap<String, ArtifactDraft>()
    private val sessionSnapshots = ConcurrentHashMap<String, MutableSet<String>>()

    override suspend fun onResult(
        server: McpServerConfig,
        tool: McpTool,
        arguments: JsonObject,
        resource: McpResource?,
        result: JsonObject,
    ): String = withContext(Dispatchers.IO) {
        val modelText = result.modelText().take(MAX_MODEL_RESULT_CHARS)
        val resourceUri = tool.resourceUri ?: return@withContext modelText
        val hash = resource?.let { value ->
            runCatching { resources.cacheResource(server.id, value) }.getOrDefault("")
        }.orEmpty()
        val snapshotId = runCatching { resources.cacheResult(server.id, result) }.getOrElse {
            return@withContext modelText
        }
        val part = MessagePart.InteractiveApp(
            partId = "p0",
            toolCallId = "mcp-${UUID.randomUUID()}",
            serverId = server.id,
            toolName = tool.name,
            internalToolName = McpToolNaming.internal(server.id, tool.name),
            resourceUri = resourceUri,
            resourceHash = hash,
            argumentsJson = arguments.toString(),
            inputSchemaJson = tool.inputSchema.toString(),
            resultText = modelText,
            resultSnapshotId = snapshotId,
            summary = modelText.lineSequence().firstOrNull()?.take(SUMMARY_MAX_CHARS),
            serverOrigin = McpToolNaming.origin(server.endpoint),
        )
        val context = turnContext.current.value ?: return@withContext modelText
        val draft = McpArtifactDraftFactory.create(context, part)
        pendingDrafts[draft.artifactId] = draft
        sessionSnapshots.getOrPut(context.sessionId) { ConcurrentHashMap.newKeySet() }.add(snapshotId)
        resources.trimCache(
            protectedFiles = setOf(
                File(File(contextPath(), "resources"), "${server.id}-$hash.html"),
                File(File(contextPath(), "resources"), "${server.id}-$hash.meta.json"),
                File(File(contextPath(), "results"), "$snapshotId.json"),
            ),
        )
        "$modelText\nartifact:${draft.artifactId}"
    }

    fun consumeDraft(artifactId: String): ArtifactDraft? = pendingDrafts.remove(artifactId)

    suspend fun readResource(part: MessagePart.InteractiveApp): McpResource = withContext(Dispatchers.IO) {
        resources.readResource(part.serverId, part.resourceHash, part.resourceUri)
    }

    suspend fun readResult(part: MessagePart.InteractiveApp): JsonObject = withContext(Dispatchers.IO) {
        resources.readResult(part.resultSnapshotId)
    }

    suspend fun reloadResource(messageId: String, part: MessagePart.InteractiveApp): MessagePart.InteractiveApp =
        withContext(Dispatchers.IO) {
            val resource = resourceReader(part.serverId, part.resourceUri)
            if (resource.uri != part.resourceUri) throw McpResourceException("MCP App resource URI changed")
            val hash = resources.cacheResource(part.serverId, resource)
            conversationStore.updateArtifactMetadata(messageId, part.toolCallId, mapOf("resourceHash" to hash))
            part.copy(resourceHash = hash)
        }

    suspend fun readPhotoRegion(part: MessagePart.InteractiveApp, regionId: String): PhotoMapRegion? =
        withContext(Dispatchers.IO) {
            if (!PhotoMapIdentity.isFirstParty(part)) return@withContext null
            runCatching {
                PhotoMapResultCodec.regionsFromResult(readResult(part)).firstOrNull { it.id == regionId }
            }.onFailure { if (it is CancellationException) throw it }.getOrNull()
        }

    suspend fun updateDisplay(
        messageId: String,
        partId: String,
        displayMode: McpAppDisplayMode,
        measuredHeightPx: Int?,
    ) {
        conversationStore.updateArtifactMetadata(
            messageId,
            partId,
            buildMap {
                put("displayMode", displayMode.name)
                measuredHeightPx?.let { put("measuredHeightPx", it.toString()) }
            },
        )
    }

    suspend fun deleteSession(sessionId: String) = withContext(Dispatchers.IO) {
        sessionSnapshots.remove(sessionId).orEmpty().forEach(resources::deleteResult)
    }

    suspend fun deleteServer(serverId: String) = withContext(Dispatchers.IO) {
        resources.deleteServer(serverId)
    }

    internal fun trimCache(limitBytes: Long, protectedFiles: Set<File> = emptySet()) {
        resources.trimCache(limitBytes, protectedFiles)
    }

    private fun contextPath(): File = resources.rootDir()
}
