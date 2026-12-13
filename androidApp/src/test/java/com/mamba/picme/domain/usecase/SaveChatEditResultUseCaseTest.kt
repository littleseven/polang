package com.mamba.picme.domain.usecase

import com.mamba.picme.agent.core.intent.IntentId
import com.mamba.picme.agent.core.model.context.ReplyLanguage
import com.mamba.picme.domain.artifact.ArtifactContent
import com.mamba.picme.domain.artifact.ArtifactDraft
import com.mamba.picme.domain.artifact.ArtifactKind
import com.mamba.picme.domain.artifact.ArtifactTrustDomain
import com.mamba.picme.domain.artifact.RendererHint
import com.mamba.picme.domain.chat.ConversationStore
import com.mamba.picme.domain.repository.ChatImageStore
import com.mamba.picme.domain.turn.TurnContext
import com.mamba.picme.domain.turn.TurnOrigin
import com.mamba.picme.domain.turn.TurnRuntimeOwner
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import io.mockk.unmockkAll
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SaveChatEditResultUseCaseTest {
    private val conversation = mockk<ConversationStore>(relaxed = true)
    private val images = mockk<ChatImageStore>(relaxed = true)

    @After
    fun tearDown() = unmockkAll()

    @Test
    fun `happy path copies artifact to gallery and commits a new saved revision`() = runTest {
        val src = java.io.File(System.getProperty("java.io.tmpdir"), "polang_save_test_${System.nanoTime()}.jpg")
            .apply { writeBytes(ByteArray(10)) }
        try {
            val draft = draft("file://${src.absolutePath}", saved = false)
            coEvery { conversation.readArtifact("m1") } returns draft
            coEvery { images.copyToGallery(any()) } returns "content://media/external/images/media/77"

            val result = SaveChatEditResultUseCase(images, conversation).execute("m1")

            assertTrue(result.isSuccess)
            assertEquals("content://media/external/images/media/77", result.getOrNull())
            coVerify { images.copyToGallery(src.absolutePath) }
            coVerify { images.markSaved(src.absolutePath) }
            coVerify {
                conversation.replaceArtifact(
                    "m1",
                    match {
                        it.artifactId == draft.artifactId && it.revisionId != draft.revisionId &&
                            (it.content as ArtifactContent.Reference).ref == "content://media/external/images/media/77" &&
                            it.metadata["saved"] == "true"
                    },
                )
            }
        } finally {
            src.delete()
        }
    }

    @Test
    fun `idempotent saved artifact does not copy again`() = runTest {
        coEvery { conversation.readArtifact("m1") } returns
            draft("content://media/external/images/media/77", saved = true)

        val result = SaveChatEditResultUseCase(images, conversation).execute("m1")

        assertTrue(result.isSuccess)
        assertEquals("content://media/external/images/media/77", result.getOrNull())
        coVerify(exactly = 0) { images.copyToGallery(any()) }
        coVerify(exactly = 0) { conversation.replaceArtifact(any(), any()) }
    }

    @Test
    fun `missing source file fails without changing artifact`() = runTest {
        coEvery { conversation.readArtifact("m1") } returns draft("file:///x/gone.jpg", saved = false)

        val result = SaveChatEditResultUseCase(images, conversation).execute("m1")

        assertTrue(result.isFailure)
        coVerify(exactly = 0) { conversation.replaceArtifact(any(), any()) }
        coVerify(exactly = 0) { images.markSaved(any()) }
    }

    @Test
    fun `text or missing artifact is not saveable`() = runTest {
        coEvery { conversation.readArtifact("m1") } returns null

        val result = SaveChatEditResultUseCase(images, conversation).execute("m1")

        assertTrue(result.isFailure)
        coVerify(exactly = 0) { conversation.replaceArtifact(any(), any()) }
    }

    private fun draft(ref: String, saved: Boolean): ArtifactDraft {
        val context = TurnContext(
            "turn-1", "default", TurnOrigin.TASK, IntentId.EDIT_IMAGE,
            TurnRuntimeOwner.LOCAL, null, ReplyLanguage.ENGLISH,
        )
        return ArtifactDraft(
            artifactId = "edit-turn-1",
            sessionId = context.sessionId,
            kind = ArtifactKind.EDIT_RESULT,
            slot = "edit_result",
            revisionId = "r1",
            content = ArtifactContent.Reference(ref, "image/*"),
            rendererHint = RendererHint.NATIVE_EDIT_RESULT,
            fallbackSummary = "Edited",
            trustDomain = ArtifactTrustDomain.FIRST_PARTY,
            originTurnId = context.turnId,
            metadata = mapOf("saved" to saved.toString()),
        )
    }
}
