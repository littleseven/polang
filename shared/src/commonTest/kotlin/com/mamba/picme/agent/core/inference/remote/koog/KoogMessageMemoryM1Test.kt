package com.mamba.picme.agent.core.inference.remote.koog

import ai.koog.prompt.message.Message
import ai.koog.prompt.message.MessagePart
import ai.koog.prompt.message.RequestMetaInfo
import ai.koog.prompt.message.ResponseMetaInfo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * M1 预算制组装 + 工具瘦身单测（spec《Chat Agent 分层记忆系统》US-1.1~1.4）。
 */
class KoogMessageMemoryM1Test {

    private fun user(text: String) = Message.User(text, RequestMetaInfo.Empty)
    private fun assistant(text: String) = Message.Assistant(text, ResponseMetaInfo.Empty)
    private fun system(text: String) = Message.System(text, RequestMetaInfo.Empty)

    private fun toolCall(id: String, tool: String = "t", args: String = "{}") =
        Message.Assistant(listOf(MessagePart.Tool.Call(id, tool, args)), ResponseMetaInfo.Empty)

    private fun toolResult(id: String, tool: String = "t", content: String = "ok") =
        Message.User(listOf(MessagePart.Tool.Result(id, tool, content)), RequestMetaInfo.Empty)

    private fun contentOf(message: Message): String = message.textContent()

    private fun resultContents(messages: List<Message>): List<String> =
        messages.flatMap { message ->
            (message as? Message.User)?.parts
                ?.filterIsInstance<MessagePart.Tool.Result>()
                ?.map { it.output }
                ?: emptyList()
        }

    private fun allCallIds(messages: List<Message>): List<String?> =
        messages.flatMap { message ->
            (message as? Message.Assistant)?.parts
                ?.filterIsInstance<MessagePart.Tool.Call>()
                ?.map { it.id }
                ?: emptyList()
        }

    private fun bigUser(marker: String) = user(marker + "x".repeat(400 - marker.length))

    @Test
    fun `estimateTokens and estimateMessageTokens follow ASCII CJK and overhead rules`() {
        assertEquals(0, KoogMessageMemory.estimateTokens(""))
        assertEquals(2, KoogMessageMemory.estimateTokens("abcdefgh"))
        assertEquals(3, KoogMessageMemory.estimateTokens("hello world"))
        assertEquals(2, KoogMessageMemory.estimateTokens("你好"))
        assertEquals(3, KoogMessageMemory.estimateTokens("你好abc"))
        assertEquals(6, KoogMessageMemory.estimateMessageTokens(user("abcdefgh")))
        assertEquals(30, KoogMessageMemory.estimateMessageTokens(toolResult("c1", "t", "x".repeat(100))))
    }

    @Test
    fun `ageToolResults ages old long results while preserving recent short and call messages`() {
        val originalOutput = "x".repeat(400) + "TAIL_MARKER"
        val threeTurns = listOf(
            user("第一轮问题"),
            toolCall("c1", "gallery_search"),
            toolResult("c1", "gallery_search", originalOutput),
            assistant("第一轮回答"),
            user("第二轮问题"),
            assistant("第二轮回答"),
            user("第三轮问题"),
            assistant("第三轮回答"),
        )
        val aged = KoogMessageMemory.ageToolResults(threeTurns, keepRecentTurns = 2)
        assertEquals(8, aged.size)
        assertEquals(listOf("c1"), allCallIds(aged))
        assertEquals("第一轮问题", contentOf(aged[0]))
        assertEquals("第一轮回答", contentOf(aged[3]))
        val agedContent = resultContents(aged).single()
        assertTrue(agedContent.startsWith("[tool:gallery_search"))
        assertTrue(!agedContent.contains("TAIL_MARKER"))
        assertTrue(agedContent.length < originalOutput.length)

        // 最近两轮与短 result 不老化
        val twoTurns = listOf(
            user("u1"), toolCall("c2", "t"), toolResult("c2", "t", "x".repeat(400)), assistant("a1"),
            user("u2"), toolCall("c3", "t"), toolResult("c3", "t", "y".repeat(400)), assistant("a2"),
        )
        assertEquals(listOf("x".repeat(400), "y".repeat(400)), resultContents(KoogMessageMemory.ageToolResults(twoTurns, 2)))

        val shortResult = listOf(
            user("u1"), toolCall("c1"), toolResult("c1", "t", "ok"), assistant("a1"),
            user("u2"), assistant("a2"),
            user("u3"), assistant("a3"),
        )
        assertEquals(listOf("ok"), resultContents(KoogMessageMemory.ageToolResults(shortResult, 2)))
    }

