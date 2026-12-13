@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.mamba.picme.domain.artifact

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import platform.Foundation.NSFileManager
import platform.Foundation.NSTemporaryDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.time.Clock

class IosArtifactStoreTest {
    private val root = "${NSTemporaryDirectory()}artifact-store-${Clock.System.now().toEpochMilliseconds()}"
    private val store = IosArtifactStore(directoryPath = root)

    @AfterTest
    fun tearDown() {
        NSFileManager.defaultManager.removeItemAtPath(root, error = null)
    }

    @Test
    fun commitSurvivesRestartAndNotifiesObserver() = runTest {
        val first = store.commit(draft("r1", "root = Card([])"))

        val restored = IosArtifactStore(directoryPath = root)
        assertEquals(first, restored.revision("a", "r1"))
        assertEquals("s", restored.artifact("a")?.sessionId)
        assertEquals(first, store.observe("a").first()?.let { restored.revision(it.artifactId, it.currentRevisionId) })
    }

    @Test
    fun revisionIdentityIsImmutableAndNewRevisionKeepsHistory() = runTest {
        store.commit(draft("r1", "one"))
        assertFailsWith<IllegalArgumentException> { store.commit(draft("r1", "two")) }

        val second = store.commit(draft("r2", "two"))
        assertEquals("r1", second.parentRevisionId)
        assertEquals(2, second.sequence)
        assertEquals("one", (store.revision("a", "r1")?.content as ArtifactContent.Text).value)
        assertEquals("two", (store.revision("a", "r2")?.content as ArtifactContent.Text).value)
        assertEquals("r2", store.artifact("a")?.currentRevisionId)
    }

    @Test
    fun failedTurnCleanupAndSessionDeletionAreScoped() = runTest {
        store.commit(draft("r1", "one"))
        store.commit(draft("r1", "other", artifactId = "b", sessionId = "other", turnId = "t2"))
        store.commit(draft("r1", "orphan", artifactId = "c", turnId = "failed"))

        store.deleteUnreferenced("failed", emptySet())
        assertNull(store.artifact("c"))
        assertEquals("a", store.artifact("a")?.artifactId)

        store.deleteSession("s")
        assertNull(store.artifact("a"))
        assertEquals("b", store.artifact("b")?.artifactId)
    }

    @Test
    fun artifactIdsCannotEscapePrivateDirectory() = runTest {
        assertFailsWith<IllegalArgumentException> { store.commit(draft("r1", "bad", artifactId = "../escape")) }
    }

    private fun draft(
        revisionId: String,
        text: String,
        artifactId: String = "a",
        sessionId: String = "s",
        turnId: String = "t1",
    ) = ArtifactDraft(
        artifactId = artifactId,
        sessionId = sessionId,
        kind = ArtifactKind.GENUI,
        slot = "response",
        revisionId = revisionId,
        content = ArtifactContent.Text(text, "application/x-openui"),
        rendererHint = RendererHint.OPENUI,
        fallbackSummary = text,
        trustDomain = ArtifactTrustDomain.FIRST_PARTY,
        originTurnId = turnId,
        taskId = null,
        metadata = mapOf("source" to "test"),
    )
}
