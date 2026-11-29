package com.mamba.picme.server.agent

import kotlinx.coroutines.Job
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [AgentRoundGate] 租约语义单元测试：独占占用、配对释放、释放后可再占用、显式取消在跑轮。
 */
class AgentRoundGateTest {

    @Test
    fun `same user acquires once, second acquire rejected until release`() {
        val gate = AgentRoundGate()
        val lease = gate.tryAcquire("hashA", Job())
        assertNotNull(lease)
        assertNull(gate.tryAcquire("hashA", Job()))
        assertEquals(1, gate.activeCount())

        gate.release("hashA", lease!!)
        assertEquals(0, gate.activeCount())
        assertNotNull(gate.tryAcquire("hashA", Job()))
    }

    @Test
    fun `different users are independent`() {
        val gate = AgentRoundGate()
        val leaseA = gate.tryAcquire("hashA", Job())!!
        val leaseB = gate.tryAcquire("hashB", Job())!!
        assertEquals(2, gate.activeCount())

        gate.release("hashA", leaseA)
        assertNull(gate.tryAcquire("hashB", Job()))
        assertNotNull(gate.tryAcquire("hashA", Job()))
        gate.release("hashB", leaseB)
    }

    @Test
    fun `stale release of a replaced lease does not evict the new occupant`() {
        val gate = AgentRoundGate()
        val first = gate.tryAcquire("hashA", Job())!!
        gate.release("hashA", first)
        val second = gate.tryAcquire("hashA", Job())!!

        // 旧租约迟到的 finally 释放（ABA）：不得误删后继轮的占用
        gate.release("hashA", first)
        assertEquals(1, gate.activeCount())
        assertNull(gate.tryAcquire("hashA", Job()))
        gate.release("hashA", second)
    }

    @Test
    fun `cancel cancels the running round job and release unblocks awaitReleased`() = runTest {
        val gate = AgentRoundGate()
        val job = Job()
        val lease = gate.tryAcquire("hashA", job)!!

        assertTrue(gate.cancel("hashA"))
        assertTrue(job.isCancelled)
        assertFalse("lease stays held until the round unwinds", gate.awaitReleased("hashA", 1_000))
        assertEquals(1, gate.activeCount())

        gate.release("hashA", lease)
        assertTrue("released lease reports released", gate.awaitReleased("hashA", 1_000))
        assertEquals(0, gate.activeCount())
    }

    @Test
    fun `cancel unknown user is a no-op`() = runTest {
        val gate = AgentRoundGate()
        assertFalse(gate.cancel("nobody"))
        assertTrue(gate.awaitReleased("nobody", 1_000))
        assertEquals(0, gate.activeCount())
    }

    @Test
    fun `cancel before attach cancels the job as soon as it registers`() {
        val gate = AgentRoundGate()
        val lease = gate.tryAcquire("hashA")!!
        assertTrue(gate.cancel("hashA"))

        // 取消先于 SSE body 协程注册到达：attach 即补取消，关闭竞态窗
        val job = Job()
        lease.attach(job)
        assertTrue("late-attached job must be cancelled immediately", job.isCancelled)
        gate.release("hashA", lease)
        assertEquals(0, gate.activeCount())
    }
}
