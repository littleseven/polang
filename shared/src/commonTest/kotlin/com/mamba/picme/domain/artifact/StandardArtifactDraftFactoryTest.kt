package com.mamba.picme.domain.artifact

import com.mamba.picme.agent.core.intent.IntentId
import com.mamba.picme.agent.core.model.context.ReplyLanguage
import com.mamba.picme.domain.chat.OptimizeCandidateGroup
import com.mamba.picme.domain.turn.TurnContext
import com.mamba.picme.domain.turn.TurnOrigin
import com.mamba.picme.domain.turn.TurnRuntimeOwner
import kotlin.test.Test
import kotlin.test.assertEquals

class StandardArtifactDraftFactoryTest {
    private val context = TurnContext(
        "turn-1", "session-1", TurnOrigin.TEXT, IntentId.OPEN_QA,
        TurnRuntimeOwner.LOCAL, null, ReplyLanguage.ENGLISH,
    )

    @Test
    fun producesStableTypedDraftsForBothPlatforms() {
        val html = StandardArtifactDraftFactory.html(context, "<p>hello</p>", "Example", "inline")
        val chart = StandardArtifactDraftFactory.chart(context, "<svg/>")
        val edit = StandardArtifactDraftFactory.editResult(context, "file:///edit.jpg", "Done", listOf("Next"))
        val group = OptimizeCandidateGroup("file:///source.jpg", "portrait", 0, emptyList(), emptyList(), 0)
        val optimize = StandardArtifactDraftFactory.optimize(context, "message-1", group)

        assertEquals(ArtifactKind.HTML, html.kind)
        assertEquals("html", html.slot)
        assertEquals("Example", html.metadata["summary"])
        assertEquals(ArtifactKind.CHART, chart.kind)
        assertEquals("file:///edit.jpg", (edit.content as ArtifactContent.Reference).ref)
        assertEquals(group, ArtifactPayloadCodec.optimizeCandidates((optimize.content as ArtifactContent.Text).value))
        assertEquals("message-1", optimize.metadata["messageId"])
    }
}
