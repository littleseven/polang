package com.mamba.picme.data.local

import com.mamba.picme.domain.artifact.ArtifactDraft
import com.mamba.picme.domain.artifact.ArtifactStore
import com.mamba.picme.domain.artifact.ArtifactTrustDomain
import com.mamba.picme.domain.chat.ConversationHistoryEntry
import com.mamba.picme.domain.chat.ConversationStore
import com.mamba.picme.domain.chat.LlmPerformance
import com.mamba.picme.domain.chat.MessagePart
import com.mamba.picme.domain.chat.ModelInputRole
import com.mamba.picme.domain.chat.PartState
import com.mamba.picme.domain.turn.TurnPresentation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.json.JSONObject

class RoomConversationStore(
    private val db: AppDatabase,
    private val artifacts: ArtifactStore,
    private val beforeMessageWrite: () -> Unit = {},
) : ConversationStore {
    private val messages = db.chatMessageDao()
    private val sessions = db.chatSessionDao()

    override suspend fun appendUser(sessionId: String, text: String): String = appendUserParts(
        sessionId,
        listOf(MessagePart.Text(partId = "p0", markdown = text, state = PartState.DONE)),
    )

    override suspend fun appendUserParts(sessionId: String, parts: List<MessagePart>): String = withContext(Dispatchers.IO) {
        if (sessions.getSession(sessionId) == null) {
            sessions.insertSession(ChatSessionEntity(sessionId = sessionId, title = "New Chat"))
        }
        messages.insertPartsMessage(
            sessionId = sessionId,
            role = ModelInputRole.USER,
            parts = parts,
        ).also {
            sessions.touchSession(sessionId)
        }
    }

    override suspend fun appendAgentText(sessionId: String, text: String, modelUsed: String?): String =
        withContext(Dispatchers.IO) {
            messages.insertPartsMessage(
                sessionId = sessionId,
                role = ModelInputRole.ASSISTANT,
                parts = listOf(MessagePart.Text(partId = "p0", markdown = text, state = PartState.DONE)),
                modelUsed = modelUsed,
            ).also {
                sessions.touchSession(sessionId)
            }
        }

    override suspend fun commitTurn(presentation: TurnPresentation, drafts: List<ArtifactDraft>): String =
        withContext(Dispatchers.IO) {
            require(drafts.all { it.sessionId == presentation.sessionId && it.originTurnId == presentation.turnId }) {
                "Turn artifacts must belong to the presentation session and turn"
            }
            try {
                drafts.forEach { artifacts.commit(it) }
                beforeMessageWrite()
                messages.insertPartsMessage(
                    sessionId = presentation.sessionId,
                    role = ModelInputRole.ASSISTANT,
                    parts = presentation.parts,
                    id = presentation.messageId,
                    timestamp = presentation.timestamp ?: System.currentTimeMillis(),
                    modelUsed = presentation.modelUsed ?: "artifact",
                    extraMetadataJson = presentation.metadataJson(),
                )
                sessions.touchSession(presentation.sessionId)
                presentation.messageId
            } catch (error: Exception) {
                val referenced = runCatching {
                    messages.getMessagesBySession(presentation.sessionId).first()
                        .flatMap { it.decodeParts() }
                        .filterIsInstance<MessagePart.ArtifactRef>()
                        .mapTo(mutableSetOf()) { it.artifactId }
                }.getOrDefault(emptySet())
                artifacts.deleteUnreferenced(presentation.turnId, referenced)
                throw error
            }
        }

    override suspend fun replaceParts(messageId: String, parts: List<MessagePart>): String =
        withContext(Dispatchers.IO) {
            val existing = checkNotNull(messages.getMessageById(messageId)) { "Conversation message is unavailable" }
            messages.replacePartsMessage(existing, parts)
        }

    override suspend fun replaceArtifact(messageId: String, draft: ArtifactDraft): String =
        withContext(Dispatchers.IO) {
            artifacts.commit(draft)
            val existing = checkNotNull(messages.getMessageById(messageId)) { "Conversation message is unavailable" }
            val updated = existing.decodeParts().map { part ->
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
            messages.replacePartsMessage(existing, updated)
        }

    override suspend fun readArtifact(messageId: String): ArtifactDraft? = withContext(Dispatchers.IO) {
        val ref = messages.getMessageById(messageId)?.decodeParts()
            ?.filterIsInstance<MessagePart.ArtifactRef>()?.firstOrNull() ?: return@withContext null
        val artifact = artifacts.artifact(ref.artifactId) ?: return@withContext null
        val revision = artifacts.revision(ref.artifactId, ref.revisionId) ?: return@withContext null
        ArtifactDraft(
            artifactId = artifact.artifactId,
            sessionId = artifact.sessionId,
            kind = artifact.kind,
            slot = "existing",
            revisionId = revision.revisionId,
            content = revision.content,
            rendererHint = artifact.rendererHint,
            fallbackSummary = artifact.fallbackSummary,
            trustDomain = ArtifactTrustDomain.valueOf(artifact.owner),
            originTurnId = artifact.originTurnId,
            taskId = artifact.taskId,
            metadata = revision.metadata,
        )
    }

    override suspend fun searchTextHistory(
        sessionId: String,
        query: String,
        limit: Int,
    ): List<ConversationHistoryEntry> = withContext(Dispatchers.IO) {
        messages.searchTextMessages(sessionId, query, limit).map {
            ConversationHistoryEntry(it.role, it.content, it.timestamp)
        }
    }

    override suspend fun updateArtifactMetadata(
        messageId: String,
        artifactId: String,
        updates: Map<String, String>,
    ): String = withContext(Dispatchers.IO) {
        val artifact = checkNotNull(artifacts.observe(artifactId).first()) { "Artifact is unavailable" }
        val revision = checkNotNull(artifacts.revision(artifactId, artifact.currentRevisionId)) {
            "Artifact revision is unavailable"
        }
        replaceArtifact(
            messageId,
            ArtifactDraft(
                artifactId = artifact.artifactId,
                sessionId = artifact.sessionId,
                kind = artifact.kind,
                slot = "metadata",
                revisionId = "r-${java.util.UUID.randomUUID()}",
                content = revision.content,
                rendererHint = artifact.rendererHint,
                fallbackSummary = artifact.fallbackSummary,
                trustDomain = ArtifactTrustDomain.valueOf(artifact.owner),
                originTurnId = artifact.originTurnId,
                taskId = artifact.taskId,
                metadata = revision.metadata + updates,
            ),
        )
    }
}

private fun TurnPresentation.metadataJson(): String? {
    val json = JSONObject(performanceMetadataJson(performance) ?: "{}")
    metadata.forEach { (key, value) ->
        json.put(key, runCatching { JSONObject(value) }.getOrDefault(value))
    }
    return json.takeIf { it.length() > 0 }?.toString()
}

fun performanceMetadataJson(performance: LlmPerformance?, hybridLocalSteps: Int? = null): String? =
    performance?.let {
        JSONObject().apply {
            put("prompt_len", it.promptLen)
            put("decode_len", it.decodeLen)
            put("prefill_time_ms", it.prefillTimeMs)
            put("decode_time_ms", it.decodeTimeMs)
            put("prefill_speed", it.prefillSpeed.toDouble())
            put("decode_speed", it.decodeSpeed.toDouble())
            put("used_sandbox", it.usedSandbox)
            hybridLocalSteps?.let { steps -> put("hybrid_local_steps", steps) }
        }.toString()
    }
