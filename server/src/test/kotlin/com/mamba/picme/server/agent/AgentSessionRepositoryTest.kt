package com.mamba.picme.server.agent

import com.mamba.picme.server.util.TestDb
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class AgentSessionRepositoryTest {

    @Before
    fun setUp() {
        TestDb.init(AgentSessions, AgentEvents)
    }

    @Test
    fun `create, find, and listByOwner enforce uniqueness and owner isolation`() = runBlocking {
        val s1 = AgentSessionRepository.create("hashA", AgentChannelKind.GATEWAY, "deepseek-chat")
        AgentSessionRepository.create("hashB", AgentChannelKind.GATEWAY, "m")
        val s3 = AgentSessionRepository.create("hashA", AgentChannelKind.BYOK, "kimi-k2.6")

        assertEquals(AgentSessionStatus.RUNNING, s1.status)
        assertEquals(AgentChannelKind.GATEWAY, s1.channelKind)
        assertNotEquals(s1.id, s3.id)
        assertNull(s1.finishedAt)
        assertEquals(s1.id, AgentSessionRepository.find(s1.id)?.id)
        assertNull(AgentSessionRepository.find("no-such-id"))
        assertEquals(listOf(s3.id, s1.id), AgentSessionRepository.listByOwner("hashA").map { it.id })
    }

    @Test
    fun `updateStatus stamps finishedAt only on terminal status and rejects unknown id`() = runBlocking {
        val s = AgentSessionRepository.create("hashA", AgentChannelKind.GATEWAY, "m")
        assertTrue(AgentSessionRepository.updateStatus(s.id, AgentSessionStatus.PAUSED))
        val paused = AgentSessionRepository.find(s.id)!!
        assertEquals(AgentSessionStatus.PAUSED, paused.status)
        assertNull(paused.finishedAt)

        assertTrue(AgentSessionRepository.updateStatus(s.id, AgentSessionStatus.FINISHED))
        val finished = AgentSessionRepository.find(s.id)!!
        assertEquals(AgentSessionStatus.FINISHED, finished.status)
        assertTrue(finished.finishedAt != null && finished.updatedAt >= finished.createdAt)

        assertFalse(AgentSessionRepository.updateStatus("ghost", AgentSessionStatus.ERROR))
    }
}
