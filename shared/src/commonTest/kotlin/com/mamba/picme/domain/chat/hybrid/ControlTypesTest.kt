package com.mamba.picme.domain.chat.hybrid

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ControlTypesTest {

    @Test
    fun `wire names round trip`() {
        assertEquals(RuntimeOwner.LOCAL, RuntimeOwner.fromWire("local"))
        assertEquals(RuntimeOwner.CLOUD, RuntimeOwner.fromWire("cloud"))
        assertNull(RuntimeOwner.fromWire("device"))
        assertEquals(ControlState.TRANSFERRING, ControlState.fromWire("transferring"))
        assertNull(ControlState.fromWire("active "))
        assertEquals(HandoffReason.TIMEOUT, HandoffReason.fromWire("TIMEOUT"))
    }

    @Test
    fun `runId is turnId colon epoch`() {
        val lease = RunLease("s1", "t1", 3, RuntimeOwner.CLOUD, ControlState.ACTIVE, since = 0)
        assertEquals("t1:3", lease.runId)
    }

    @Test
    fun `fencing accepts only current owner epoch while active`() {
        val lease = RunLease("s1", "t1", 2, RuntimeOwner.CLOUD, ControlState.ACTIVE, since = 0)
        assertTrue(lease.accepts(RuntimeOwner.CLOUD, 2))
        assertFalse(lease.accepts(RuntimeOwner.CLOUD, 1), "stale epoch must be rejected")
        assertFalse(lease.accepts(RuntimeOwner.LOCAL, 2), "non-owner must be rejected")
        assertFalse(lease.copy(state = ControlState.TRANSFERRING).accepts(RuntimeOwner.CLOUD, 2), "transferring freezes both sides")
        assertFalse(lease.copy(state = ControlState.CLOSED).accepts(RuntimeOwner.CLOUD, 2))
    }

    @Test
    fun `budget validity and exhaustion`() {
        assertFalse(TurnBudget(24, 23, 600_000, 1_000).exhausted)
        assertTrue(TurnBudget(24, 24, 600_000, 1_000).exhausted, "no room for the next LLM call")
        assertTrue(TurnBudget(24, 3, 600_000, 600_000).exhausted)
        assertFalse(TurnBudget(0, 0, 600_000, 0).valid)
        assertFalse(TurnBudget(24, -1, 600_000, 0).valid)
        assertFalse(TurnBudget(24, 3, 0, 0).valid)
    }
}
