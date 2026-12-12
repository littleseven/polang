package com.mamba.picme.domain.trash

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TrashSessionControllerTest {

    private class FakeIpcException(message: String) : Exception(message)

    private class FakeBackend : TrashBackend {
        override val isSupported: Boolean = true
        var trashed = mutableSetOf<String>()
        var failNextBuild = false
        var buildTrashCalls = 0
        var silentTrashResult: List<String>? = null

        override fun buildTrashToken(uris: List<String>): Any {
            buildTrashCalls++
            if (failNextBuild) throw FakeIpcException("ipc fail")
            return "trash-token"
        }

        override fun buildRestoreToken(uris: List<String>): Any = "restore-token"
        override fun queryExisting(uris: List<String>): List<String> = uris.filter { it !in trashed }
        override suspend fun trySilentTrash(uris: List<String>): List<String>? = silentTrashResult
        fun simulateUserAllowed(uris: List<String>) { trashed.addAll(uris) }
    }

    private class UnsupportedBackend : TrashBackend {
        override val isSupported: Boolean = false
        override fun buildTrashToken(uris: List<String>): Any = error("unreachable")
        override fun buildRestoreToken(uris: List<String>): Any = error("unreachable")
        override fun queryExisting(uris: List<String>): List<String> = emptyList()
        override suspend fun trySilentTrash(uris: List<String>): List<String>? = null
    }

    private class FakeGate(
        private val decisionProvider: () -> TrashGuidanceDecision = { TrashGuidanceDecision.KeepSystemConfirm },
    ) : TrashGuidanceGate {
        var askCalls = 0
        override suspend fun ask(): TrashGuidanceDecision {
            askCalls++
            return decisionProvider()
        }
    }

    private fun newController(scope: TestScope, backend: TrashBackend, guidanceGate: TrashGuidanceGate? = null) =
        TrashSessionController(backend, scope, StandardTestDispatcher(scope.testScheduler), guidanceGate)

    private fun TestScope.collectOutcomes(controller: TrashSessionController, sink: MutableList<TrashOutcome>): Job =
        launch { controller.outcomes.toList(sink) }

    @Test
    fun `single-slot guard rejects concurrent, empty, and in-flight requests and handles build or unsupported errors`() = runTest {
        val backend = FakeBackend()
        val c = newController(this, backend)
        assertFalse(c.requestTrash(emptyList()))
        assertTrue(c.requestTrash(listOf("a"), tag = "cat:screenshots"))
        assertFalse(c.requestTrash(listOf("b"))) // in-flight rejected
        advanceUntilIdle()
        assertEquals(listOf("a"), c.pendingRequest.value?.uris)
        assertEquals("trash-token", c.pendingRequest.value?.token)
        assertEquals("cat:screenshots", c.pendingRequest.value?.tag)
        assertFalse(c.requestTrash(listOf("b")))
        assertFalse(c.requestRestore(listOf("b")))

        // Build failure
        val failC = newController(this, FakeBackend().apply { failNextBuild = true })
        failC.requestTrash(listOf("a"))
        advanceUntilIdle()
        assertNull(failC.pendingRequest.value)
        assertTrue(failC.errorEvent.value)
        failC.consumeErrorEvent()
        assertFalse(failC.errorEvent.value)

        // Unsupported backend
        val unsupC = newController(this, UnsupportedBackend())
        assertFalse(unsupC.isSupported)
        val received = mutableListOf<TrashOutcome>()
        val job = collectOutcomes(unsupC, received)
        advanceUntilIdle()
        unsupC.requestTrash(listOf("a"))
        unsupC.requestRestore(listOf("a"))
        advanceUntilIdle()
        assertNull(unsupC.pendingRequest.value)
        assertTrue(unsupC.errorEvent.value)
        assertEquals(listOf(TrashOutcome.Unsupported, TrashOutcome.Unsupported), received)
        job.cancel()
    }

    @Test
    fun `system trash consent handles full success, partial rejection, and denial`() = runTest {
        val backend = FakeBackend()
        val c = newController(this, backend)
        val received = mutableListOf<TrashOutcome>()
        val job = collectOutcomes(c, received)
        advanceUntilIdle()

        c.requestTrash(listOf("a", "b"))
        advanceUntilIdle()
        backend.simulateUserAllowed(listOf("a", "b"))
        c.onTrashResult(ok = true)
        advanceUntilIdle()
        assertNull(c.pendingRequest.value)
        assertEquals(listOf("a", "b"), (received.last() as TrashOutcome.Trashed).trashedUris)
        assertFalse(c.partialNotice.value)

        backend.trashed.clear()
        c.requestTrash(listOf("a", "b"), tag = "cat:x")
        advanceUntilIdle()
        backend.simulateUserAllowed(listOf("a"))
        c.onTrashResult(ok = true)
        advanceUntilIdle()
        val partial = received.last() as TrashOutcome.Trashed
        assertEquals(listOf("a"), partial.trashedUris)
        assertEquals("cat:x", partial.tag)
        assertTrue(c.partialNotice.value)
        c.consumePartialNotice()
        assertFalse(c.partialNotice.value)

        c.requestTrash(listOf("c"))
        advanceUntilIdle()
        c.onTrashResult(ok = false)
        advanceUntilIdle()
        assertEquals(TrashOutcome.Cancelled, received.last())
        assertFalse(c.partialNotice.value)
        job.cancel()
    }

    @Test
    fun `restore flow emits Restored or Cancelled and never uses silent path`() = runTest {
        val backend = FakeBackend().apply { silentTrashResult = listOf("a") }
        val c = newController(this, backend)
        val received = mutableListOf<TrashOutcome>()
        val job = collectOutcomes(c, received)
        advanceUntilIdle()

        c.requestRestore(listOf("a"))
        advanceUntilIdle()
        assertEquals("restore-token", c.pendingRequest.value?.token)
        c.onRestoreResult(ok = true)
        advanceUntilIdle()
        assertEquals(listOf("a"), (received.last() as TrashOutcome.Restored).restoredUris)
        assertNull(c.pendingRequest.value)

        c.requestRestore(listOf("b"))
        advanceUntilIdle()
        c.onRestoreResult(ok = false)
        advanceUntilIdle()
        assertEquals(TrashOutcome.Cancelled, received.last())
        job.cancel()
    }

    @Test
    fun `cancelPendingRequest clears matching pending or in-flight build and frees slot`() = runTest {
        val backend = FakeBackend()
        val c = newController(this, backend)
        val received = mutableListOf<TrashOutcome>()
        val job = collectOutcomes(c, received)
        advanceUntilIdle()

        c.requestTrash(listOf("a"), tag = "preview_swipe_chat")
        advanceUntilIdle()
        c.cancelPendingRequest("preview_swipe_gallery")
        assertEquals(listOf("a"), c.pendingRequest.value?.uris)
        c.cancelPendingRequest("preview_swipe_chat")
        advanceUntilIdle()
        assertNull(c.pendingRequest.value)
        assertEquals(listOf(TrashOutcome.Cancelled), received)

        // Cancel during in-flight token build
        c.requestTrash(listOf("b"), tag = "preview_swipe_memory")
        c.cancelPendingRequest("preview_swipe_memory")
        advanceUntilIdle()
        assertNull(c.pendingRequest.value)
        assertEquals(2, received.size)
        assertTrue(c.requestTrash(listOf("c"), tag = "preview_swipe_memory"))
        advanceUntilIdle()
        assertEquals(listOf("c"), c.pendingRequest.value?.uris)
        job.cancel()
    }

    @Test
    fun `silent trash handles full success, partial fallback, all-failed fallback, and unavailable`() = runTest {
        val fullBackend = FakeBackend().apply { silentTrashResult = listOf("a", "b") }
        val fullC = newController(this, fullBackend)
        val fullOut = mutableListOf<TrashOutcome>()
        val fullJob = collectOutcomes(fullC, fullOut)
        advanceUntilIdle()
        fullC.requestTrash(listOf("a", "b"), tag = "cat:x")
        advanceUntilIdle()
        assertNull(fullC.pendingRequest.value)
        assertEquals(0, fullBackend.buildTrashCalls)
        assertEquals(listOf("a", "b"), (fullOut.single() as TrashOutcome.Trashed).trashedUris)
        fullJob.cancel()

        val partialBackend = FakeBackend().apply { silentTrashResult = listOf("a") }
        val partialC = newController(this, partialBackend)
        val partialOut = mutableListOf<TrashOutcome>()
        val partialJob = collectOutcomes(partialC, partialOut)
        advanceUntilIdle()
        partialC.requestTrash(listOf("a", "b"), tag = "cat:x")
        advanceUntilIdle()
        assertEquals(listOf("a"), (partialOut.single() as TrashOutcome.Trashed).trashedUris)
        assertEquals(listOf("b"), partialC.pendingRequest.value?.uris)
        assertEquals(1, partialBackend.buildTrashCalls)
        assertFalse(partialC.partialNotice.value)
        partialJob.cancel()

        val allFailBackend = FakeBackend().apply { silentTrashResult = emptyList() }
        val allFailC = newController(this, allFailBackend)
        val allFailOut = mutableListOf<TrashOutcome>()
        val allFailJob = collectOutcomes(allFailC, allFailOut)
        advanceUntilIdle()
        allFailC.requestTrash(listOf("a"))
        advanceUntilIdle()
        assertTrue(allFailOut.isEmpty())
        assertEquals(listOf("a"), allFailC.pendingRequest.value?.uris)
        allFailJob.cancel()
    }

    @Test
    fun `guidance gate retries silent trash when enabled, falls back when declined or still unavailable, and skips when silent or restore`() = runTest {
        val enableBackend = FakeBackend()
        val enableGate = FakeGate {
            enableBackend.silentTrashResult = listOf("a", "b")
            TrashGuidanceDecision.Enabled
        }
        val enableC = newController(this, enableBackend, enableGate)
        val enableOut = mutableListOf<TrashOutcome>()
        val enableJob = collectOutcomes(enableC, enableOut)
        advanceUntilIdle()
        enableC.requestTrash(listOf("a", "b"), tag = "cat:x")
        advanceUntilIdle()
        assertEquals(1, enableGate.askCalls)
        assertEquals(0, enableBackend.buildTrashCalls)
        assertEquals(listOf("a", "b"), (enableOut.single() as TrashOutcome.Trashed).trashedUris)
        enableJob.cancel()

        val declineBackend = FakeBackend()
        val declineC = newController(this, declineBackend, FakeGate { TrashGuidanceDecision.KeepSystemConfirm })
        declineC.requestTrash(listOf("a"))
        advanceUntilIdle()
        assertEquals("trash-token", declineC.pendingRequest.value?.token)

        val stillNullBackend = FakeBackend()
        val stillNullGate = FakeGate { TrashGuidanceDecision.Enabled }
        val stillNullC = newController(this, stillNullBackend, stillNullGate)
        stillNullC.requestTrash(listOf("a"))
        advanceUntilIdle()
        assertEquals(1, stillNullGate.askCalls)
        assertEquals("trash-token", stillNullC.pendingRequest.value?.token)

        val engagedBackend = FakeBackend().apply { silentTrashResult = listOf("a") }
        val neverGate = FakeGate { error("gate must not be asked") }
        val engagedC = newController(this, engagedBackend, neverGate)
        engagedC.requestTrash(listOf("a"))
        advanceUntilIdle()
        assertEquals(0, neverGate.askCalls)

        val restoreC = newController(this, FakeBackend(), neverGate)
        restoreC.requestRestore(listOf("a"))
        advanceUntilIdle()
        assertEquals(0, neverGate.askCalls)
        assertEquals("restore-token", restoreC.pendingRequest.value?.token)
    }
}
