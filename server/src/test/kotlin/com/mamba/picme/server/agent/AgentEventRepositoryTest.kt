package com.mamba.picme.server.agent

import com.mamba.picme.server.util.TestDb
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class AgentEventRepositoryTest {

    @Before
    fun setUp() {
        TestDb.init(AgentSessions, AgentEvents)
    }

    private suspend fun newSession(tokenHash: String = "hashA"): AgentSession =
        AgentSessionRepository.create(tokenHash, AgentChannelKind.GATEWAY, "m")

    @Test
    fun `append, listBySession, and typed payload readback enforce order, pagination, and isolation`() = runBlocking {
        val s = newSession()
        val e1 = AgentEventRepository.append(s.id, AgentEventSource.USER, AgentEventRole.USER, payload = AgentEventPayload.Message("hi"))
        val e2 = AgentEventRepository.append(s.id, AgentEventSource.AGENT, AgentEventRole.ASSISTANT, parentId = e1.id, payload = AgentEventPayload.Message("hello"))
        val e3 = AgentEventRepository.append(s.id, AgentEventSource.AGENT, AgentEventRole.TOOL, payload = AgentEventPayload.Observation(99L, "ok", false))
        val e4 = AgentEventRepository.append(s.id, AgentEventSource.USER, AgentEventRole.USER, payload = AgentEventPayload.Message("m4"))
        val e5 = AgentEventRepository.append(s.id, AgentEventSource.USER, AgentEventRole.USER, payload = AgentEventPayload.Message("m5"))

        assertTrue(e2.id > e1.id)
        assertEquals(AgentEventType.MESSAGE, e1.type)
        assertEquals(e1.id, e2.parentId)

        val ids = listOf(e1.id, e2.id, e3.id, e4.id, e5.id)
        assertEquals(ids, AgentEventRepository.listBySession(s.id).map { it.id })
        assertEquals(ids.drop(2), AgentEventRepository.listBySession(s.id, afterId = ids[1]).map { it.id })
        assertEquals(ids.take(2), AgentEventRepository.listBySession(s.id, limit = 2).map { it.id })
        assertEquals(AgentEventPayload.Observation(99L, "ok", false), AgentEventRepository.listBySession(s.id)[2].payload)

        val other = newSession("hashB")
        assertTrue(AgentEventRepository.listBySession(other.id).isEmpty())
    }

    @Test
    fun `pendingActions returns unmatched actions in order and ignores other sessions`() = runBlocking {
        val s1 = newSession("hashA")
        val s2 = newSession("hashB")
        val a1 = AgentEventRepository.append(s1.id, AgentEventSource.AGENT, AgentEventRole.ASSISTANT, payload = AgentEventPayload.Action("gallery.search", "{}", false))
        val a2 = AgentEventRepository.append(s1.id, AgentEventSource.AGENT, AgentEventRole.ASSISTANT, payload = AgentEventPayload.Action("media.trash", "{}", true))
        val a3 = AgentEventRepository.append(s1.id, AgentEventSource.AGENT, AgentEventRole.ASSISTANT, payload = AgentEventPayload.Action("t3", "{}", false))

        AgentEventRepository.append(s1.id, AgentEventSource.ENVIRONMENT, AgentEventRole.TOOL, payload = AgentEventPayload.Observation(a1.id, "done"))
        // Cross-session forged observation must NOT clear s1 pending
        AgentEventRepository.append(s2.id, AgentEventSource.ENVIRONMENT, AgentEventRole.TOOL, payload = AgentEventPayload.Observation(a2.id, "forged"))

        assertEquals(listOf(a2.id, a3.id), AgentEventRepository.pendingActions(s1.id).map { it.id })
        assertTrue(AgentEventRepository.pendingActions(s2.id).isEmpty())
    }
}
