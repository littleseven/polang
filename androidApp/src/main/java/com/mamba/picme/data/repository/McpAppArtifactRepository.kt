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
import com.mamba.picme.domain.chat.mcp.PhotoMapIdentity
import com.mamba.picme.domain.chat.mcp.PhotoMapRegion
import com.mamba.picme.domain.chat.mcp.PhotoMapResultCodec
import com.mamba.picme.domain.chat.ModelInputRole
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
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
        val resourceUri = tool.resourceUri ?: return@withContext modelText
        val resultText = result.toString()
        if (resultText.encodeToByteArray().size > MAX_MCP_RESULT_BYTES) return@withContext modelText
        val hash = resource?.let { value ->
            try {
                cacheResource(server.id, value)
            } catch (_: McpResourceException) {
                ""
            }
        }.orEmpty()
        results.mkdirs()
        val snapshotId = "${server.id}-${UUID.randomUUID()}"
        atomicWrite(File(results, "$snapshotId.json"), resultText)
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
        dao.insertPartsMessage(sessionId(), ModelInputRole.ASSISTANT, listOf(part))
        val base = "${server.id}-$hash"
        trimCache(
            protectedFiles = setOf(
                File(resources, "$base.html"),
                File(resources, "$base.meta.json"),
                File(results, "$snapshotId.json"),
            ),
        )
        modelText
    }

    suspend fun readResource(part: MessagePart.InteractiveApp): McpResource = withContext(Dispatchers.IO) {
        val base = "${part.serverId}-${part.resourceHash}"
        val html = cacheFile(resources, "$base.html")
        if (!html.isFile) throw McpResourceException("MCP App resource is unavailable")
        val metaFile = cacheFile(resources, "$base.meta.json").takeIf { it.isFile }
        val now = System.currentTimeMillis()
        html.setLastModified(now)
        metaFile?.setLastModified(now)
        val meta = metaFile?.readText().orEmpty()
        McpResource(
            uri = part.resourceUri,
            mimeType = "text/html;profile=mcp-app",
            text = html.readText(),
            meta = if (meta.isBlank()) null else json.parseToJsonElement(meta) as JsonObject,
        )
    }

    suspend fun readResult(part: MessagePart.InteractiveApp): JsonObject = withContext(Dispatchers.IO) {
        val file = cacheFile(results, "${part.resultSnapshotId}.json")
        if (!file.isFile) throw McpResourceException("MCP tool result snapshot is unavailable")
        file.setLastModified(System.currentTimeMillis())
        json.parseToJsonElement(file.readText()) as JsonObject
    }

    suspend fun reloadResource(messageId: String, part: MessagePart.InteractiveApp): MessagePart.InteractiveApp =
        withContext(Dispatchers.IO) {
            val existing = dao.getMessageById(messageId) ?: throw McpResourceException("MCP App message is unavailable")
            val current = existing.decodeParts().filterIsInstance<MessagePart.InteractiveApp>()
                .firstOrNull { candidate ->
                    candidate.partId == part.partId && candidate.toolCallId == part.toolCallId
                } ?: throw McpResourceException("MCP App part is unavailable")
            val resource = resourceReader(current.serverId, current.resourceUri)
            if (resource.uri != current.resourceUri) throw McpResourceException("MCP App resource URI changed")
            val updated = current.copy(resourceHash = cacheResource(current.serverId, resource))
            val parts = existing.decodeParts().map { candidate ->
                if (candidate is MessagePart.InteractiveApp &&
                    candidate.partId == current.partId && candidate.toolCallId == current.toolCallId
                ) {
                    updated
                } else {
                    candidate
                }
            }
            dao.replacePartsMessage(existing, parts)
            val base = "${current.serverId}-${updated.resourceHash}"
            trimCache(
                protectedFiles = setOf(
                    File(resources, "$base.html"),
                    File(resources, "$base.meta.json"),
                    File(results, "${current.resultSnapshotId}.json"),
                ),
            )
            updated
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

    suspend fun deleteSession(sessionId: String) = withContext(Dispatchers.IO) {
        dao.getMessagesBySession(sessionId).first()
            .flatMap { it.decodeParts() }
            .filterIsInstance<MessagePart.InteractiveApp>()
            .forEach { part -> File(results, "${part.resultSnapshotId}.json").delete() }
    }

    suspend fun deleteServer(serverId: String) = withContext(Dispatchers.IO) {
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

    private fun cacheFile(directory: File, name: String): File {
        val invalidName = name.isBlank() || name == "." || name == ".."
        val hasSeparator = '/' in name || '\\' in name
        if (invalidName || hasSeparator) throw McpResourceException("Invalid MCP cache key")
        return File(directory, name)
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

    internal fun trimCache(
        limitBytes: Long = MAX_MCP_CACHE_BYTES,
        protectedFiles: Set<File> = emptySet(),
    ) {
        val resourceFiles = resources.listFiles().orEmpty().filter { it.isFile }.sortedBy { it.lastModified() }
        val resultFiles = results.listFiles().orEmpty().filter { it.isFile }.sortedBy { it.lastModified() }
        var total = (resourceFiles + resultFiles).sumOf { it.length() }
        resourceFiles.plus(resultFiles).forEach { file ->
            if (total <= limitBytes) return@forEach
            val candidates = resourcePair(file)
            if (candidates.any(protectedFiles::contains)) return@forEach
            candidates.forEach { candidate ->
                if (candidate.isFile) {
                    total -= candidate.length()
                    candidate.delete()
                }
            }
        }
    }

    private fun resourcePair(file: File): List<File> = when {
        file.parentFile != resources -> listOf(file)
        file.name.endsWith(".meta.json") -> listOf(
            file,
            File(resources, file.name.removeSuffix(".meta.json") + ".html"),
        )
        file.name.endsWith(".html") -> listOf(
            file,
            File(resources, file.name.removeSuffix(".html") + ".meta.json"),
        )
        else -> listOf(file)
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
