package com.mamba.picme.domain.turn

import com.mamba.picme.agent.core.intent.IntentId
import com.mamba.picme.agent.core.model.context.ReplyLanguage
import com.mamba.picme.domain.artifact.ArtifactDraft
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

enum class TurnOrigin { TEXT, VOICE, IM, TASK }

enum class TurnRuntimeOwner { LOCAL, CLOUD, HYBRID }

data class TurnContext(
    val turnId: String,
    val sessionId: String,
    val origin: TurnOrigin,
    val intent: IntentId,
    val runtimeOwner: TurnRuntimeOwner,
    val traceId: String?,
    val replyLanguage: ReplyLanguage,
)

class TurnArtifactBuffer {
    private val mutex = Mutex()
    private val draftsBySlot = linkedMapOf<String, ArtifactDraft>()

    suspend fun put(draft: ArtifactDraft) {
        mutex.withLock { draftsBySlot[draft.slot] = draft }
    }

    suspend fun replaceRevision(draft: ArtifactDraft) {
        mutex.withLock {
            val current = draftsBySlot[draft.slot]
            require(current == null || current.artifactId == draft.artifactId) {
                "A revision cannot replace another artifact in the same slot"
            }
            draftsBySlot[draft.slot] = draft
        }
    }

    suspend fun drafts(): List<ArtifactDraft> = mutex.withLock { draftsBySlot.values.toList() }

    suspend fun clear() {
        mutex.withLock { draftsBySlot.clear() }
    }
}
