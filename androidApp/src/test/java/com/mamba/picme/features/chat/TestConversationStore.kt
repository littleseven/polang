package com.mamba.picme.features.chat

import com.mamba.picme.data.local.ChatMessageDao
import com.mamba.picme.data.local.ChatMessageEntity
import com.mamba.picme.data.local.ChatSessionDao
import com.mamba.picme.data.local.decodeParts
import com.mamba.picme.data.local.performanceMetadataJson
import com.mamba.picme.domain.artifact.Artifact
import com.mamba.picme.domain.artifact.ArtifactDraft
import com.mamba.picme.domain.artifact.ArtifactRevision
import com.mamba.picme.domain.chat.ConversationHistoryEntry
import com.mamba.picme.domain.chat.ConversationStore
import com.mamba.picme.domain.chat.MessagePart
import com.mamba.picme.domain.chat.MessagePartsCodec
import com.mamba.picme.domain.chat.ModelInputRole
import com.mamba.picme.domain.chat.projectChatRow
import com.mamba.picme.domain.turn.TurnPresentation
import java.util.UUID
import org.json.JSONObject

class TestConversationStore(
    private val messages: ChatMessageDao,
    private val sessions: ChatSessionDao? = null,
) : ConversationStore {
    private val entities = mutableMapOf<String, ChatMessageEntity>()
    private val revisions = mutableMapOf<String, ArtifactRevision>()
    private val artifacts = mutableMapOf<String, Artifact>()

    override suspend fun appendUser(sessionId: String, text: String): String = appendUserParts(
        sessionId,
        listOf(MessagePart.Text("p0", text)),
    )

    override suspend fun appendUserParts(sessionId: String, parts: List<MessagePart>): String =
        write(sessionId, ModelInputRole.USER, parts)

    override suspend fun appendAgentText(sessionId: String, text: String, modelUsed: String?): String =
        write(sessionId, ModelInputRole.ASSISTANT, listOf(MessagePart.Text("p0", text)), modelUsed = modelUsed)

    override suspend fun commitTurn(presentation: TurnPresentation, drafts: List<ArtifactDraft>): String {
        drafts.forEach(::commit)
        val projected = projectChatRow(presentation.parts, ModelInputRole.ASSISTANT)
        val metadata = JSONObject(projectionMetadata(projected.metadata, presentation))
        return write(
            sessionId = presentation.sessionId,
            role = ModelInputRole.ASSISTANT,
            parts = presentation.parts,
            id = presentation.messageId,
            timestamp = presentation.timestamp ?: System.currentTimeMillis(),
            modelUsed = presentation.modelUsed ?: "artifact",
            extraMetadataJson = metadata.takeIf { it.length() > 0 }?.toString(),
        ).also {
            sessions?.touchSession(presentation.sessionId)
        }
    }

    override suspend fun replaceParts(messageId: String, parts: List<MessagePart>): String {
        val entity = entities[messageId] ?: messages.getMessageById(messageId) ?: return messageId
        return write(
            entity.sessionId, entity.role.toRole(), parts, entity.id,
            entity.timestamp, entity.modelUsed, entity.metadata,
        )
    }

    override suspend fun replaceArtifact(messageId: String, draft: ArtifactDraft): String {
        commit(draft)
        val entity = entities[messageId] ?: messages.getMessageById(messageId) ?: return messageId
        val updated = entity.decodeParts().map { part ->
            if (part is MessagePart.ArtifactRef && part.artifactId == draft.artifactId) {
                part.copy(
                    revisionId = draft.revisionId,
                    fallbackSummary = draft.fallbackSummary,
                    presentationHint = draft.rendererHint.name,
                )
            } else {
                part
            }
        }
        return write(
            entity.sessionId, entity.role.toRole(), updated, entity.id,
            entity.timestamp, entity.modelUsed, entity.metadata,
        )
    }

    override suspend fun readArtifact(messageId: String): ArtifactDraft? {
        val ref = (entities[messageId] ?: messages.getMessageById(messageId))?.decodeParts()
            ?.filterIsInstance<MessagePart.ArtifactRef>()?.firstOrNull() ?: return null
        val artifact = artifacts[ref.artifactId] ?: return null
        val revision = revisions["${ref.artifactId}:${ref.revisionId}"] ?: return null
        return ArtifactDraft(
            artifact.artifactId, artifact.sessionId, artifact.kind, "existing", revision.revisionId,
            revision.content, artifact.rendererHint, artifact.fallbackSummary,
            com.mamba.picme.domain.artifact.ArtifactTrustDomain.valueOf(artifact.owner),
            artifact.originTurnId, artifact.taskId, revision.metadata,
        )
    }

    override suspend fun searchTextHistory(
        sessionId: String,
        query: String,
        limit: Int,
    ): List<ConversationHistoryEntry> = messages.searchTextMessages(sessionId, query, limit).map {
        ConversationHistoryEntry(it.role, it.content, it.timestamp)
    }

    override suspend fun updateArtifactMetadata(
        messageId: String,
        artifactId: String,
        updates: Map<String, String>,
    ): String {
        val current = readArtifact(messageId) ?: return messageId
        return replaceArtifact(
            messageId,
            current.copy(revisionId = "r-${UUID.randomUUID()}", metadata = current.metadata + updates),
        )
    }

    private suspend fun write(
        sessionId: String,
        role: ModelInputRole,
        parts: List<MessagePart>,
        id: String = UUID.randomUUID().toString(),
        timestamp: Long = System.currentTimeMillis(),
        modelUsed: String? = null,
        extraMetadataJson: String? = null,
    ): String {
        val projection = projectChatRow(parts, role)
        val metadata = JSONObject(projection.metadata ?: "{}")
        extraMetadataJson?.let { raw ->
            val extra = runCatching { JSONObject(raw) }.getOrNull() ?: return@let
            extra.keys().forEach { key -> metadata.put(key, extra.get(key)) }
        }
        entities[id] = ChatMessageEntity(
            id = id,
            sessionId = sessionId,
            type = projection.type,
            role = if (role == ModelInputRole.USER) "user" else "agent",
            content = projection.content,
            timestamp = timestamp,
            modelUsed = modelUsed,
            metadata = metadata.takeIf { it.length() > 0 }?.toString(),
            partsJson = com.mamba.picme.domain.chat.MessagePartsCodec.encode(parts),
        )
        messages.insertMessage(entities.getValue(id))
        return id
    }

    private fun String.toRole(): ModelInputRole =
        if (this == "user") ModelInputRole.USER else ModelInputRole.ASSISTANT

    private fun commit(draft: ArtifactDraft) {
        val now = System.currentTimeMillis()
        val current = artifacts[draft.artifactId]
        revisions["${draft.artifactId}:${draft.revisionId}"] = ArtifactRevision(
            draft.artifactId, draft.revisionId, current?.currentRevisionId,
            (current?.let { revisions["${it.artifactId}:${it.currentRevisionId}"]?.sequence } ?: 0) + 1,
            draft.content, null, null, contentHash(draft.content), now, draft.metadata,
        )
        artifacts[draft.artifactId] = Artifact(
            draft.artifactId, draft.sessionId, draft.kind, draft.fallbackSummary,
            draft.trustDomain.name, draft.originTurnId, draft.taskId, draft.revisionId,
            current?.createdAt ?: now, now, false, draft.rendererHint, draft.fallbackSummary,
        )
    }

    private fun contentHash(content: com.mamba.picme.domain.artifact.ArtifactContent): String = when (content) {
        is com.mamba.picme.domain.artifact.ArtifactContent.Text -> content.value
        is com.mamba.picme.domain.artifact.ArtifactContent.Reference -> content.ref
    }

    private fun projectionMetadata(projected: String?, presentation: TurnPresentation): String {
        val json = JSONObject(projected ?: performanceMetadataJson(presentation.performance) ?: "{}")
        presentation.metadata.forEach { (key, value) ->
            json.put(key, runCatching { JSONObject(value) }.getOrDefault(value))
        }
        return json.toString()
    }
}
