package com.mamba.picme.domain.chat

import com.mamba.picme.domain.artifact.ArtifactDraft
import com.mamba.picme.domain.turn.TurnPresentation

data class ConversationHistoryEntry(
    val role: String,
    val content: String,
    val timestamp: Long,
)

interface ConversationStore {
    suspend fun appendUser(sessionId: String, text: String): String

    suspend fun appendUserParts(sessionId: String, parts: List<MessagePart>): String

    suspend fun appendAgentText(sessionId: String, text: String, modelUsed: String? = null): String

    suspend fun commitTurn(presentation: TurnPresentation, drafts: List<ArtifactDraft>): String

    suspend fun replaceParts(messageId: String, parts: List<MessagePart>): String

    suspend fun replaceArtifact(messageId: String, draft: ArtifactDraft): String

    suspend fun readArtifact(messageId: String): ArtifactDraft?

    suspend fun searchTextHistory(sessionId: String, query: String, limit: Int): List<ConversationHistoryEntry>

    suspend fun updateArtifactMetadata(messageId: String, artifactId: String, updates: Map<String, String>): String
}
