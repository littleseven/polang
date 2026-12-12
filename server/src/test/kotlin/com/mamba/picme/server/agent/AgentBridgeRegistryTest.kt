package com.mamba.picme.server.agent

import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentBridgeRegistryTest {

    @Test
    fun `register and complete deliver once, auto-remove, and reject unknown or duplicate`() = runTest {
        val registry = AgentBridgeRegistry()
        assertFalse(registry.complete("tr_ghost", "x"))

        val deferred = registry.register("s1", "tr_aaa")
        assertEquals(1, registry.pendingCount())
        assertTrue(registry.complete("tr_aaa", "找到 3 张"))
        assertFalse(registry.complete("tr_aaa", "second"))
        assertEquals("找到 3 张", deferred.await())
        assertEquals(0, registry.pendingCount())
    }

    @Test
    fun `failAll scopes to session and cancelled deferred cleans up`() = runTest {
        val registry = AgentBridgeRegistry()
        val d1 = registry.register("s1", "tr_a")
        val d2 = registry.register("s2", "tr_b")
        registry.failAll("s1", "connection_closed")
        assertEquals("error: connection_closed", d1.await())
        assertFalse(d2.isCompleted)
        assertEquals(1, registry.pendingCount())

        val job = launch { d2.await() }
        job.cancel()
        d2.cancel()
        assertEquals(0, registry.pendingCount())
    }
}
