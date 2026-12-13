package com.mamba.picme.domain.artifact

import com.mamba.picme.agent.core.intent.IntentId
import com.mamba.picme.agent.core.model.context.ReplyLanguage
import com.mamba.picme.domain.turn.TurnContext
import com.mamba.picme.domain.turn.TurnOrigin
import com.mamba.picme.domain.turn.TurnRuntimeOwner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PhotoSetArtifactFactoryTest {
    private val context = TurnContext(
        turnId = "turn-1",
        sessionId = "session-1",
        origin = TurnOrigin.TEXT,
        intent = IntentId.VIEW_PHOTOS,
        runtimeOwner = TurnRuntimeOwner.LOCAL,
        traceId = null,
        replyLanguage = ReplyLanguage.SIMPLIFIED_CHINESE,
    )

    @Test fun create_buildsOneNativePhotoGridArtifact() {
        val draft = PhotoSetArtifactFactory.create(
            context = context,
            query = "北京照片",
            total = 103,
            handle = "local://scan/abc123#photos",
        )

        assertEquals(ArtifactKind.PHOTO_SET, draft.kind)
        assertEquals("primary_photo_set", draft.slot)
        assertEquals(RendererHint.NATIVE_PHOTO_GRID, draft.rendererHint)
        assertEquals(ArtifactTrustDomain.FIRST_PARTY, draft.trustDomain)
        assertEquals("photo-turn-1", draft.artifactId)
        val program = (draft.content as ArtifactContent.Text).value
        assertTrue(program.contains("root = Card(["))
        assertTrue(program.contains("PhotoGrid("))
        assertTrue(program.contains("local://scan/abc123#photos"))
        assertTrue(program.contains("103 张"))
        assertTrue(program.contains("@Navigate(\"scan_photos\", \"abc123\")"))
        assertFalse(program.contains("Html("))
        assertFalse(program.contains("render_html"))
    }

    @Test fun create_escapesUserQueryAndLimitsInitialGrid() {
        val draft = PhotoSetArtifactFactory.create(context, "北京\"精选", 2, "local://scan/abc#photos")
        val program = (draft.content as ArtifactContent.Text).value

        assertTrue(program.contains("北京\\\"精选"))
        assertEquals(2, Regex("photos\\[\\d+\\]\\.id").findAll(program).count())
    }
}
