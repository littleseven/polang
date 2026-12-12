package com.mamba.picme.features.chat

import com.mamba.picme.agent.core.model.command.CommandRisk
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WriteConfirmationControllerTest {

    @Test
    fun `request confirms rejects and works again across script restarts`() = runTest {
        val controller = WriteConfirmationController()
        controller.onScriptStarted()

        val confirmDeferred = async { controller.request("delete_media", CommandRisk.DESTRUCTIVE, 2, listOf("u1", "u2")) }
        runCurrent()
        val pending = controller.pending.value!!
        assertEquals("delete_media", pending.method)
        assertEquals(CommandRisk.DESTRUCTIVE, pending.risk)
        assertEquals(2, pending.targetCount)
        assertEquals(listOf("u1", "u2"), pending.previewUris)
        controller.resolve(true)
        assertTrue(confirmDeferred.await())
        assertNull(controller.pending.value)

        val rejectDeferred = async { controller.request("select_media", CommandRisk.REVERSIBLE_WRITE, 1, emptyList()) }
        runCurrent()
        controller.resolve(false)
        assertFalse(rejectDeferred.await())
        assertNull(controller.pending.value)

        controller.onScriptEnded()
        controller.onScriptStarted()
        val restartDeferred = async { controller.request("favorite_media", CommandRisk.REVERSIBLE_WRITE, 1, emptyList()) }
        runCurrent()
        assertNotNull(controller.pending.value)
        controller.resolve(true)
        assertTrue(restartDeferred.await())
    }

    @Test
    fun `ended script rejects in-flight and subsequent requests without dialog`() = runTest {
        val controller = WriteConfirmationController()
        assertFalse(controller.request("delete_media", CommandRisk.DESTRUCTIVE, 1, emptyList()))
        assertNull(controller.pending.value)

        controller.onScriptStarted()
        val deferred = async { controller.request("delete_media", CommandRisk.DESTRUCTIVE, 3, listOf("u1")) }
        runCurrent()
        assertNotNull(controller.pending.value)

        controller.onScriptEnded()
        assertFalse(deferred.await())
        assertNull(controller.pending.value)
    }
}
