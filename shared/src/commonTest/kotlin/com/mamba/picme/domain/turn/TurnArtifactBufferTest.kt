package com.mamba.picme.domain.turn

import com.mamba.picme.domain.artifact.ArtifactContent
import com.mamba.picme.domain.artifact.ArtifactDraft
import com.mamba.picme.domain.artifact.ArtifactKind
import com.mamba.picme.domain.artifact.ArtifactTrustDomain
import com.mamba.picme.domain.artifact.RendererHint
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlinx.coroutines.test.runTest

class TurnArtifactBufferTest {

    @Test
    fun put_replacesSameSlotWithoutChangingSlotOrder() = runTest {
        val buffer = TurnArtifactBuffer()
        val original = draft(slot = "primary", revisionId = "r1", summary = "old")
        val replacement = original.copy(revisionId = "r2", fallbackSummary = "new")
        val secondary = draft(slot = "secondary", artifactId = "a2", revisionId = "r1")

        buffer.put(original)
        buffer.put(secondary)
        buffer.put(replacement)

        assertEquals(listOf("primary", "secondary"), buffer.drafts().map { it.slot })
        assertEquals("new", buffer.drafts().first().fallbackSummary)
    }

    @Test
    fun replaceRevision_changesOnlyRevisionIdentity() = runTest {
        val buffer = TurnArtifactBuffer()
        val original = draft(slot = "primary", revisionId = "r1")
        val next = original.copy(revisionId = "r2")
        buffer.put(original)

        buffer.replaceRevision(next)

        val stored = buffer.drafts().single()
        assertEquals(original.artifactId, stored.artifactId)
        assertEquals("r2", stored.revisionId)
        assertEquals(original.copy(revisionId = "r2"), stored)
    }

    @Test
    fun put_isIdempotentForIdenticalDraft() = runTest {
        val buffer = TurnArtifactBuffer()
        val value = draft(slot = "primary")

        buffer.put(value)
        buffer.put(value)

        assertEquals(1, buffer.drafts().size)
        assertSame(value, buffer.drafts().single())
    }

    @Test
    fun clear_removesEveryTransientDraft() = runTest {
        val buffer = TurnArtifactBuffer()
        buffer.put(draft(slot = "primary"))
        buffer.put(draft(slot = "secondary", artifactId = "a2"))

        buffer.clear()

        assertEquals(emptyList(), buffer.drafts())
    }

    private fun draft(
        slot: String,
        artifactId: String = "a1",
        revisionId: String = "r1",
        summary: String = "summary",
    ) = ArtifactDraft(
        artifactId = artifactId,
        sessionId = "session-1",
        kind = ArtifactKind.PHOTO_SET,
        slot = slot,
        revisionId = revisionId,
        content = ArtifactContent.Text("content", "text/plain"),
        rendererHint = RendererHint.NATIVE_PHOTO_GRID,
        fallbackSummary = summary,
        trustDomain = ArtifactTrustDomain.FIRST_PARTY,
        originTurnId = "turn-1",
        taskId = null,
    )
}
