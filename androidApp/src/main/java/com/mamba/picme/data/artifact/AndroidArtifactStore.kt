package com.mamba.picme.data.artifact

import androidx.room.withTransaction
import com.mamba.picme.data.local.AppDatabase
import com.mamba.picme.domain.artifact.Artifact
import com.mamba.picme.domain.artifact.ArtifactContent
import com.mamba.picme.domain.artifact.ArtifactDraft
import com.mamba.picme.domain.artifact.ArtifactKind
import com.mamba.picme.domain.artifact.ArtifactRevision
import com.mamba.picme.domain.artifact.ArtifactStore
import com.mamba.picme.domain.artifact.RendererHint
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import org.json.JSONObject

class AndroidArtifactStore(
    private val db: AppDatabase,
    private val clock: () -> Long = System::currentTimeMillis,
) : ArtifactStore {
    private val dao = db.artifactDao()

    override suspend fun commit(draft: ArtifactDraft): ArtifactRevision = withContext(Dispatchers.IO) {
        val hash = contentHash(draft.content)
        dao.revision(draft.artifactId, draft.revisionId)?.let { existing ->
            require(existing.contentHash == hash) { "An existing artifact revision is immutable" }
            return@withContext existing.toDomain()
        }
        db.withTransaction {
            val now = clock()
            val existingArtifact = dao.artifact(draft.artifactId)
            val parent = existingArtifact?.currentRevisionId?.let { dao.revision(draft.artifactId, it) }
            if (existingArtifact == null) {
                dao.insertArtifact(
                    ArtifactEntity(
                        artifactId = draft.artifactId,
                        sessionId = draft.sessionId,
                        kind = draft.kind.name,
                        title = draft.fallbackSummary,
                        owner = draft.trustDomain.name,
                        originTurnId = draft.originTurnId,
                        taskId = draft.taskId,
                        currentRevisionId = draft.revisionId,
                        createdAt = now,
                        updatedAt = now,
                        deleted = false,
                        rendererHint = draft.rendererHint.name,
                        fallbackSummary = draft.fallbackSummary,
                    ),
                )
            }
            val entity = ArtifactRevisionEntity(
                artifactId = draft.artifactId,
                sessionId = draft.sessionId,
                revisionId = draft.revisionId,
                parentRevisionId = parent?.revisionId,
                sequence = (parent?.sequence ?: 0L) + 1L,
                contentText = (draft.content as? ArtifactContent.Text)?.value,
                contentRef = (draft.content as? ArtifactContent.Reference)?.ref,
                mimeType = draft.content.mimeType(),
                contentHash = hash,
                editSetId = null,
                sessionLogId = null,
                createdAt = now,
                metadataJson = JSONObject(draft.metadata).toString(),
            )
            dao.insertRevision(entity)
            if (existingArtifact != null) {
                dao.updateCurrentRevision(draft.artifactId, draft.revisionId, now)
            }
        }
        checkNotNull(dao.revision(draft.artifactId, draft.revisionId)).toDomain()
    }

    override suspend fun revision(artifactId: String, revisionId: String): ArtifactRevision? =
        withContext(Dispatchers.IO) { dao.revision(artifactId, revisionId)?.toDomain() }

    override suspend fun artifact(artifactId: String): Artifact? = withContext(Dispatchers.IO) {
        dao.artifact(artifactId)?.toDomain()
    }

    override fun observe(artifactId: String): Flow<Artifact?> = dao.observeArtifact(artifactId).map { it?.toDomain() }

    override suspend fun deleteUnreferenced(turnId: String, referencedArtifactIds: Set<String>) {
        withContext(Dispatchers.IO) {
            if (referencedArtifactIds.isEmpty()) {
                dao.deleteAllForTurn(turnId)
            } else {
                dao.deleteUnreferenced(turnId, referencedArtifactIds)
            }
        }
    }

    override suspend fun deleteSession(sessionId: String) {
        withContext(Dispatchers.IO) { dao.deleteSession(sessionId) }
    }
}

private fun ArtifactEntity.toDomain() = Artifact(
    artifactId = artifactId,
    sessionId = sessionId,
    kind = ArtifactKind.valueOf(kind),
    title = title,
    owner = owner,
    originTurnId = originTurnId,
    taskId = taskId,
    currentRevisionId = currentRevisionId,
    createdAt = createdAt,
    updatedAt = updatedAt,
    deleted = deleted,
    rendererHint = RendererHint.valueOf(rendererHint),
    fallbackSummary = fallbackSummary,
)

private fun ArtifactRevisionEntity.toDomain() = ArtifactRevision(
    artifactId = artifactId,
    revisionId = revisionId,
    parentRevisionId = parentRevisionId,
    sequence = sequence,
    content = if (contentRef != null) {
        ArtifactContent.Reference(contentRef, mimeType, contentHash)
    } else {
        ArtifactContent.Text(contentText.orEmpty(), mimeType)
    },
    editSetId = editSetId,
    sessionLogId = sessionLogId,
    contentHash = contentHash,
    createdAt = createdAt,
    metadata = JSONObject(metadataJson).let { json ->
        json.keys().asSequence().associateWith { key -> json.getString(key) }
    },
)

private fun ArtifactContent.mimeType(): String = when (this) {
    is ArtifactContent.Text -> mimeType
    is ArtifactContent.Reference -> mimeType
}

private fun contentHash(content: ArtifactContent): String {
    val value = when (content) {
        is ArtifactContent.Text -> content.value
        is ArtifactContent.Reference -> content.hash ?: content.ref
    }
    return MessageDigest.getInstance("SHA-256")
        .digest(value.encodeToByteArray())
        .joinToString("") { byte -> "%02x".format(byte) }
}
