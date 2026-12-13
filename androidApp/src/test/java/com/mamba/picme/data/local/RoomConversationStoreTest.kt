package com.mamba.picme.data.local

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.mamba.picme.data.artifact.AndroidArtifactStore
import com.mamba.picme.domain.artifact.ArtifactContent
import com.mamba.picme.domain.artifact.ArtifactDraft
import com.mamba.picme.domain.artifact.ArtifactKind
import com.mamba.picme.domain.artifact.ArtifactTrustDomain
import com.mamba.picme.domain.artifact.RendererHint
import com.mamba.picme.domain.chat.MessagePart
import com.mamba.picme.domain.chat.ModelInputRole
import com.mamba.picme.domain.turn.TurnPresentation
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class RoomConversationStoreTest {
    private lateinit var db: AppDatabase
    private lateinit var artifacts: AndroidArtifactStore
    private lateinit var store: RoomConversationStore

    @Before fun setUp() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        artifacts = AndroidArtifactStore(db)
        store = RoomConversationStore(db, artifacts)
        db.chatSessionDao().insertSession(ChatSessionEntity("s1", "Chat"))
    }

    @After fun tearDown() = db.close()

    @Test fun commitTurnUsesStableAgentIdAndReplacesInPlace() = runTest {
        store.commitTurn(presentation("r1"), listOf(draft("r1")))
        store.commitTurn(presentation("r2"), listOf(draft("r2")))

        val rows = db.chatMessageDao().getMessagesBySession("s1").first()
        assertEquals(listOf("agent_turn-1"), rows.map { it.id })
        assertEquals("data_artifact", rows.single().type)
        assertEquals("r2", rows.single().decodeParts().filterIsInstance<MessagePart.ArtifactRef>().single().revisionId)
        assertEquals("r2", artifacts.revision("a1", "r2")?.revisionId)
    }

    @Test fun appendUserUsesTheSameConversationBoundary() = runTest {
        store.appendUser("s1", "北京照片")

        val row = db.chatMessageDao().getMessagesBySession("s1").first().single()
        assertEquals(ModelInputRole.USER.roomValueForTest(), row.role)
        assertEquals("北京照片", row.content)
    }

    @Test fun messageFailureCleansOnlyUnreferencedTurnArtifacts() = runTest {
        val failing = RoomConversationStore(
            db = db,
            artifacts = artifacts,
            beforeMessageWrite = { error("simulated write failure") },
        )

        runCatching { failing.commitTurn(presentation("r1"), listOf(draft("r1"))) }

        assertNull(artifacts.observe("a1").first())
        assertEquals(0, db.artifactDao().countRevisions())
    }

    @Test fun readArtifactRestoresTheReferencedRevisionForMutationUseCases() = runTest {
        store.commitTurn(presentation("r1"), listOf(draft("r1")))

        val restored = store.readArtifact("agent_turn-1")

        assertEquals("a1", restored?.artifactId)
        assertEquals("r1", restored?.revisionId)
        assertEquals("local://scan/abc#photos", (restored?.content as? ArtifactContent.Reference)?.ref)
    }

    private fun presentation(revisionId: String) = TurnPresentation(
        turnId = "turn-1",
        sessionId = "s1",
        parts = listOf(MessagePart.ArtifactRef("p0", "a1", revisionId, "照片")),
        performance = null,
    )

    private fun draft(revisionId: String) = ArtifactDraft(
        artifactId = "a1",
        sessionId = "s1",
        kind = ArtifactKind.PHOTO_SET,
        slot = "primary_photo_set",
        revisionId = revisionId,
        content = ArtifactContent.Reference("local://scan/abc#photos", "application/x-polang-photo-set"),
        rendererHint = RendererHint.NATIVE_PHOTO_GRID,
        fallbackSummary = "照片",
        trustDomain = ArtifactTrustDomain.FIRST_PARTY,
        originTurnId = "turn-1",
        taskId = null,
    )

    private fun ModelInputRole.roomValueForTest() = if (this == ModelInputRole.USER) "user" else "agent"
}
