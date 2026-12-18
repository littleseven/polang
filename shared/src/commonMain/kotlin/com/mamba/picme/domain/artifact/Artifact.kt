package com.mamba.picme.domain.artifact

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

enum class ArtifactKind {
    PHOTO_SET,
    GENUI,
    HTML,
    CHART,
    MCP_APP,
    EDIT_RESULT,
    OPTIMIZE_CANDIDATES,
    CLEANUP_PLAN,
    CLEANUP_REPORT,
    CLEANUP_REMINDER,
    BROWSER_SNAPSHOT,
    MEDIA,
}

enum class RendererHint {
    NATIVE_PHOTO_GRID,
    OPENUI,
    HTML,
    CHART,
    MCP_APPS,
    NATIVE_MEDIA,
    NATIVE_EDIT_RESULT,
    OPTIMIZE_CANDIDATES,
    CLEANUP_PLAN,
    CLEANUP_REPORT,
    CLEANUP_REMINDER,
    BROWSER_SNAPSHOT,
}

enum class ArtifactTrustDomain { FIRST_PARTY, THIRD_PARTY }

@Serializable
sealed interface ArtifactContent {
    @Serializable
    @SerialName("text")
    data class Text(val value: String, val mimeType: String) : ArtifactContent

    @Serializable
    @SerialName("reference")
    data class Reference(val ref: String, val mimeType: String, val hash: String? = null) : ArtifactContent
}

@Serializable
data class ArtifactDraft(
    val artifactId: String,
    val sessionId: String,
    val kind: ArtifactKind,
    val slot: String,
    val revisionId: String,
    val content: ArtifactContent,
    val rendererHint: RendererHint,
    val fallbackSummary: String,
    val trustDomain: ArtifactTrustDomain,
    val originTurnId: String,
    val taskId: String? = null,
    val metadata: Map<String, String> = emptyMap(),
)

data class Artifact(
    val artifactId: String,
    val sessionId: String,
    val kind: ArtifactKind,
    val title: String,
    val owner: String,
    val originTurnId: String,
    val taskId: String?,
    val currentRevisionId: String,
    val createdAt: Long,
    val updatedAt: Long,
    val deleted: Boolean = false,
    val rendererHint: RendererHint,
    val fallbackSummary: String,
)

data class ArtifactRevision(
    val artifactId: String,
    val revisionId: String,
    val parentRevisionId: String?,
    val sequence: Long,
    val content: ArtifactContent,
    val editSetId: String?,
    val sessionLogId: String?,
    val contentHash: String,
    val createdAt: Long,
    val metadata: Map<String, String> = emptyMap(),
)
