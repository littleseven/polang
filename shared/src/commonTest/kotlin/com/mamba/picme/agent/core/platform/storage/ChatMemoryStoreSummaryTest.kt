package com.mamba.picme.agent.core.platform.storage

import com.mamba.picme.agent.core.inference.remote.koog.CompactionSlots
import com.mamba.picme.agent.core.inference.remote.koog.SessionCompaction
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.test.runTest

/**
 * M2 摘要存取契约测试（US-2.3）。
 */
class ChatMemoryStoreSummaryTest {

    private class InMemoryStore : ChatMemoryStore {
        private val history = mutableMapOf<String, List<ai.koog.prompt.message.Message>>()
        private val summaries = mutableMapOf<String, SessionCompaction>()

        override suspend fun load(sessionId: String) = history[sessionId] ?: emptyList()
        override suspend fun save(sessionId: String, messages: List<ai.koog.prompt.message.Message>) {
            history[sessionId] = messages
        }

        override suspend fun clear(sessionId: String) {
            history.remove(sessionId)
            summaries.remove(sessionId)
        }

        override suspend fun loadSummary(sessionId: String): SessionCompaction? = summaries[sessionId]
        override suspend fun saveSummary(sessionId: String, summary: SessionCompaction) {
            summaries[sessionId] = summary
        }

        override suspend fun clearSummary(sessionId: String) {
            summaries.remove(sessionId)
        }
    }

    private fun summary(version: Int, turnId: Int) = SessionCompaction(
        version = version,
        slots = CompactionSlots(
            intent = "intent-$version",
            decisions = listOf("d$version"),
            todos = listOf("t$version"),
            entities = listOf("e$version"),
        ),
        compactedUpToTurnId = turnId,
        createdAt = version * 1000L,
    )

    @Test
    fun `summary store contract supports round-trip overwrite isolation and idempotent clear`() = runTest {
        val store = InMemoryStore()
        assertNull(store.loadSummary("never-compacted"))

        val v1 = summary(version = 1, turnId = 2)
        val v2 = summary(version = 2, turnId = 5)
        store.saveSummary("s1", v1)
        assertEquals(v1, store.loadSummary("s1"))
        store.saveSummary("s1", v2)
        assertEquals(v2, store.loadSummary("s1"))

        store.saveSummary("s2", summary(version = 9, turnId = 9))
        assertEquals(2, store.loadSummary("s1")?.version)
        assertEquals(9, store.loadSummary("s2")?.version)

        store.clearSummary("nothing")
        store.clearSummary("s1")
        assertNull(store.loadSummary("s1"))
        store.clear("s2")
        assertNull(store.loadSummary("s2"))
    }
}
