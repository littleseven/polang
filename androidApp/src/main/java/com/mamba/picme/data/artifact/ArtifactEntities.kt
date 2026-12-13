package com.mamba.picme.data.artifact

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "artifacts", indices = [Index("sessionId"), Index("originTurnId")])
data class ArtifactEntity(
    @PrimaryKey val artifactId: String,
    val sessionId: String,
    val kind: String,
    val title: String,
    val owner: String,
    val originTurnId: String,
    val taskId: String?,
    val currentRevisionId: String,
    val createdAt: Long,
    val updatedAt: Long,
    val deleted: Boolean,
    val rendererHint: String,
    val fallbackSummary: String,
)

@Entity(
    tableName = "artifact_revisions",
    primaryKeys = ["artifactId", "revisionId"],
    foreignKeys = [
        ForeignKey(
            entity = ArtifactEntity::class,
            parentColumns = ["artifactId"],
            childColumns = ["artifactId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("artifactId"), Index("sessionId")],
)
data class ArtifactRevisionEntity(
    val artifactId: String,
    val sessionId: String,
    val revisionId: String,
    val parentRevisionId: String?,
    val sequence: Long,
    val contentText: String?,
    val contentRef: String?,
    val mimeType: String,
    val contentHash: String,
    val editSetId: String?,
    val sessionLogId: String?,
    val createdAt: Long,
    val metadataJson: String = "{}",
)
