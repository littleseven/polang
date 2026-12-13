package com.mamba.picme.domain.artifact

import kotlinx.coroutines.flow.Flow

interface ArtifactStore {
    suspend fun commit(draft: ArtifactDraft): ArtifactRevision

    suspend fun revision(artifactId: String, revisionId: String): ArtifactRevision?

    suspend fun artifact(artifactId: String): Artifact?

    fun observe(artifactId: String): Flow<Artifact?>

    suspend fun deleteUnreferenced(turnId: String, referencedArtifactIds: Set<String>)

    suspend fun deleteSession(sessionId: String)
}
