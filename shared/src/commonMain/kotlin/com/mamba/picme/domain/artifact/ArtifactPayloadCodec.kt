package com.mamba.picme.domain.artifact

import com.mamba.picme.domain.chat.McpAppDisplayMode
import com.mamba.picme.domain.chat.MessagePart
import com.mamba.picme.domain.chat.MessagePartsCodec
import com.mamba.picme.domain.chat.OptimizeCandidateGroup
import kotlinx.serialization.json.Json

object ArtifactPayloadCodec {
    private val json = Json { ignoreUnknownKeys = true }

    fun encodeOptimizeCandidates(group: OptimizeCandidateGroup): String =
        json.encodeToString(OptimizeCandidateGroup.serializer(), group)

    fun optimizeCandidates(text: String): OptimizeCandidateGroup? = runCatching {
        json.decodeFromString(OptimizeCandidateGroup.serializer(), text)
    }.getOrNull()

    fun cleanupReport(text: String): MessagePart.CleanupReport? = decodeSingle(text)

    fun browserSnapshot(text: String): MessagePart.BrowserLive? = decodeSingle(text)

    fun interactiveApp(partId: String, metadata: Map<String, String>): MessagePart.InteractiveApp? =
        runCatching {
            MessagePart.InteractiveApp(
                partId = partId,
                toolCallId = metadata.getValue("toolCallId"),
                serverId = metadata.getValue("serverId"),
                toolName = metadata.getValue("toolName"),
                internalToolName = metadata.getValue("internalToolName"),
                resourceUri = metadata.getValue("resourceUri"),
                resourceHash = metadata.getValue("resourceHash"),
                argumentsJson = metadata.getValue("argumentsJson"),
                inputSchemaJson = metadata["inputSchemaJson"] ?: "{\"type\":\"object\"}",
                resultText = metadata.getValue("resultText"),
                resultSnapshotId = metadata.getValue("resultSnapshotId"),
                modelContextText = metadata["modelContextText"],
                displayMode = metadata["displayMode"]?.let(McpAppDisplayMode::valueOf) ?: McpAppDisplayMode.INLINE,
                measuredHeightPx = metadata["measuredHeightPx"]?.toIntOrNull(),
                summary = metadata["summary"],
                serverOrigin = metadata["serverOrigin"].orEmpty(),
            )
        }.getOrNull()

    private inline fun <reified T : MessagePart> decodeSingle(text: String): T? = runCatching {
        MessagePartsCodec.decode("[$text]")?.singleOrNull() as? T
    }.getOrNull()
}
