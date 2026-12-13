@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.mamba.picme.domain.artifact

import com.mamba.picme.domain.chat.hybrid.Sha256
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import platform.Foundation.NSDocumentDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSString
import platform.Foundation.NSUserDomainMask
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.stringWithContentsOfFile
import platform.Foundation.writeToFile

class IosArtifactStore internal constructor(
    private val directoryPath: String? = null,
) : ArtifactStore {
    private val json = Json { ignoreUnknownKeys = true }
    private val fileManager = NSFileManager.defaultManager
    private val observers = mutableMapOf<String, MutableStateFlow<Artifact?>>()
    private val dirPath: String by lazy {
        val docs = (NSSearchPathForDirectoriesInDomains(NSDocumentDirectory, NSUserDomainMask, true)
            .firstOrNull() as? String).orEmpty()
        val dir = directoryPath ?: "$docs/Artifacts"
        if (!fileManager.fileExistsAtPath(dir)) {
            fileManager.createDirectoryAtPath(dir, withIntermediateDirectories = true, attributes = null, error = null)
        }
        dir
    }

    override suspend fun commit(draft: ArtifactDraft): ArtifactRevision {
        requireValidId(draft.artifactId)
        requireValidId(draft.revisionId)
        val existing = readFile(draft.artifactId)
        val hash = contentHash(draft.content)
        existing?.revisions?.firstOrNull { it.revisionId == draft.revisionId }?.let { revision ->
            require(revision.contentHash == hash) { "An existing artifact revision is immutable" }
            return revision.toDomain()
        }
        val now = currentTimeMillis()
        val currentRevision = existing?.currentRevision()
        val revision = IosRevisionRecord(
            artifactId = draft.artifactId,
            revisionId = draft.revisionId,
            parentRevisionId = currentRevision?.revisionId,
            sequence = (currentRevision?.sequence ?: 0L) + 1L,
            contentText = (draft.content as? ArtifactContent.Text)?.value,
            contentRef = (draft.content as? ArtifactContent.Reference)?.ref,
            mimeType = draft.content.mimeType(),
            contentHash = hash,
            editSetId = null,
            sessionLogId = null,
            createdAt = now,
            metadata = draft.metadata,
        )
        val artifact = IosArtifactRecord(
            artifactId = draft.artifactId,
            sessionId = draft.sessionId,
            kind = draft.kind.name,
            title = draft.fallbackSummary,
            owner = draft.trustDomain.name,
            originTurnId = draft.originTurnId,
            taskId = draft.taskId,
            currentRevisionId = draft.revisionId,
            createdAt = existing?.createdAt ?: now,
            updatedAt = now,
            deleted = false,
            rendererHint = draft.rendererHint.name,
            fallbackSummary = draft.fallbackSummary,
            revisions = existing?.revisions.orEmpty() + revision,
        )
        writeFile(artifact)
        observers[draft.artifactId]?.value = artifact.toDomain()
        return revision.toDomain()
    }

    override suspend fun revision(artifactId: String, revisionId: String): ArtifactRevision? =
        readFile(artifactId)?.revisions?.firstOrNull { it.revisionId == revisionId }?.toDomain()

    override suspend fun artifact(artifactId: String): Artifact? = readFile(artifactId)?.toDomain()

    override fun observe(artifactId: String): Flow<Artifact?> =
        observers.getOrPut(artifactId) { MutableStateFlow(readFile(artifactId)?.toDomain()) }

    override suspend fun deleteUnreferenced(turnId: String, referencedArtifactIds: Set<String>) {
        listFiles().filter { it.originTurnId == turnId && it.artifactId !in referencedArtifactIds }
            .forEach { delete(it.artifactId) }
    }

    override suspend fun deleteSession(sessionId: String) {
        listFiles().filter { it.sessionId == sessionId }.forEach { delete(it.artifactId) }
    }

    private fun requireValidId(value: String) {
        require(value.isNotBlank() && value.all { it.isLetterOrDigit() || it in "_:-" }) {
            "Artifact identity contains unsafe path characters"
        }
    }

    private fun readFile(artifactId: String): IosArtifactRecord? {
        requireValidId(artifactId)
        val path = "$dirPath/$artifactId.json"
        if (!fileManager.fileExistsAtPath(path)) return null
        val raw = runCatching {
            NSString.stringWithContentsOfFile(path, encoding = NSUTF8StringEncoding, error = null)
        }.getOrNull() ?: return null
        return runCatching { json.decodeFromString(IosArtifactRecord.serializer(), raw) }.getOrNull()
    }

    private fun writeFile(artifact: IosArtifactRecord) {
        val body = json.encodeToString(IosArtifactRecord.serializer(), artifact)
        val ok = (body as NSString).writeToFile("$dirPath/${artifact.artifactId}.json", atomically = true, encoding = NSUTF8StringEncoding, error = null)
        check(ok) { "artifact write failed: ${artifact.artifactId}" }
    }

    private fun delete(artifactId: String) {
        fileManager.removeItemAtPath("$dirPath/$artifactId.json", error = null)
        observers[artifactId]?.value = null
    }

    private fun listFiles(): List<IosArtifactRecord> =
        fileManager.contentsOfDirectoryAtPath(dirPath, error = null).orEmpty().mapNotNull { name ->
            (name as? String)?.takeIf { it.endsWith(".json") }?.let {
                readFile(it.removeSuffix(".json"))
            }
        }

    private fun contentHash(content: ArtifactContent): String = when (content) {
        is ArtifactContent.Text -> Sha256.hex(content.value)
        is ArtifactContent.Reference -> content.hash ?: Sha256.hex(content.ref)
    }

    private fun ArtifactContent.mimeType(): String = when (this) {
        is ArtifactContent.Text -> mimeType
        is ArtifactContent.Reference -> mimeType
    }
}

@Serializable
private data class IosArtifactRecord(
    val artifactId: String,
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
    val revisions: List<IosRevisionRecord>,
) {
    fun currentRevision(): IosRevisionRecord? = revisions.firstOrNull { it.revisionId == currentRevisionId }

    fun toDomain(): Artifact = Artifact(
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
}

@Serializable
private data class IosRevisionRecord(
    val artifactId: String,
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
    val metadata: Map<String, String>,
) {
    fun toDomain(): ArtifactRevision = ArtifactRevision(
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
        metadata = metadata,
    )
}

private fun currentTimeMillis(): Long = kotlin.time.Clock.System.now().toEpochMilliseconds()
