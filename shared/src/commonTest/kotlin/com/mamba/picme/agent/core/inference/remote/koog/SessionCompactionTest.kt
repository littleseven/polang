package com.mamba.picme.agent.core.inference.remote.koog

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * M2 滚动摘要（compaction）数据层单测（US-2.2/2.3/2.5）。
 */
class SessionCompactionTest {

    private fun slots(
        intent: String = "",
        decisions: List<String> = emptyList(),
        todos: List<String> = emptyList(),
        entities: List<String> = emptyList(),
    ) = CompactionSlots(intent = intent, decisions = decisions, todos = todos, entities = entities)

    private fun compaction(
        version: Int = 1,
        slots: CompactionSlots = slots(),
        compactedUpToTurnId: Int = 0,
        createdAt: Long = 1_000L,
    ) = SessionCompaction(
        version = version,
        slots = slots,
        compactedUpToTurnId = compactedUpToTurnId,
        createdAt = createdAt,
    )

    @Test
    fun `parseSlots parses valid json fills defaults and falls back on malformed inputs`() {
        val full = CompactionSlots.parseSlots(
            """{"intent":"整理海边照片","decisions":["按日期分组"],"todos":["删除重复"],"entities":["media://abc123","2025-07"]}""",
        )
        assertEquals("整理海边照片", full.intent)
        assertEquals(listOf("按日期分组"), full.decisions)
        assertEquals(listOf("删除重复"), full.todos)
        assertEquals(listOf("media://abc123", "2025-07"), full.entities)

        val partial = CompactionSlots.parseSlots("""{"intent":"只说了意图"}""")
        assertEquals("只说了意图", partial.intent)
        assertTrue(partial.decisions.isEmpty() && partial.todos.isEmpty() && partial.entities.isEmpty())

        listOf(
            "这只是一段普通摘要文字，没有 JSON 结构。",
            """{"intent":"x","decisions":"oops","todos":["t1"]}""",
            "",
        ).forEach { raw ->
            val fallback = CompactionSlots.parseSlots(raw)
            assertEquals(raw, fallback.intent)
            assertTrue(fallback.decisions.isEmpty() && fallback.todos.isEmpty() && fallback.entities.isEmpty())
        }
    }

    @Test
    fun `render formats non-empty slots and omits empty ones`() {
        assertEquals("", slots().render())

        val rendered = slots(
            intent = "整理相册",
            decisions = listOf("按日期分组"),
            entities = listOf("media://abc"),
        ).render()
        assertTrue(rendered.contains("整理相册"))
        assertTrue(rendered.contains("按日期分组"))
        assertTrue(rendered.contains("media://abc"))
        assertTrue(!rendered.contains("待办"))

        val multi = slots(todos = listOf("任务A", "任务B")).render()
        assertTrue(multi.lines().any { it.contains("任务A") })
        assertTrue(multi.lines().any { it.contains("任务B") })
    }

    @Test
    fun `merge overwrites intent deduplicates lists and preserves old non-empty slots`() {
        val merged1 = slots(intent = "旧意图", decisions = listOf("旧决定"))
            .merge(slots(intent = "新意图", todos = listOf("新待办")))
        assertEquals("新意图", merged1.intent)
        assertEquals(listOf("旧决定"), merged1.decisions)
        assertEquals(listOf("新待办"), merged1.todos)

        val merged2 = slots(decisions = listOf("A", "B"), entities = listOf("e1"))
            .merge(slots(decisions = listOf("B", "C"), entities = listOf("e1", "e2")))
        assertEquals(listOf("A", "B", "C"), merged2.decisions)
        assertEquals(listOf("e1", "e2"), merged2.entities)

        val mergedEmpty = slots(intent = "有意义的旧意图", decisions = listOf("D")).merge(slots())
        assertEquals("有意义的旧意图", mergedEmpty.intent)
        assertEquals(listOf("D"), mergedEmpty.decisions)
    }

    @Test
    fun `encode and decode round-trip and return null on invalid json`() {
        val original = compaction(
            version = 3,
            slots = slots("i", listOf("d"), listOf("t"), listOf("e")),
            compactedUpToTurnId = 7,
            createdAt = 99L,
        )
        assertEquals(original, SessionCompaction.decode(SessionCompaction.encode(original)))
        assertNull(SessionCompaction.decode("not-json"))
        assertNull(SessionCompaction.decode(""))
    }

    @Test
    fun `selectCompactionCandidates respects budget and protected turns and CompactionPrompt includes history`() {
        val shortMsgs = listOf(TestMessages.user("u1"), TestMessages.assistant("a1"))
        assertTrue(KoogMessageMemory.selectCompactionCandidates(shortMsgs, budgetTokens = 8000).isEmpty())

        val longMsgs = buildList {
            repeat(6) { i ->
                add(TestMessages.user("user-$i"))
                add(TestMessages.assistant("assistant-$i " + "x".repeat(8000)))
            }
        }
        val candidates = KoogMessageMemory.selectCompactionCandidates(longMsgs, budgetTokens = 4000)
        assertTrue(candidates.isNotEmpty())
        assertEquals(longMsgs.first(), candidates.first())

        val protectedMsgs = buildList {
            repeat(4) { i ->
                add(TestMessages.user("user-$i"))
                add(TestMessages.assistant("assistant-$i " + "x".repeat(3000)))
            }
        }
        val protectedCandidates = KoogMessageMemory.selectCompactionCandidates(
            protectedMsgs,
            budgetTokens = 2000,
            protectedRecentTurns = 2,
        )
        val candidateTexts = protectedCandidates.map { it.textContent() }
        assertTrue(candidateTexts.none { it.contains("user-3") || it.contains("user-2") })

        val freshPrompt = CompactionPrompt.build(null, listOf(TestMessages.user("only")))
        assertTrue(!freshPrompt.contains("上一版摘要"))
        assertTrue(freshPrompt.contains("intent") && freshPrompt.contains("decisions") && freshPrompt.contains("todos") && freshPrompt.contains("entities"))
        assertTrue(freshPrompt.contains("media://"))
        assertTrue(freshPrompt.contains("日期") || freshPrompt.contains("date", ignoreCase = true))
        assertTrue(freshPrompt.contains("数字") || freshPrompt.contains("number", ignoreCase = true))
        assertTrue(freshPrompt.contains("不要") || freshPrompt.contains("否定") || freshPrompt.contains("negation", ignoreCase = true))

        val withHistory = CompactionPrompt.build(
            compaction(slots = slots(intent = "旧意图", decisions = listOf("旧决定"))),
            listOf(TestMessages.user("新用户输入"), TestMessages.assistant("新助手回复")),
        )
        assertTrue(withHistory.contains("旧意图") && withHistory.contains("旧决定"))
        assertTrue(withHistory.contains("新用户输入") && withHistory.contains("新助手回复"))
    }
}

private object TestMessages {
    fun user(text: String) = ai.koog.prompt.message.Message.User(
        text,
        ai.koog.prompt.message.RequestMetaInfo.Empty,
    )

    fun assistant(text: String) = ai.koog.prompt.message.Message.Assistant(
        text,
        ai.koog.prompt.message.ResponseMetaInfo.Empty,
    )
}