    @Test
    fun `trimToTokenBudget drops old tool blocks first keeps blocks atomic and preserves system and latest`() {
        val small = listOf(user("u1"), assistant("a1"))
        assertEquals(small, KoogMessageMemory.trimToTokenBudget(small, budgetTokens = 100))

        // 超预算从最旧丢
        val fourBig = listOf(bigUser("u1"), bigUser("u2"), bigUser("u3"), bigUser("u4"))
        assertEquals(
            listOf("u3", "u4"),
            KoogMessageMemory.trimToTokenBudget(fourBig, budgetTokens = 210).map { contentOf(it).take(2) },
        )

        // 旧 tool 块先于旧对话被丢
        val withOldTool = listOf(
            bigUser("u1"),
            toolCall("c1", "t"),
            toolResult("c1", "t", "x".repeat(2000)),
            bigUser("u3"),
            bigUser("u4"),
        )
        val trimmedTool = KoogMessageMemory.trimToTokenBudget(withOldTool, budgetTokens = 320)
        assertTrue(allCallIds(trimmedTool).isEmpty())
        assertEquals(listOf("u1", "u3", "u4"), trimmedTool.map { contentOf(it).take(2) })

        // tool 块整块保留不拆散
        val bigContent = "x".repeat(2000)
        val twoToolBlocks = listOf(
            toolCall("old", "t"), toolResult("old", "t", bigContent),
            toolCall("new", "t"), toolResult("new", "t", bigContent),
            bigUser("u"),
        )
        val atomic = KoogMessageMemory.trimToTokenBudget(twoToolBlocks, budgetTokens = 620)
        val callIdx = atomic.indexOfFirst { (it as? Message.Assistant)?.parts?.any { p -> p is MessagePart.Tool.Call } == true }
        val resultIdx = atomic.indexOfFirst { (it as? Message.User)?.parts?.any { p -> p is MessagePart.Tool.Result } == true }
        assertTrue(callIdx >= 0 && resultIdx == callIdx + 1)
        assertEquals("new", allCallIds(atomic).first())

        // 保护轮最后才丢且单块超预算时最新块仍保留
        val fiveBig = listOf(bigUser("u1"), bigUser("u2"), bigUser("u3"), bigUser("u4"), bigUser("u5"))
        assertEquals(
            listOf("u4", "u5"),
            KoogMessageMemory.trimToTokenBudget(fiveBig, budgetTokens = 210, protectedRecentTurns = 3)
                .map { contentOf(it).take(2) },
        )
        assertEquals(
            listOf("u2"),
            KoogMessageMemory.trimToTokenBudget(listOf(bigUser("u1"), bigUser("u2")), budgetTokens = 10)
                .map { contentOf(it).take(2) },
        )

        // System 计入预算且永在首位
        val withSys = listOf(system("SYS"), bigUser("u1"), bigUser("u2"), bigUser("u3"))
        val trimmedSys = KoogMessageMemory.trimToTokenBudget(withSys, budgetTokens = 220)
        assertTrue(trimmedSys.first() is Message.System)
        assertEquals(listOf("u2", "u3"), trimmedSys.drop(1).map { contentOf(it).take(2) })
    }

    @Test
    fun `assembleForPersistence strips system ages old results and preserves tool pairing invariant`() {
        val messages = buildList {
            add(system("SYS"))
            add(user("第一轮"))
            add(toolCall("c1", "gallery_search"))
            add(toolResult("c1", "gallery_search", "x".repeat(4000)))
            add(assistant("答一"))
            repeat(2) { i ->
                add(user("第${i + 2}轮"))
                add(assistant("答${i + 2}"))
            }
        }
        val assembled = KoogMessageMemory.assembleForPersistence(messages)
        assertTrue(assembled.none { it is Message.System })
        assertTrue(assembled.size <= KoogMessageMemory.MAX_MESSAGES)
        val contents = resultContents(assembled)
        assertEquals(1, contents.size)
        assertTrue(contents[0].startsWith("[tool:gallery_search"))
        // 不变式③幂等：无悬空 Call/Result
        assertEquals(assembled, KoogMessageMemory.sanitizeToolPairing(assembled))
    }
}
