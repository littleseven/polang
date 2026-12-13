package com.mamba.picme.data.artifact

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.mamba.picme.data.local.AppDatabase
import com.mamba.picme.domain.artifact.ArtifactContent
import com.mamba.picme.domain.artifact.ArtifactDraft
import com.mamba.picme.domain.artifact.ArtifactKind
import com.mamba.picme.domain.artifact.ArtifactTrustDomain
import com.mamba.picme.domain.artifact.RendererHint
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class AndroidArtifactStoreTest {
    private lateinit var db: AppDatabase
    private lateinit var store: AndroidArtifactStore

    @Before fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        store = AndroidArtifactStore(db, clock = { 100L })
    }

    @After fun tearDown() = db.close()

    @Test fun committedRevisionSurvivesStoreRecreation() = runTest {
        store.commit(draft())

        val restored = AndroidArtifactStore(db, clock = { 200L })
        assertEquals("r1", restored.revision("a1", "r1")?.revisionId)
        assertEquals("r1", restored.observe("a1").first()?.currentRevisionId)
    }

    @Test fun revisionsAreImmutableAndContentHashIsSharedByValue() = runTest {
        val first = store.commit(draft())
        val second = store.commit(draft(revisionId = "r2", text = "new"))
        val sameTextOtherArtifact = store.commit(draft(artifactId = "a2", revisionId = "r1", text = "old"))

        assertEquals("old", (store.revision("a1", "r1")?.content as ArtifactContent.Text).value)
        assertEquals("new", (second.content as ArtifactContent.Text).value)
        assertEquals(first.contentHash, sameTextOtherArtifact.contentHash)
        assertNotEquals(first.contentHash, second.contentHash)
        assertEquals("r2", store.observe("a1").first()?.currentRevisionId)
    }

    @Test fun repeatedCommitIsIdempotent() = runTest {
        store.commit(draft())
        store.commit(draft())

        assertEquals(1, db.artifactDao().countArtifacts())
        assertEquals(1, db.artifactDao().countRevisions())
    }

    @Test fun deleteSessionRemovesOnlyOwnedArtifactsAndRevisions() = runTest {
        store.commit(draft())
        store.commit(draft(artifactId = "a2", sessionId = "s2"))

        store.deleteSession("s1")

        assertNull(store.observe("a1").first())
        assertEquals("a2", store.observe("a2").first()?.artifactId)
        assertTrue(db.artifactDao().allRevisions().none { it.artifactId == "a1" })
    }

    private fun draft(
        artifactId: String = "a1",
        sessionId: String = "s1",
        revisionId: String = "r1",
        text: String = "old",
    ) = ArtifactDraft(
        artifactId = artifactId,
        sessionId = sessionId,
        kind = ArtifactKind.GENUI,
        slot = "primary",
        revisionId = revisionId,
        content = ArtifactContent.Text(text, "text/plain"),
        rendererHint = RendererHint.OPENUI,
        fallbackSummary = text,
        trustDomain = ArtifactTrustDomain.FIRST_PARTY,
        originTurnId = "turn-1",
        taskId = null,
    )
}
