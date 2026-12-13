package com.mamba.picme.data.artifact

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface ArtifactDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertArtifact(entity: ArtifactEntity): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertRevision(entity: ArtifactRevisionEntity): Long

    @Query("SELECT * FROM artifacts WHERE artifactId = :artifactId")
    suspend fun artifact(artifactId: String): ArtifactEntity?

    @Query("SELECT * FROM artifacts WHERE artifactId = :artifactId")
    fun observeArtifact(artifactId: String): Flow<ArtifactEntity?>

    @Query("SELECT * FROM artifact_revisions WHERE artifactId = :artifactId AND revisionId = :revisionId")
    suspend fun revision(artifactId: String, revisionId: String): ArtifactRevisionEntity?

    @Query("SELECT * FROM artifact_revisions")
    suspend fun allRevisions(): List<ArtifactRevisionEntity>

    @Query("UPDATE artifacts SET currentRevisionId = :revisionId, updatedAt = :updatedAt WHERE artifactId = :artifactId")
    suspend fun updateCurrentRevision(artifactId: String, revisionId: String, updatedAt: Long)

    @Query("DELETE FROM artifacts WHERE sessionId = :sessionId")
    suspend fun deleteSession(sessionId: String)

    @Query("DELETE FROM artifacts WHERE originTurnId = :turnId")
    suspend fun deleteAllForTurn(turnId: String)

    @Query("DELETE FROM artifacts WHERE originTurnId = :turnId AND artifactId NOT IN (:referencedArtifactIds)")
    suspend fun deleteUnreferenced(turnId: String, referencedArtifactIds: Set<String>)

    @Query("SELECT COUNT(*) FROM artifacts")
    suspend fun countArtifacts(): Int

    @Query("SELECT COUNT(*) FROM artifact_revisions")
    suspend fun countRevisions(): Int
}
