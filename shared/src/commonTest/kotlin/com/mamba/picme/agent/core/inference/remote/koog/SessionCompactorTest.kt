package com.mamba.picme.agent.core.inference.remote.koog

import ai.koog.prompt.message.Message
import ai.koog.prompt.message.RequestMetaInfo
import ai.koog.prompt.message.ResponseMetaInfo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

/**
 * M2 压缩执行器单测（US-2.1/2.3/2.5/决策 9，commonTest）。
 */
class SessionCompactorTest {

    private class FakeSummaryGenerator(
        var output: String = "",
        var fail: Boolean = false,
    ) : SummaryGenerator {
        val capturedPrompts = mutableListOf<String>()

        override suspend fun generate(promptText: String): String {
            capturedPrompts.add(promptText)
            if (fail) throw RuntimeException("simulated LLM failure")
            return output
        }
    }

    private class FakeStore : com.mamba.picme.agent.core.platform.storage.ChatMemoryStore {
        val history = mutableMapOf<String, List<Message>>()
        val summaries = mutableMapOf<String, SessionCompaction>()

        override suspend fun load(sessionId: String) = history[sessionId] ?: emptyList()
        override suspend fun save(sessionId: String, messages: List<Message>) {
            history[sessionId] = messages
        }

        override suspend fun clear(sessionId: String) {
            history.remove(sessionId)
            summaries.remove(sessionId)
        }

        override suspend fun loadSummary(sessionId: String) = summaries[sessionId]
        override suspend fun saveSummary(sessionId: String, summary: SessionCompaction) {
            summaries[sessionId] = summary
        }

        override suspend fun clearSummary(sessionId: String) {
            summaries.remove(sessionId)
        }
    }

    private fun user(text: String) = Message.User(text, RequestMetaInfo.Empty)
    private fun assistant(text: String) = Message.Assistant(text, ResponseMetaInfo.Empty)

    private fun longHistory(): List<Message> = buildList {
        repeat(6) { i ->
            add(user("user-$i"))
            add(assistant("assistant-$i " + "x".repeat(8000)))
        }
    }

    private fun compactor(store: FakeStore, generator: FakeSummaryGenerator, budgetTokens: Int = 4000) =
        SessionCompactor(store = store, generator = generator, budgetTokens = budgetTokens)

    @Test
    fun `maybeCompact skips under budget and compacts over budget without mutating history`() = runTest {
        val store = FakeStore()
        store.history["short"] = listOf(user("短"), assistant("回复"))
        val genShort = FakeSummaryGenerator(output = """{"intent":"x"}""")
        compactor(store, genShort).maybeCompact("short")
        assertTrue(genShort.capturedPrompts.isEmpty())
        assertNull(store.loadSummary("short"))

        val history = longHistory()
        store.history["s1"] = history
        val genLong = FakeSummaryGenerator(
            output = """{"intent":"整理相册","decisions":["按日期分组"],"todos":[],"entities":["media://a1"]}""",
        )
        compactor(store, genLong).maybeCompact("s1")
        val summary = store.loadSummary("s1")!!
        assertEquals("整理相册", summary.slots.intent)
        assertEquals(listOf("按日期分组"), summary.slots.decisions)
        assertEquals(listOf("media://a1"), summary.slots.entities)
        assertEquals(1, summary.version)
        assertTrue(summary.compactedUpToTurnId > 0)
        assertEquals(history, store.history["s1"])
    }

    @Test
    fun `maybeCompact merges existing summary increments version and passes prior summary in prompt`() = runTest {
        val store = FakeStore()
        store.history["s1"] = longHistory()
        store.summaries["s1"] = SessionCompaction(
            version = 1,
            slots = CompactionSlots(intent = "旧意图", decisions = listOf("旧决定")),
            compactedUpToTurnId = 2,
            createdAt = 100L,
        )
        val generator = FakeSummaryGenerator(output = """{"intent":"新意图","todos":["新待办"]}""")
        compactor(store, generator).maybeCompact("s1")

        val summary = store.loadSummary("s1")!!
        assertEquals(2, summary.version)
        assertEquals("新意图", summary.slots.intent)
        assertEquals(listOf("旧决定"), summary.slots.decisions)
        assertEquals(listOf("新待办"), summary.slots.todos)
        assertTrue(generator.capturedPrompts.single().contains("旧意图"))
    }

    @Test
    fun `maybeCompact falls back to free text on non-json and skips silently on failure`() = runTest {
        val store = FakeStore()
        store.history["free"] = longHistory()
        compactor(store, FakeSummaryGenerator(output = "这是一段自由文本摘要。")).maybeCompact("free")
        assertEquals("这是一段自由文本摘要。", store.loadSummary("free")?.slots?.intent)

        store.history["fail"] = longHistory()
        compactor(store, FakeSummaryGenerator(fail = true)).maybeCompact("fail")
        assertNull(store.loadSummary("fail"))
    }
}
