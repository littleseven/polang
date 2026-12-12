package com.mamba.picme.agent.core.inference.remote.koog

import ai.koog.prompt.message.Message
import ai.koog.prompt.message.MessagePart
import ai.koog.prompt.message.RequestMetaInfo
import ai.koog.prompt.message.ResponseMetaInfo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Koog 记忆三不变式单测：System 不落盘 / tool_call 块原子裁剪 / 双向配对剔除悬空 tool_call。
 */
class KoogMessageMemoryTest {

    private fun user(text: String) = Message.User(text, RequestMetaInfo.Empty)
    private fun assistant(text: String) = Message.Assistant(text, ResponseMetaInfo.Empty)
    private fun system(text: String) = Message.System(text, RequestMetaInfo.Empty)

    private fun toolCall(id: String, tool: String = "t", args: String = "{}") =
        Message.Assistant(listOf(MessagePart.Tool.Call(id, tool, args)), ResponseMetaInfo.Empty)

    private fun toolResult(id: String, tool: String = "t", content: String = "ok") =
        Message.User(listOf(MessagePart.Tool.Result(id, tool, content)), RequestMetaInfo.Empty)

    private fun contentOf(message: Message): String = message.textContent()

    private fun callIdsOf(message: Message): List<String?> =
        (message as? Message.Assistant)?.parts?.filterIsInstance<MessagePart.Tool.Call>()?.map { it.id } ?: emptyList()

    private fun resultIdsOf(message: Message): List<String?> =
        (message as? Message.User)?.parts?.filterIsInstance<MessagePart.Tool.Result>()?.map { it.id } ?: emptyList()

    private fun allCallIds(messages: List<Message>): List<String?> = messages.flatMap(::callIdsOf)
    private fun allResultIds(messages: List<Message>): List<String?> = messages.flatMap(::resultIdsOf)

    @Test
    fun `withoutSystemMessages strips all system messages`() {
        val filtered = KoogMessageMemory.withoutSystemMessages(
            listOf(system("SYS"), user("u1"), assistant("a1"), toolCall("c1"), toolResult("c1")),
        )
        assertEquals(4, filtered.size)
        assertFalse(filtered.any { it is Message.System })
        assertEquals("u1", contentOf(filtered.first()))
        assertEquals(emptyList(), KoogMessageMemory.withoutSystemMessages(listOf(system("s1"), system("s2"))))
    }

    @Test
    fun `sanitizeToolPairing preserves paired calls and strips dangling calls or results`() {
        assertEquals(emptyList(), KoogMessageMemory.sanitizeToolPairing(emptyList()))

        val plain = listOf(user("u1"), assistant("a1"), user("u2"))
        assertEquals(plain, KoogMessageMemory.sanitizeToolPairing(plain))

        val paired = KoogMessageMemory.sanitizeToolPairing(listOf(user("u"), toolCall("c1"), toolResult("c1"), assistant("a")))
        assertEquals(4, paired.size)
        assertEquals(listOf("c1"), allCallIds(paired))
        assertEquals(listOf("c1"), allResultIds(paired))

        val danglingCall = KoogMessageMemory.sanitizeToolPairing(listOf(user("u"), toolCall("dangling"), assistant("a")))
        assertEquals(listOf(user("u"), assistant("a")), danglingCall)

        val orphanResult = KoogMessageMemory.sanitizeToolPairing(listOf(assistant("a"), toolResult("orphan")))
        assertEquals(listOf(assistant("a")), orphanResult)

        val partial = KoogMessageMemory.sanitizeToolPairing(listOf(toolCall("paired"), toolCall("lone"), toolResult("paired")))
        assertEquals(2, partial.size)
        assertEquals(listOf("paired"), allCallIds(partial))
        assertEquals(listOf("paired"), allResultIds(partial))

        val mixed = Message.Assistant(
            listOf(MessagePart.Text("思考中"), MessagePart.Tool.Call("dangling", "t", "{}")),
            ResponseMetaInfo.Empty,
        )
        val keptText = KoogMessageMemory.sanitizeToolPairing(listOf(mixed))
        assertEquals(1, keptText.size)
        assertTrue(allCallIds(keptText).isEmpty())
        assertEquals("思考中", contentOf(keptText[0]))
    }

    @Test
    fun `trimToMaxMessages preserves tool blocks atomically and counts system in budget`() {
        val small = listOf(user("u"), assistant("a"))
        assertEquals(small, KoogMessageMemory.trimToMaxMessages(small, maxMessages = 10))
        assertEquals(listOf(user("u6"), user("u7"), user("u8")), KoogMessageMemory.trimToMaxMessages((1..8).map { user("u$it") }, maxMessages = 3))

        // 默认 maxMessages=10
        val defaultTrimmed = KoogMessageMemory.trimToMaxMessages((1..12).map { user("u$it") })
        assertEquals(10, defaultTrimmed.size)
        assertEquals("u3", contentOf(defaultTrimmed.first()))

        // tool 块不被拆散
        val atomic = KoogMessageMemory.trimToMaxMessages(
            listOf(user("u1"), assistant("a1"), user("u2"), toolCall("c1"), toolResult("c1"), assistant("a2"), user("u3"), assistant("a3")),
            maxMessages = 5,
        )
        assertEquals(5, atomic.size)
        val callIdx = atomic.indexOfFirst { callIdsOf(it).isNotEmpty() }
        val resultIdx = atomic.indexOfFirst { resultIdsOf(it).isNotEmpty() }
        assertTrue(callIdx >= 0 && resultIdx == callIdx + 1)
        assertEquals(listOf("a2", "u3", "a3"), atomic.drop(2).map(::contentOf))

        // 超预算大块整块丢弃，更旧小块仍可填满预算
        val twoCallAssistant = Message.Assistant(
            listOf(MessagePart.Tool.Call("c1", "t", "{}"), MessagePart.Tool.Call("c2", "t", "{}")),
            ResponseMetaInfo.Empty,
        )
        val skipLargeBlock = KoogMessageMemory.trimToMaxMessages(
            listOf(user("old1"), user("old2"), twoCallAssistant, toolResult("c1"), toolResult("c2")),
            maxMessages = 2,
        )
        assertEquals(listOf(user("old1"), user("old2")), skipLargeBlock)

        // System 计入预算且保留在最前
        val withSys = KoogMessageMemory.trimToMaxMessages(
            listOf(system("SYS"), user("u1"), user("u2"), user("u3"), user("u4")),
            maxMessages = 2,
        )
        assertEquals(2, withSys.size)
        assertTrue(withSys.first() is Message.System)
        assertEquals("u4", contentOf(withSys.last()))
    }
}
