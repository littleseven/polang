package com.mamba.picme.agent.core.platform.storage

import ai.koog.prompt.message.Message
import ai.koog.prompt.message.MessagePart
import ai.koog.prompt.message.RequestMetaInfo
import ai.koog.prompt.message.ResponseMetaInfo
import com.mamba.picme.agent.core.inference.remote.koog.KoogMessageMemory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Koog 记忆层编解码往返测试（[encodeKoogMessages] / [decodeKoogMessages]）。
 */
class KoogMessageMemoryCodecTest {

    private fun user(text: String) = Message.User(text, RequestMetaInfo.Empty)
    private fun assistant(text: String) = Message.Assistant(text, ResponseMetaInfo.Empty)
    private fun toolCall(id: String, tool: String = "search", args: String = """{"q":"cat"}""") =
        Message.Assistant(listOf(MessagePart.Tool.Call(id, tool, args)), ResponseMetaInfo.Empty)

    private fun toolResult(id: String, tool: String = "search", content: String = "result") =
        Message.User(listOf(MessagePart.Tool.Result(id, tool, content)), RequestMetaInfo.Empty)

    @Test
    fun `encode and decode round-trip empty mixed messages and preserve sanitizeToolPairing`() {
        assertEquals(emptyList(), decodeKoogMessages(encodeKoogMessages(emptyList())))

        val messages = listOf(
            user("找猫"),
            toolCall("call_1", "search_images", """{"q":"cat"}"""),
            toolResult("call_1", "search_images", "[3 photos]"),
            assistant("找到 3 张"),
        )
        val raw = encodeKoogMessages(messages)
        assertTrue(raw.contains("\"type\""))
        val roundTripped = decodeKoogMessages(raw)
        assertEquals(messages.size, roundTripped.size)
        val call = (roundTripped[1] as Message.Assistant).parts.filterIsInstance<MessagePart.Tool.Call>().firstOrNull()
        val result = (roundTripped[2] as Message.User).parts.filterIsInstance<MessagePart.Tool.Result>().firstOrNull()
        assertNotNull(call)
        assertEquals("call_1", call.id)
        assertEquals("search_images", call.tool)
        assertEquals("""{"q":"cat"}""", call.args)
        assertNotNull(result)
        assertEquals("call_1", result.id)
        assertEquals("[3 photos]", result.output)

        val sanitized = KoogMessageMemory.sanitizeToolPairing(
            decodeKoogMessages(encodeKoogMessages(listOf(user("u"), toolCall("paired"), toolCall("lone"), toolResult("paired")))),
        )
        val callIds = sanitized.flatMap { (it as? Message.Assistant)?.parts?.filterIsInstance<MessagePart.Tool.Call>()?.map { p -> p.id } ?: emptyList() }
        val resultIds = sanitized.flatMap { (it as? Message.User)?.parts?.filterIsInstance<MessagePart.Tool.Result>()?.map { p -> p.id } ?: emptyList() }
        assertEquals(listOf("paired"), callIds)
        assertEquals(listOf("paired"), resultIds)
    }

    @Test
    fun `decode ignores unknown keys and throws on invalid json`() {
        assertFailsWith<Exception> { decodeKoogMessages("not a json") }

        val raw = encodeKoogMessages(listOf(user("u"))).replaceFirst("[{", "[{\"futureField\":42,")
        val decoded = decodeKoogMessages(raw)
        assertEquals(1, decoded.size)
        assertEquals("u", decoded[0].textContent())
    }
}
