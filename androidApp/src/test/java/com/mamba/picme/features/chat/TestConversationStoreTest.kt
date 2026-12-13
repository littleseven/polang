package com.mamba.picme.features.chat

import com.mamba.picme.agent.core.intent.IntentId
import com.mamba.picme.agent.core.model.context.ReplyLanguage
import com.mamba.picme.domain.artifact.ArtifactContent
import com.mamba.picme.domain.artifact.ArtifactPayloadCodec
import com.mamba.picme.domain.chat.MessagePart
import com.mamba.picme.domain.chat.OptimizeCandidateGroup
import com.mamba.picme.domain.turn.TurnContext
import com.mamba.picme.domain.turn.TurnOrigin
import com.mamba.picme.domain.turn.TurnRuntimeOwner
import com.mamba.picme.domain.turn.TurnPresentation
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class TestConversationStoreTest {
    @Test
    fun replacementPublishesAndReadsTheNewRevision() = runTest {
        val store = TestConversationStore(mockk(relaxed = true))
        val context = TurnContext("t", "s", TurnOrigin.TEXT, IntentId.EDIT_IMAGE, TurnRuntimeOwner.LOCAL, null, ReplyLanguage.ENGLISH)
        val first = group(1, 1)
        val second = group(2, 0)
        val initial = com.mamba.picme.domain.artifact.StandardArtifactDraftFactory.optimize(context, "m1", first)
        store.commitTurn(
            TurnPresentation("t", "s", listOf(MessagePart.ArtifactRef("p0", initial.artifactId, "r1", "group")), null),
            listOf(initial),
        )

        val replacement = com.mamba.picme.domain.artifact.StandardArtifactDraftFactory.optimize(context, "m1", second)
        store.replaceArtifact("agent_t", replacement)
        val restored = store.readArtifact("agent_t")

        assertEquals(second, ArtifactPayloadCodec.optimizeCandidates((restored?.content as ArtifactContent.Text).value))
        assertEquals(replacement.revisionId, restored?.revisionId)
    }

    private fun group(drawIndex: Int, recommendedIndex: Int) = OptimizeCandidateGroup(
        "file:///source", "GENERAL", recommendedIndex, emptyList(), emptyList(), drawIndex,
    )
}
