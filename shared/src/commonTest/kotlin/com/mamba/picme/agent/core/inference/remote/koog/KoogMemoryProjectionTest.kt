package com.mamba.picme.agent.core.inference.remote.koog

import ai.koog.prompt.message.Message
import ai.koog.prompt.message.MessagePart
import com.mamba.picme.domain.chat.ModelInputItem
import com.mamba.picme.domain.chat.ModelInputRole
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * 分层记忆 M4 投影测试：长期轨 [ModelInputItem] 序列 → 短期轨 Koog [Message] 序列。
 */
class KoogMemoryProjectionTest {

    private fun textParts(message: Message): List<MessagePart.Text> =
        message.parts.filterIsInstance<MessagePart.Text>()

    private fun callParts(message: Message): List<MessagePart.Tool.Call> =
        message.parts.filterIsInstance<MessagePart.Tool.Call>()

    private fun resultParts(message: Message): List<MessagePart.Tool.Result> =
        message.parts.filterIsInstance<MessagePart.Tool.Result>()

    @Test
    fun `toKoogMemoryMessages maps roles tool pairs empty args and error suffix in order`() {
        val items = listOf(
            ModelInputItem.TextMessage(ModelInputRole.USER, "你好"),
            ModelInputItem.TextMessage(ModelInputRole.ASSISTANT, "已找到 3 张"),
            ModelInputItem.ToolCall("m1:p1", "draw_chart", """{"kind":"bar"}"""),
            ModelInputItem.ToolResult("m1:p1", "draw_chart", "Chart card (SVG, 512 chars)"),
            ModelInputItem.ToolCall("m1:p2", "render_html", ""),
            ModelInputItem.ToolResult("m1:p2", "engineer_task", "编译失败", isError = true),
        )
        val messages = items.toKoogMemoryMessages()
        assertEquals(6, messages.size)

        assertIs<Message.User>(messages[0])
        assertEquals("你好", textParts(messages[0]).single().text)

        assertIs<Message.Assistant>(messages[1])
        assertEquals("已找到 3 张", textParts(messages[1]).single().text)

        assertIs<Message.Assistant>(messages[2])
        assertIs<Message.User>(messages[3])
        val call = callParts(messages[2]).single()
        val result = resultParts(messages[3]).single()
        assertEquals("m1:p1", call.id)
        assertEquals("m1:p1", result.id)
        assertEquals("draw_chart", call.tool)
        assertEquals("draw_chart", result.tool)

        assertEquals("{}", callParts(messages[4]).single().args)
        assertEquals("编译失败 (failed)", resultParts(messages[5]).single().output)
    }

    @Test
    fun `projected messages preserve tool pairing after persistence assembly`() {
        val items = listOf(
            ModelInputItem.TextMessage(ModelInputRole.USER, "给我画个图"),
            ModelInputItem.ToolCall("m1:p1", "draw_chart", ""),
            ModelInputItem.ToolResult("m1:p1", "draw_chart", "Chart card (SVG, 100 chars)"),
            ModelInputItem.TextMessage(ModelInputRole.ASSISTANT, "图已生成"),
        )
        val persisted = KoogMessageMemory.sanitizeToolPairing(
            KoogMessageMemory.assembleForPersistence(items.toKoogMemoryMessages()),
        )
        val callIds = persisted.flatMap(::callParts).map { it.id }
        val resultIds = persisted.flatMap(::resultParts).map { it.id }
        assertEquals(callIds, resultIds)
        assertTrue(persisted.size >= 4)
    }
}
