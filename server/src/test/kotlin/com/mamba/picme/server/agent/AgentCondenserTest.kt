package com.mamba.picme.server.agent

import com.mamba.picme.agent.core.inference.remote.koog.CompactionSlots
import com.mamba.picme.agent.core.inference.remote.koog.SessionCompaction
import com.mamba.picme.agent.core.inference.remote.koog.SummaryGenerator
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 云端滚动摘要（2026-12-02）：触发判定 / 候选选择 / 老化输入 / 增量合并 / 失败静默。
 * 预算与保护区口径与 AgentProjection 同源（8000 估算 token，近 3 用户轮）。
 */
class AgentCondenserTest {

    private class FakeGen(var reply: String = DEFAULT_REPLY) : SummaryGenerator {
        var fail = false
        val prompts = mutableListOf<String>()

        override suspend fun generate(promptText: String): String {
            prompts += promptText
            if (fail) error("boom")
            return reply
        }
    }

    private fun msg(id: Long, role: AgentEventRole, content: String) = AgentEvent(
        id, "s1", AgentEventType.MESSAGE,
        if (role == AgentEventRole.USER) AgentEventSource.USER else AgentEventSource.AGENT,
        role, null, AgentEventPayload.Message(content), id,
    )

    private fun program(summary: String) =
        "// summary: $summary\nroot = Column([Card([Markdown(\"大段程序正文 $summary\")])])"

    /** n 个用户轮：用户消息 ≈1200 估算 token + assistant OpenUI 程序；8 轮即超 8000 预算。 */
    private fun heavyTurns(n: Int): List<AgentEvent> = buildList {
        for (i in 1..n) {
            add(msg(i * 2L, AgentEventRole.USER, "问题$i " + "细节".repeat(600)))
            add(msg(i * 2L + 1, AgentEventRole.ASSISTANT, program("卡$i")))
        }
    }

    @Test
    fun `under budget returns null without calling the generator`() = runBlocking {
        val gen = FakeGen()
        assertNull(AgentCondenser(gen).maybeCondense(heavyTurns(3)))
        assertTrue(gen.prompts.isEmpty())
    }

    @Test
    fun `over budget condenses everything outside the protected window`() = runBlocking {
        val gen = FakeGen()
        val result = AgentCondenser(gen).maybeCondense(heavyTurns(8))!!
        // 近 3 个用户轮（第 6/7/8 轮）受保护；候选 = 前 5 轮，upTo = 第 5 轮 assistant 事件 id 11
        assertEquals(11L, result.upToEventId)
        val decoded = SessionCompaction.decode(result.summary)!!
        assertEquals(1, decoded.version)
        assertEquals("统计照片", decoded.slots.intent)
        assertEquals(5, decoded.compactedUpToTurnId)
        // 摘要输入：旧程序只送摘要行，不送整颗程序；保护区不入摘要
        val prompt = gen.prompts.single()
        assertTrue(prompt.contains("[已展示卡片] 卡1"))
        assertFalse(prompt.contains("root ="))
        assertFalse(prompt.contains("问题6"))
        assertTrue(prompt.contains("问题5"))
    }

    @Test
    fun `previous condensation is merged incrementally and only newer turns are candidates`() = runBlocking {
        val gen = FakeGen(reply = """{"intent":"","decisions":["决定B"],"todos":[],"entities":[]}""")
        val early = heavyTurns(5) // ids 2..11，已被上一版摘要覆盖
        val previous = SessionCompaction(
            version = 1,
            slots = CompactionSlots(intent = "旧意图", decisions = listOf("决定A")),
            compactedUpToTurnId = 5,
            createdAt = 0L,
        )
        val condensationEvent = AgentEvent(
            12L, "s1", AgentEventType.CONDENSATION, AgentEventSource.AGENT, AgentEventRole.SYSTEM, null,
            AgentEventPayload.Condensation(summary = SessionCompaction.encode(previous), upToEventId = 11L), 12L,
        )
        val later = heavyTurns(8).map { it.copy(id = it.id + 100) } // ids 102..117，8 轮全新
        val result = AgentCondenser(gen).maybeCondense(early + condensationEvent + later)!!
        // 候选只从 Condensation 之后算起：8 轮中前 5 轮，upTo = 100 + 11
        assertEquals(111L, result.upToEventId)
        val decoded = SessionCompaction.decode(result.summary)!!
        assertEquals(2, decoded.version)
        assertEquals("旧意图", decoded.slots.intent) // 新空保留旧
        assertEquals(listOf("决定A", "决定B"), decoded.slots.decisions) // 去重保序追加
        assertTrue(gen.prompts.single().contains("决定A")) // 旧摘要渲染进 prompt 供增量更新
    }

    @Test
    fun `generator failure yields null`() = runBlocking {
        val gen = FakeGen().apply { fail = true }
        assertNull(AgentCondenser(gen).maybeCondense(heavyTurns(8)))
    }

    @Test
    fun `all turns inside protected window yields null even when over budget`() = runBlocking {
        val gen = FakeGen()
        val huge = heavyTurns(3).map {
            if (it.role == AgentEventRole.USER) it.copy(payload = AgentEventPayload.Message("细节".repeat(5000))) else it
        }
        assertNull(AgentCondenser(gen).maybeCondense(huge))
        assertTrue(gen.prompts.isEmpty())
    }

    private companion object {
        const val DEFAULT_REPLY = """{"intent":"统计照片","decisions":[],"todos":[],"entities":[]}"""
    }
}
